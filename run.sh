#!/usr/bin/env bash
# Lance le système sans Docker (Java 21+ nécessaire).
#
#   ./run.sh                 -> 5 philosophes, partie 1 (free)
#   ./run.sh 5 supervised    -> partie 2   : superviseur naïf, une fourchette à la fois
#   ./run.sh 5 pair          -> partie 3.1 : les deux fourchettes d'un coup, SANS verrou
#   ./run.sh 5 pair-locked   -> partie 3.2 : les deux fourchettes d'un coup, AVEC verrou
#   ./run.sh 5 token         -> partie 3.3 : protocole distribué par jetons
#   ./run.sh 5 zookeeper     -> partie 3.4 : verrous ZooKeeper (lance ZooKeeper avec Docker)
#
# Tableau de bord : http://localhost:8080      Ctrl+C pour tout arrêter.
# Options supplémentaires passées aux philosophes : EXTRA="--philosopher.eat-max-ms=100" ./run.sh 5 token
# Pause entre "vérifier" et "prendre" dans le superviseur (rend les courses visibles) : WORK_MS=20 ./run.sh 5 pair
set -euo pipefail
cd "$(dirname "$0")"

N=${1:-5}
MODE=${2:-free}
EXTRA=${EXTRA:-}
VERSION=1.0.0
mkdir -p logs
PIDS=()

cleanup() {
  echo; echo "Arrêt..."
  for pid in "${PIDS[@]}"; do kill "$pid" 2>/dev/null || true; done
  if [ "$MODE" = "zookeeper" ]; then docker rm -f philo-zookeeper >/dev/null 2>&1 || true; fi
}
trap cleanup EXIT INT TERM

if [ ! -f philosopher-service/target/philosopher-service-$VERSION.jar ]; then
  echo "Construction des jars..."
  ./mvnw -q -B -DskipTests package
fi

start() { # nom, jar, arguments...
  local name=$1 jar=$2; shift 2
  java -jar "$jar" "$@" > "logs/$name.log" 2>&1 &
  PIDS+=($!)
  echo "  $name démarré (logs/$name.log)"
}

echo "Mode $MODE avec $N philosophes"
start monitor monitor-service/target/monitor-service-$VERSION.jar

PHILO_MODE=$MODE
case "$MODE" in
  supervised|pair)
    start supervisor supervisor-service/target/supervisor-service-$VERSION.jar --supervisor.forks="$N" --supervisor.locked=false --supervisor.simulated-work-ms="${WORK_MS:-0}" ;;
  pair-locked)
    PHILO_MODE=pair
    start supervisor supervisor-service/target/supervisor-service-$VERSION.jar --supervisor.forks="$N" --supervisor.locked=true --supervisor.simulated-work-ms="${WORK_MS:-0}" ;;
  zookeeper)
    docker rm -f philo-zookeeper >/dev/null 2>&1 || true
    docker run -d --name philo-zookeeper -p 2181:2181 zookeeper:3.9 >/dev/null
    echo "  ZooKeeper démarré (Docker, port 2181)" ;;
esac

PEERS=""
for ((i = 0; i < N; i++)); do PEERS+="http://localhost:$((9000 + i)),"; done
PEERS=${PEERS%,}

sleep 4 # laisse le moniteur et le superviseur démarrer
for ((i = 0; i < N; i++)); do
  # shellcheck disable=SC2086
  start "philosopher-$i" philosopher-service/target/philosopher-service-$VERSION.jar \
    --server.port=$((9000 + i)) --philosopher.id=$i --philosopher.count="$N" \
    --philosopher.mode="$PHILO_MODE" --philosopher.peers="$PEERS" $EXTRA
done

echo
echo "Tableau de bord : http://localhost:8080"
echo "État d'un philosophe : http://localhost:9000/api/state"
[ "$PHILO_MODE" = "token" ] && echo "État du protocole : http://localhost:9000/token/state"
echo "Ctrl+C pour arrêter."
wait
