# Deploy na AWS (ECS Fargate)

Este guia sobe o laboratório na AWS com:

- **Amazon ECR** para as imagens;
- **ECS Fargate** para os dois serviços;
- **Cloud Map** para o `order-service` achar o `catalog-service` por DNS (`catalog-service.chaoslab.local`);
- **Application Load Balancer** expondo só a API de cotação;
- uma **tarefa ECS avulsa** rodando o `chaos-lab`, com o relatório indo para o CloudWatch Logs.

```mermaid
flowchart LR
  internet((Internet)) -->|:80| alb[ALB]
  alb -->|:8080| order[order-service<br/>Fargate 0,5 vCPU / 1 GB]
  order -->|catalog-service.chaoslab.local:8081| catalog[catalog-service<br/>Fargate 0,5 vCPU / 1 GB]
  lab[chaos-lab<br/>tarefa avulsa] -->|:8080 carga| order
  lab -.->|:9090 actuator + Chaos Monkey| order
  lab -.->|:9090 actuator + Chaos Monkey| catalog
```

> Os comandos foram escritos para este projeto, mas não foram executados contra uma conta AWS. Revise cada
> passo antes de rodar, principalmente rede e permissões.

## Antes de começar

- AWS CLI v2 autenticada numa conta onde você pode criar ECR, ECS, IAM, EC2 e ELB.
- Docker com `buildx`, para gerar imagens `linux/amd64`.
- `envsubst` (vem no pacote `gettext`; no macOS: `brew install gettext`).
- Rode tudo da raiz do projeto.

```bash
export AWS_REGION=us-east-1
export AWS_ACCOUNT_ID=$(aws sts get-caller-identity --query Account --output text)
export IMAGE_TAG=0.1.0
export REGISTRY=$AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com
```

## Segurança: o Chaos Monkey não pode ficar público

O endpoint `/actuator/chaosmonkey` deixa qualquer um ligar ataques. Por isso as task definitions definem
`MANAGEMENT_SERVER_PORT=9090`, que tira o actuator da porta de negócio. O ALB só encaminha para a porta 8080,
e a porta 9090 só aceita tráfego do próprio security group dos serviços, onde roda o `chaos-lab`.

## 1. Imagens no ECR

```bash
for m in catalog-service order-service chaos-lab; do
  aws ecr create-repository --repository-name chaoslab/$m \
    --tags Key=project,Value=chaos-resilience-lab >/dev/null
done

aws ecr get-login-password | docker login --username AWS --password-stdin "$REGISTRY"

for m in catalog-service order-service chaos-lab; do
  docker buildx build --platform linux/amd64 --build-arg MODULE=$m \
    -t "$REGISTRY/chaoslab/$m:$IMAGE_TAG" --push .
done
```

Sem Docker local, dá para construir no AWS CodeBuild com o mesmo `Dockerfile`.

## 2. Rede

Para um laboratório, a VPC padrão com IP público nas tarefas basta. Assim elas baixam imagens do ECR sem NAT
Gateway. Em produção, use sub-redes privadas com VPC endpoints ou NAT.

```bash
VPC_ID=$(aws ec2 describe-vpcs --filters Name=isDefault,Values=true \
  --query 'Vpcs[0].VpcId' --output text)
SUBNETS=$(aws ec2 describe-subnets \
  --filters Name=vpc-id,Values=$VPC_ID Name=default-for-az,Values=true \
  --query 'Subnets[0:2].SubnetId' --output text | tr '\t' ',')

ALB_SG=$(aws ec2 create-security-group --group-name chaoslab-alb \
  --description "ALB publico do chaos-lab" --vpc-id $VPC_ID --query GroupId --output text)
APP_SG=$(aws ec2 create-security-group --group-name chaoslab-app \
  --description "Servicos do chaos-lab" --vpc-id $VPC_ID --query GroupId --output text)

# Internet -> ALB
aws ec2 authorize-security-group-ingress --group-id $ALB_SG --protocol tcp --port 80 --cidr 0.0.0.0/0
# ALB -> order-service (tráfego e health check)
aws ec2 authorize-security-group-ingress --group-id $APP_SG --protocol tcp --port 8080 --source-group $ALB_SG
aws ec2 authorize-security-group-ingress --group-id $APP_SG --protocol tcp --port 9090 --source-group $ALB_SG
# Entre serviços e chaos-lab: 8080, 8081 e 9090
aws ec2 authorize-security-group-ingress --group-id $APP_SG --protocol tcp --port 8080-9090 --source-group $APP_SG
```

## 3. Descoberta de serviço (Cloud Map)

```bash
OPERATION=$(aws servicediscovery create-private-dns-namespace \
  --name chaoslab.local --vpc $VPC_ID --query OperationId --output text)
# Espere SUCCESS antes de seguir:
aws servicediscovery get-operation --operation-id $OPERATION --query Operation.Status

NAMESPACE_ID=$(aws servicediscovery list-namespaces \
  --query "Namespaces[?Name=='chaoslab.local'].Id" --output text)

for s in catalog-service order-service; do
  aws servicediscovery create-service --name $s --namespace-id $NAMESPACE_ID \
    --dns-config "NamespaceId=$NAMESPACE_ID,RoutingPolicy=MULTIVALUE,DnsRecords=[{Type=A,TTL=10}]" \
    --health-check-custom-config FailureThreshold=1 >/dev/null
done

registry_arn() {
  aws servicediscovery list-services --filters Name=NAMESPACE_ID,Values=$NAMESPACE_ID \
    --query "Services[?Name=='$1'].Arn" --output text
}
CATALOG_REGISTRY=$(registry_arn catalog-service)
ORDER_REGISTRY=$(registry_arn order-service)
```

## 4. Cluster, papel de execução e logs

```bash
aws iam create-role --role-name chaoslabTaskExecutionRole --assume-role-policy-document '{
  "Version": "2012-10-17",
  "Statement": [{"Effect": "Allow", "Principal": {"Service": "ecs-tasks.amazonaws.com"}, "Action": "sts:AssumeRole"}]
}'
aws iam attach-role-policy --role-name chaoslabTaskExecutionRole \
  --policy-arn arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy

aws logs create-log-group --log-group-name /ecs/chaoslab
aws logs put-retention-policy --log-group-name /ecs/chaoslab --retention-in-days 7

aws ecs create-cluster --cluster-name chaoslab \
  --settings name=containerInsights,value=enabled \
  --tags key=project,value=chaos-resilience-lab
```

## 5. Task definitions

Os modelos ficam em [`deploy/aws`](../deploy/aws). Cada réplica tem 0,5 vCPU e 1 GB, o mesmo tamanho que o
`chaos-lab` usa na projeção de custo.

```bash
for t in catalog-service order-service chaos-lab; do
  envsubst < deploy/aws/$t.task.json > /tmp/$t.task.json
  aws ecs register-task-definition --cli-input-json file:///tmp/$t.task.json >/dev/null
done
```

## 6. Load balancer

```bash
ALB_ARN=$(aws elbv2 create-load-balancer --name chaoslab-alb --type application \
  --subnets $(echo $SUBNETS | tr ',' ' ') --security-groups $ALB_SG \
  --query 'LoadBalancers[0].LoadBalancerArn' --output text)

TG_ARN=$(aws elbv2 create-target-group --name chaoslab-order --protocol HTTP --port 8080 \
  --target-type ip --vpc-id $VPC_ID \
  --health-check-path /actuator/health/readiness --health-check-port 9090 \
  --query 'TargetGroups[0].TargetGroupArn' --output text)

aws elbv2 create-listener --load-balancer-arn $ALB_ARN --protocol HTTP --port 80 \
  --default-actions Type=forward,TargetGroupArn=$TG_ARN
```

## 7. Serviços

Durante o experimento, rode **uma réplica de cada serviço**. O Chaos Monkey guarda a configuração em memória,
em cada instância: com duas réplicas, o `chaos-lab` atacaria só a que respondesse à chamada. O número de
réplicas de produção sai da projeção do relatório.

```bash
NETWORK="awsvpcConfiguration={subnets=[$SUBNETS],securityGroups=[$APP_SG],assignPublicIp=ENABLED}"

aws ecs create-service --cluster chaoslab --service-name catalog-service \
  --task-definition chaoslab-catalog-service --desired-count 1 --launch-type FARGATE \
  --network-configuration "$NETWORK" --service-registries registryArn=$CATALOG_REGISTRY

aws ecs create-service --cluster chaoslab --service-name order-service \
  --task-definition chaoslab-order-service --desired-count 1 --launch-type FARGATE \
  --network-configuration "$NETWORK" --service-registries registryArn=$ORDER_REGISTRY \
  --load-balancers targetGroupArn=$TG_ARN,containerName=order-service,containerPort=8080 \
  --health-check-grace-period-seconds 60

aws ecs wait services-stable --cluster chaoslab --services catalog-service order-service

ALB_DNS=$(aws elbv2 describe-load-balancers --load-balancer-arns $ALB_ARN \
  --query 'LoadBalancers[0].DNSName' --output text)
curl -i "http://$ALB_DNS/api/resilient/quotes/7?quantity=2"
```

## 8. Rodar o experimento

```bash
TASK_ARN=$(aws ecs run-task --cluster chaoslab --task-definition chaoslab-chaos-lab \
  --launch-type FARGATE --network-configuration "$NETWORK" \
  --query 'tasks[0].taskArn' --output text)

aws logs tail /ecs/chaoslab --log-stream-name-prefix lab --follow
```

O relatório em Markdown sai no log no fim da execução (`LAB_PRINTREPORT=true`). Para mudar cenários ou carga
sem gerar nova imagem, sobrescreva variáveis na hora de rodar:

```bash
aws ecs run-task --cluster chaoslab --task-definition chaoslab-chaos-lab \
  --launch-type FARGATE --network-configuration "$NETWORK" \
  --overrides '{"containerOverrides":[{"name":"chaos-lab","environment":[
    {"name":"LAB_ONLY","value":"latencia,queda-do-catalogo"},
    {"name":"LAB_LOAD_RPS","value":"80"}]}]}'
```

As variáveis seguem a regra do Spring Boot: `lab.load.rps` vira `LAB_LOAD_RPS`, e os hífens somem
(`lab.order-management-url` vira `LAB_ORDERMANAGEMENTURL`).

## 9. Conferir o custo real

- Todo recurso leva a tag `project=chaos-resilience-lab`. Ative essa tag como *cost allocation tag* no
  Billing para filtrar no **Cost Explorer**.
- Crie um alerta no **AWS Budgets** antes de deixar o ambiente no ar.
- Compare com o relatório: o `chaos-lab` projeta Fargate + ALB. Ficam de fora LCUs do ALB, CloudWatch,
  transferência de dados, NAT e ECR.
- **Compute Savings Plans** (até ~50 %) e **Fargate Spot** mudam a conta. Para simular, troque `vcpu-hour-usd`
  e `gb-hour-usd` em `chaos-lab/src/main/resources/application.yml` ou passe-os por variável de ambiente.
- Graviton (ARM) é ~20 % mais barato: gere as imagens com `--platform linux/arm64` e use
  `"cpuArchitecture": "ARM64"` nas task definitions.

## Caos de infraestrutura (complemento)

O Chaos Monkey ataca de dentro da aplicação: latência e exceções. Para falhas de infraestrutura, como parar
tarefas, estressar CPU ou cortar rede, use o **AWS Fault Injection Service (FIS)**. Ele tem ações para ECS,
como `aws:ecs:stop-task`, `aws:ecs:task-cpu-stress` e `aws:ecs:task-network-latency`. Rode o `chaos-lab` enquanto
um experimento do FIS está ativo para medir o efeito.

## Limpeza

```bash
aws ecs update-service --cluster chaoslab --service order-service --desired-count 0 >/dev/null
aws ecs update-service --cluster chaoslab --service catalog-service --desired-count 0 >/dev/null
aws ecs delete-service --cluster chaoslab --service order-service --force >/dev/null
aws ecs delete-service --cluster chaoslab --service catalog-service --force >/dev/null
aws elbv2 delete-load-balancer --load-balancer-arn $ALB_ARN
# Espere o ALB sumir antes de apagar o target group e os security groups.
aws elbv2 delete-target-group --target-group-arn $TG_ARN
aws servicediscovery delete-service --id ${CATALOG_REGISTRY##*/}
aws servicediscovery delete-service --id ${ORDER_REGISTRY##*/}
aws servicediscovery delete-namespace --id $NAMESPACE_ID
aws ecs delete-cluster --cluster chaoslab
aws ec2 delete-security-group --group-id $APP_SG
aws ec2 delete-security-group --group-id $ALB_SG
aws logs delete-log-group --log-group-name /ecs/chaoslab
for m in catalog-service order-service chaos-lab; do
  aws ecr delete-repository --repository-name chaoslab/$m --force
done
aws iam detach-role-policy --role-name chaoslabTaskExecutionRole \
  --policy-arn arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy
aws iam delete-role --role-name chaoslabTaskExecutionRole
```
