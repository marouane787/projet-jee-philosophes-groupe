#!/usr/bin/env bash
# Partie 5 : mesure du temps de calcul des degrés en faisant varier
# le nombre de Workers et la taille du graphe.
# Prérequis : 5 philosophes lancés (./run.sh 5 ou docker compose up).
#   ./scripts/benchmark.sh [url-du-master]
MASTER=${1:-http://localhost:9000}
RUNS=3

printf "%-10s %-10s %-8s %-14s %-14s %s\n" "noeuds" "aretes" "workers" "distribue(ms)" "sequentiel(ms)" "correct"
for size in "10000 50000" "100000 500000" "500000 2000000"; do
  set -- $size
  for w in 0 1 2 4; do
    total=0; seq=0; ok=true
    for ((r = 0; r < RUNS; r++)); do
      json=$(curl -s -X POST "$MASTER/graph/master/degrees?nodes=$1&edges=$2&workers=$w&timeoutMs=30000")
      d=$(echo "$json" | python3 -c "import sys,json; print(json.load(sys.stdin)['distributedMs'])")
      s=$(echo "$json" | python3 -c "import sys,json; print(json.load(sys.stdin)['sequentialMs'])")
      c=$(echo "$json" | python3 -c "import sys,json; print(json.load(sys.stdin)['correct'])")
      total=$((total + d)); seq=$((seq + s))
      [ "$c" = "True" ] || ok=false
    done
    printf "%-10s %-10s %-8s %-14s %-14s %s\n" "$1" "$2" "$w" "$((total / RUNS))" "$((seq / RUNS))" "$ok"
  done
done

echo
echo "Accessibilité (parcours en largeur distribué) :"
printf "%-10s %-10s %-8s %-14s %-14s %-8s %s\n" "noeuds" "aretes" "workers" "distribue(ms)" "sequentiel(ms)" "niveaux" "accessible"
for w in 0 1 2 4; do
  json=$(curl -s -X POST "$MASTER/graph/master/reachability?nodes=100000&edges=300000&source=0&target=99999&workers=$w&timeoutMs=30000")
  echo "$json" | python3 -c "
import sys,json; d=json.load(sys.stdin)
print('%-10s %-10s %-8s %-14s %-14s %-8s %s' % (d['nodes'], d['edges'], d['workers'], d['distributedMs'], d['sequentialMs'], d['levels'], d['reachable']))"
done
