#!/usr/bin/env bash
# Sobe catalog-service e order-service, roda o chaos-lab e derruba os serviços no fim.
# Argumentos vão direto para o chaos-lab, por exemplo:
#   scripts/run-lab.sh --lab.only=latencia --lab.load.rps=80
set -euo pipefail
cd "$(dirname "$0")/.."

java_major=$(java -XshowSettings:properties -version 2>&1 | awk -F'= ' '/java.specification.version/ {print $2}')
if [[ -z "$java_major" || "$java_major" -lt 25 ]]; then
  echo "Precisa de Java 25 ou mais novo no PATH (achei: ${java_major:-nenhum})." >&2
  exit 1
fi

for port in 8080 8081; do
  if lsof -nP -iTCP:"$port" -sTCP:LISTEN >/dev/null 2>&1; then
    echo "A porta $port já está em uso. Pare o processo que a ocupa e rode de novo." >&2
    exit 1
  fi
done

if [[ "${SKIP_BUILD:-false}" != "true" ]]; then
  ./mvnw -q -B -DskipTests package
fi

log_dir=target/lab-logs
mkdir -p "$log_dir"
jvm_opts=${JVM_OPTS:--Xms256m -Xmx512m}

# shellcheck disable=SC2086
java $jvm_opts -jar catalog-service/target/catalog-service.jar >"$log_dir/catalog-service.log" 2>&1 &
catalog_pid=$!
# shellcheck disable=SC2086
java $jvm_opts -jar order-service/target/order-service.jar >"$log_dir/order-service.log" 2>&1 &
order_pid=$!
trap 'kill "$catalog_pid" "$order_pid" 2>/dev/null || true; wait 2>/dev/null || true' EXIT

echo "Serviços subindo (logs em $log_dir). O laboratório espera os dois ficarem saudáveis."
java -jar chaos-lab/target/chaos-lab.jar "$@"
