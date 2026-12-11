# Deploy na Azure (Container Apps)

Este guia sobe o laboratório na Azure com:

- **Azure Container Registry (ACR)**, que também constrói as imagens na nuvem (`az acr build`), sem Docker local;
- **Azure Container Apps**: `catalog-service` com ingress interno e `order-service` com ingress público;
- uma **identidade gerenciada** para puxar as imagens do ACR, sem senha;
- um **Container Apps Job** manual rodando o `chaos-lab`, com o relatório indo para o Log Analytics.

```mermaid
flowchart LR
  internet((Internet)) -->|HTTPS| order[order-service<br/>0,5 vCPU / 1 GiB]
  order -->|http://catalog-service| catalog[catalog-service<br/>ingress interno]
  lab[chaos-lab<br/>Container Apps Job] -->|carga| order
  lab -.->|:9090 actuator + Chaos Monkey| order
  lab -.->|:9090 actuator + Chaos Monkey| catalog
```

> Os comandos foram escritos para este projeto, mas não foram executados contra uma assinatura Azure. Revise
> cada passo antes de rodar.

## Antes de começar

- Azure CLI autenticada (`az login`) com a extensão do Container Apps:
  `az extension add --name containerapp --upgrade`.
- Provedores registrados: `az provider register -n Microsoft.App` e `az provider register -n Microsoft.OperationalInsights`.
- `envsubst` (pacote `gettext`; no macOS: `brew install gettext`).
- Rode tudo da raiz do projeto.

```bash
export RG=rg-chaoslab
export LOCATION=eastus
export ACR=chaoslab$RANDOM          # nome global e único, só letras minúsculas e números
export ENV_NAME=cae-chaoslab
export IMAGE_TAG=0.1.0
```

## Segurança: o Chaos Monkey não pode ficar público

O `/actuator/chaosmonkey` deixa qualquer um ligar ataques. Os modelos em [`deploy/azure`](../deploy/azure)
definem `MANAGEMENT_SERVER_PORT=9090` e expõem essa porta com `additionalPortMappings` marcada como
`external: false`. Só quem está dentro do ambiente do Container Apps alcança a porta 9090. A internet só vê a
porta 8080 do `order-service`.

## 1. Grupo de recursos, registro e imagens

```bash
az group create -n $RG -l $LOCATION --tags project=chaos-resilience-lab
az acr create -g $RG -n $ACR --sku Basic

for m in catalog-service order-service chaos-lab; do
  az acr build -r $ACR -t $m:$IMAGE_TAG --build-arg MODULE=$m .
done
```

## 2. Ambiente e identidade

```bash
# Sem --logs-workspace-id, o comando cria um workspace do Log Analytics.
az containerapp env create -g $RG -n $ENV_NAME -l $LOCATION

az identity create -g $RG -n id-chaoslab
export IDENTITY_ID=$(az identity show -g $RG -n id-chaoslab --query id -o tsv)
PRINCIPAL_ID=$(az identity show -g $RG -n id-chaoslab --query principalId -o tsv)
az role assignment create --assignee-object-id $PRINCIPAL_ID --assignee-principal-type ServicePrincipal \
  --role AcrPull --scope $(az acr show -n $ACR --query id -o tsv)

export ENVIRONMENT_ID=$(az containerapp env show -g $RG -n $ENV_NAME --query id -o tsv)
export ACR_SERVER=$(az acr show -n $ACR --query loginServer -o tsv)
```

A atribuição de papel pode levar alguns minutos para valer. Se o próximo passo falhar ao puxar a imagem,
espere e repita.

## 3. Serviços

Cada app tem 0,5 vCPU e 1 GiB, o mesmo tamanho que o `chaos-lab` usa na projeção de custo. As apps sobem com
**uma réplica** (`minReplicas: 1`, `maxReplicas: 1`). O Chaos Monkey guarda a configuração em memória, em
cada instância: com mais réplicas, o `chaos-lab` atacaria só a que respondesse à chamada.

```bash
for app in catalog-service order-service; do
  envsubst < deploy/azure/$app.yaml > /tmp/$app.yaml
  az containerapp create -g $RG -n $app --yaml /tmp/$app.yaml
done

ORDER_FQDN=$(az containerapp show -g $RG -n order-service \
  --query properties.configuration.ingress.fqdn -o tsv)
curl -i "https://$ORDER_FQDN/api/resilient/quotes/7?quantity=2"
```

Dentro do ambiente, uma app com ingress é alcançada pelo nome: o `order-service` chama
`http://catalog-service`, e a porta interna extra fica em `http://catalog-service:9090`.

## 4. Rodar o experimento (Container Apps Job)

```bash
az containerapp job create -g $RG -n chaos-lab --environment $ENV_NAME \
  --trigger-type Manual --replica-timeout 1800 --replica-retry-limit 0 \
  --parallelism 1 --replica-completion-count 1 \
  --image $ACR_SERVER/chaos-lab:$IMAGE_TAG --cpu 1 --memory 2Gi \
  --registry-server $ACR_SERVER --registry-identity $IDENTITY_ID --mi-user-assigned $IDENTITY_ID \
  --env-vars \
    LAB_ORDERURL=http://order-service \
    LAB_ORDERMANAGEMENTURL=http://order-service:9090 \
    LAB_CATALOGURL=http://catalog-service \
    LAB_CATALOGMANAGEMENTURL=http://catalog-service:9090 \
    LAB_REPORTDIR=/tmp/reports \
    LAB_PRINTREPORT=true

az containerapp job start -g $RG -n chaos-lab
az containerapp job execution list -g $RG -n chaos-lab -o table
```

O relatório em Markdown sai no log no fim da execução. Para lê-lo no Log Analytics:

```bash
WORKSPACE=$(az containerapp env show -g $RG -n $ENV_NAME \
  --query properties.appLogsConfiguration.logAnalyticsConfiguration.customerId -o tsv)
az monitor log-analytics query -w $WORKSPACE --analytics-query "
  ContainerAppConsoleLogs_CL
  | where ContainerJobName_s == 'chaos-lab'
  | order by TimeGenerated asc
  | project TimeGenerated, Log_s" -o tsv
```

Os logs levam alguns minutos para aparecer no workspace. Para outros cenários ou outra carga, atualize as
variáveis do job (`az containerapp job update ... --set-env-vars LAB_ONLY=latencia LAB_LOAD_RPS=80`) e rode de
novo. As variáveis seguem a regra do Spring Boot: pontos viram `_` e os hífens somem
(`lab.order-management-url` vira `LAB_ORDERMANAGEMENTURL`).

## 5. Conferir o custo real

- Tudo fica no grupo `rg-chaoslab` com a tag `project=chaos-resilience-lab`. Filtre por ele no
  **Cost Management** e crie um **budget** com alerta antes de deixar o ambiente no ar.
- O relatório usa a tarifa **ativa** do plano de consumo e a cobrança por requisição. Ficam de fora a cota
  gratuita mensal (180 mil vCPU-s, 360 mil GiB-s e 2 milhões de requisições por assinatura), a tarifa
  **ociosa**, mais barata, das réplicas sem tráfego, o Log Analytics e o ACR.
- Com tráfego constante, compare com o plano **Dedicated** (perfis de workload): preço por vCPU-h e GiB-h menor,
  mais uma taxa fixa de gestão. O cabeçalho de `application.yml` do `chaos-lab` traz os valores para simular.
- Confira na [calculadora](https://azure.microsoft.com/pricing/calculator/) se há outras cobranças no seu
  ambiente, como endpoints privados e workload profiles.

## Caos de infraestrutura (complemento)

O Chaos Monkey ataca de dentro da aplicação: latência e exceções. Para falhas de plataforma, como desligar
nós, latência de rede ou falha de zona, veja o **Azure Chaos Studio** e quais *faults* ele oferece para os
recursos que você usa. Rode o `chaos-lab` enquanto o experimento está ativo para medir o efeito.

## Limpeza

```bash
az group delete -n $RG --yes --no-wait
```
