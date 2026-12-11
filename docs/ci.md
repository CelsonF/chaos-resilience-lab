# CI e próximos passos para TechOps

O workflow [`.github/workflows/ci.yml`](../.github/workflows/ci.yml) roda a cada push na `main`, em todo pull
request e sob demanda.

| Job | O que faz | Duração aproximada |
|---|---|---|
| **Testes** | `./mvnw verify`: os 19 testes dos três módulos. | 2 min |
| **Imagem** (×3) | Constrói a imagem de cada módulo com o `Dockerfile`, sem publicar, com cache do GitHub Actions. | 2–4 min |
| **Experimento de caos** | Sobe `catalog-service` e `order-service` no runner, roda todos os cenários do `chaos-lab` nos dois modos e falha se o modo `resilient` violar o SLO. | 6 min |

O relatório do experimento aparece no **resumo do job**. O artefato `chaos-report` guarda o relatório, o
`resultado.json` e os logs dos serviços.

## Rodar sob demanda

Em **Actions → CI → Run workflow**, ou pela linha de comando:

```bash
gh workflow run ci.yml -f scenarios=latencia,queda-do-catalogo -f rps=80 -f duration=30s
```

## Cuidados

- **Runners compartilhados variam.** CPU e latência mudam de uma execução para outra. O custo projetado no CI
  serve para ver tendência, não para orçamento.
- **O portão olha só o modo `resilient`.** O `naive` viola o SLO de propósito: é a linha de comparação.
- **Se o portão ficar instável**, aumente `duration` antes de afrouxar o SLO. Com 15 s a 40 req/s, cada
  execução tem 600 requisições, e o p95 se apoia nas 30 mais lentas.

## Próximos passos sugeridos

1. **Publicar as imagens.** Use GHCR, ECR ou ACR, com tag igual ao SHA do commit. Para a nuvem, autentique por
   OIDC, sem segredos de longa duração:
   [`aws-actions/configure-aws-credentials`](https://github.com/aws-actions/configure-aws-credentials) com um
   IAM role, ou [`azure/login`](https://github.com/Azure/login) com federated credential.
2. **Infraestrutura como código.** Os guias [AWS](deploy-aws.md) e [Azure](deploy-azure.md) listam todos os
   recursos e parâmetros. Passe-os para Terraform, CDK ou Bicep e crie um ambiente de teste a partir do pipeline.
3. **Caos agendado na nuvem.** Rode o `chaos-lab` como tarefa ECS ou Container Apps Job, por exemplo toda
   semana. Guarde o `resultado.json` em S3 ou Blob Storage para acompanhar resiliência e custo ao longo do tempo.
4. **Calibrar o custo.** Ajuste `lab.cost.capacity` (tráfego-alvo, tamanho das réplicas) ao ambiente real e
   compare a projeção com o Cost Explorer ou o Cost Management.
5. **Proteger a `main`.** Exija os jobs **Testes** e **Imagem**. Torne o **Experimento de caos** obrigatório quando
   ele estiver estável.
6. **Dependabot** para Maven, Docker e GitHub Actions.
7. **Caos de infraestrutura.** Combine o `chaos-lab` com o AWS Fault Injection Service ou o Azure Chaos Studio
   para medir falhas de plataforma, além das falhas da aplicação.
