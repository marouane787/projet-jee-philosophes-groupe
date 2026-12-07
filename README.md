# Le dîner des philosophes en microservices

Projet JEE, Master Informatique. Groupe : Marouane, Hugo, Léandre

Chaque philosophe est un microservice Spring Boot qui pense, a faim puis mange. On part de philosophes
sans ressource partagée, puis on ajoute les fourchettes de plusieurs façons : superviseur naïf, superviseur
avec verrou, protocole distribué par jetons et verrous ZooKeeper. Le projet se termine par un calcul
distribué sur un graphe (Master / Workers) et un déploiement Docker / Kafka / Kubernetes.

- Rapport technique : [`docs/RAPPORT.md`](docs/RAPPORT.md)
- Résultats des tests et mesures : dans le rapport, parties 4 et 5

## Organisation

| Module | Rôle | Port |
|---|---|---|
| `common` | classes partagées (`Event`, `EventType`) | |
| `monitor-service` | reçoit les événements, reconstruit l'historique, tableau de bord web | 8080 |
| `supervisor-service` | gère les fourchettes (parties 2 et 3.1 / 3.2) | 8090 |
| `philosopher-service` | le philosophe (5 modes) + Master / Worker du graphe | 9000 + id |

Le mode du philosophe (`philosopher.mode`) choisit la partie de l'énoncé :

| Mode | Partie | Classe |
|---|---|---|
| `free` | 1. Philosophes gâtés | `forks/NoForks` |
| `supervised` | 2. Superviseur naïf, une fourchette à la fois | `forks/SupervisedForks` |
| `pair` | 3.1 / 3.2. Les deux fourchettes d'un coup (verrou côté superviseur) | `forks/PairForks` |
| `token` | 3.3. Protocole distribué par jetons | `token/TokenProtocol` |
| `zookeeper` | 3.4. Verrous distribués ZooKeeper | `forks/ZooKeeperForks` |

## Lancer le projet

### Avec Docker (tout le système en une commande)

Prérequis : Docker Desktop.

```bash
docker compose up --build            # protocole à jetons (par défaut)
MODE=zookeeper docker compose up     # partie 3.4
MODE=pair docker compose up          # partie 3.2 (superviseur avec verrou)
docker compose down                  # tout arrêter
```

Cela lance Kafka, ZooKeeper, le moniteur, le superviseur, 5 philosophes et Prometheus.
Les événements passent par Kafka.

- Tableau de bord : http://localhost:8080
- Prometheus : http://localhost:9090
- État d'un philosophe : http://localhost:9000/api/state (ports 9000 à 9004)
- État du protocole à jetons : http://localhost:9000/token/state

### Sans Docker

Prérequis : Java 21 ou plus récent (Maven n'est pas nécessaire, le projet contient `mvnw`).

```bash
./mvnw package -DskipTests       # construit les jars
./run.sh 5 free                  # partie 1
./run.sh 5 supervised            # partie 2   (interblocage visible en quelques secondes)
WORK_MS=20 ./run.sh 5 pair       # partie 3.1 (sans verrou : conflits visibles sur le tableau de bord)
WORK_MS=20 ./run.sh 5 pair-locked # partie 3.2 (avec verrou : aucun conflit)
./run.sh 5 token                 # partie 3.3
./run.sh 5 zookeeper             # partie 3.4 (ZooKeeper est lancé avec Docker)
```

Ctrl+C arrête tout. Les logs sont dans `logs/`. Pour des repas plus rapides :
`EXTRA="--philosopher.think-max-ms=60 --philosopher.eat-max-ms=60" ./run.sh 5 token`.

### Calcul sur un graphe (partie 5)

Une fois des philosophes lancés, n'importe lequel peut jouer le Master :

```bash
curl -X POST "localhost:9000/graph/master/degrees?nodes=100000&edges=500000&workers=4"
curl -X POST "localhost:9000/graph/master/reachability?nodes=100000&edges=300000&source=0&target=99999"
./scripts/benchmark.sh           # mesures en faisant varier les Workers et la taille
```

### Kubernetes

Avec Kubernetes activé (par exemple dans Docker Desktop), après `docker compose build` :

```bash
kubectl apply -k deploy/k8s
kubectl -n philosophes get pods
```

Tableau de bord sur http://localhost:30080, Prometheus sur http://localhost:30090.

## Tests

```bash
./mvnw verify      # 77 tests, environ 2 minutes 30
```

Les tests d'intégration démarrent de vrais microservices (plusieurs contextes Spring Boot qui se parlent
en HTTP) et un ZooKeeper embarqué. Ils n'ont pas besoin de Docker.

## API

### Philosophe

| Méthode | URL | Description |
|---|---|---|
| GET | `/api/state` | état, nombre de repas, horloge |
| POST | `/api/start`, `/api/stop` | démarre / arrête la boucle |
| POST | `/token/request` | reçoit une demande (corps : `{from, clock, forks}`) |
| POST | `/token/transfer?fork&from&clock` | reçoit un jeton |
| POST | `/token/done?from&requestClock&clock` | un philosophe a fini de manger |
| GET | `/token/state` | jetons possédés, demandes mémorisées, statistiques |
| POST | `/graph/master/degrees?nodes&edges&workers&seed&timeoutMs` | calcul des degrés (Master) |
| POST | `/graph/master/reachability?nodes&edges&source&target&workers` | accessibilité (Master) |
| POST | `/graph/worker/...` | tâches envoyées aux Workers |

### Moniteur

| Méthode | URL | Description |
|---|---|---|
| POST | `/api/events` | reçoit un événement (HTTP) |
| GET | `/api/events?limit=100` | historique trié (horloge de Lamport, puis id) |
| GET | `/api/state` | état de chaque philosophe + conflits détectés |
| DELETE | `/api/events` | remise à zéro |

### Superviseur

| Méthode | URL | Description |
|---|---|---|
| GET | `/forks`, `/forks/{f}` | état des fourchettes |
| POST | `/forks/{f}/take?philosopher`, `/forks/{f}/release?philosopher` | partie 2 |
| POST | `/pairs/take?philosopher&left&right`, `/pairs/release?...` | parties 3.1 / 3.2 |

Toutes les applications exposent aussi `/actuator/health` et `/actuator/prometheus`.
