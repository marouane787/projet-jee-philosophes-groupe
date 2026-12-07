# Rapport technique : le dîner des philosophes en microservices

Projet JEE, Master Informatique. Groupe : Marouane, Hugo, Léandre

## Sommaire

1. Architecture générale
2. Partie 1 : philosophes gâtés
3. Partie 2 : superviseur naïf
4. Partie 3.1 et 3.2 : section critique, sans puis avec verrou
5. Partie 3.3 : protocole distribué par jetons
6. Partie 3.4 : comparaison avec ZooKeeper
7. Partie 4 : stratégie de tests et résultats
8. Partie 5 : calcul distribué sur un graphe (Master / Workers)
9. Partie 6 : approche DevOps
10. Difficultés rencontrées et solutions
11. Limites et pistes d'amélioration

Toutes les mesures de ce rapport ont été faites sur un MacBook (Apple M4, 10 cœurs), Java 25,
Spring Boot 3.5, Docker Desktop.

---

## 1. Architecture générale

```
                    ┌───────────────────────┐
                    │    monitor-service    │  tableau de bord web (8080)
                    │  historique + conflits│
                    └──────────▲────────────┘
                 HTTP ou Kafka │ événements HUNGRY / EATING / DONE
     ┌────────────┬────────────┼────────────┬────────────┐
┌────┴────┐  ┌────┴────┐  ┌────┴────┐  ┌────┴────┐  ┌────┴────┐
│   P0    │  │   P1    │  │   P2    │  │   P3    │  │   P4    │  philosopher-service
└────┬────┘  └────┬────┘  └────┬────┘  └────┬────┘  └────┬────┘  (9000 à 9004)
     │  messages HTTP entre philosophes (jetons, partie 3.3 ; tâches du graphe, partie 5)
     │
     ├──── HTTP ────► supervisor-service (8090)       parties 2, 3.1, 3.2
     └──── TCP  ────► ZooKeeper (2181)                partie 3.4
```

Le projet est un projet Maven avec quatre modules :

- `common` : l'événement envoyé au moniteur (`Event`) et son type (`EventType`) ;
- `monitor-service` : reçoit les événements, les trie, détecte les conflits, affiche un tableau de bord ;
- `supervisor-service` : gère l'état des fourchettes pour les parties 2 et 3 ;
- `philosopher-service` : le philosophe. Un seul code pour toutes les parties : la propriété
  `philosopher.mode` choisit la stratégie d'obtention des fourchettes.

Le choix principal de conception est l'interface `Forks` :

```java
public interface Forks {
    List<Integer> acquire() throws InterruptedException;  // bloque jusqu'à avoir les fourchettes
    void release();
}
```

La boucle du philosophe (`Philosopher.run`) est toujours la même : penser, avoir faim, `acquire()`,
manger, `release()`. Seule l'implémentation de `Forks` change (`NoForks`, `SupervisedForks`,
`PairForks`, `TokenForks`, `ZooKeeperForks`). Cela permet de comparer les solutions avec exactement
le même philosophe et le même moniteur.

**Règle d'attribution des fourchettes** (utilisée partout) : le philosophe *i* utilise les fourchettes
*i* et *(i+1) mod N*. Le protocole à jetons accepte en réalité n'importe quelle paire (la liste des
fourchettes voyage dans la demande), cette règle n'est qu'une configuration.

---

## 2. Partie 1 : philosophes gâtés

- N instances indépendantes de `philosopher-service`, durées de réflexion et de repas aléatoires
  (`philosopher.think-min-ms`, `think-max-ms`, `eat-min-ms`, `eat-max-ms`).
- Mode `free` : `NoForks.acquire()` rend tout de suite la main, tout le monde peut manger en même temps.
- À chaque changement d'état, le philosophe envoie au moniteur un `Event` :
  `(philosopherId, type, clock, time, forks, mode)`.

**Horloge logique.** Chaque philosophe possède une horloge de Lamport (`LamportClock`) :
`tick()` à chaque événement local, `update(reçue)` = `max(locale, reçue) + 1` à chaque message reçu
(en mode jetons). Le moniteur trie l'historique par `(horloge, id du philosophe)`, l'ordre total
classique de Lamport. Si un événement en a causé un autre, il apparaît avant.

**Envoi au moniteur.** Deux implémentations de `EventPublisher` :
- `HttpEventPublisher` : `POST /api/events`, dans un thread séparé. Si le moniteur est lent ou arrêté,
  le philosophe continue de vivre (l'événement est perdu, ce n'est que de l'observation) ;
- `KafkaEventPublisher` (partie 6) : un message par événement sur le topic `philosopher-events`,
  avec l'id du philosophe comme clé. Tous les événements d'un philosophe vont dans la même partition
  et gardent donc leur ordre.

**Tableau de bord.** Une page HTML (`monitor-service/src/main/resources/static/index.html`) interroge
`/api/state` et `/api/events` toutes les 700 ms. Elle affiche la table, l'état de chaque philosophe,
le nombre de repas, l'historique reconstruit et les conflits.

**Détection de conflits.** Le moniteur reconstruit les repas (EATING puis DONE d'un même philosophe) et
signale deux repas qui partagent une fourchette et se chevauchent dans le temps. Il utilise l'heure réelle
des événements : c'est valable parce que tous nos services tournent sur la même machine. C'est un
outil d'observation, pas une preuve (voir partie 4).

---

## 3. Partie 2 : superviseur naïf

Le superviseur garde un tableau `owners[f]` (id du propriétaire de la fourchette f, ou -1).
Le philosophe (`SupervisedForks`) fait exactement ce que dit l'énoncé :

1. `GET /forks/{gauche}` : est-elle libre ? si oui `POST /forks/{gauche}/take` ;
2. il **garde** la fourchette gauche et recommence pour la droite ;
3. après le repas, `release` des deux.

Le superviseur ne fait aucun contrôle global (classe `ForkTable` avec `locked=false`).

**Failles recensées par des tests** (`NaiveSupervisorFlawsTest`). Chaque test passe parce que le
comportement incorrect se produit bien :

| Faille | Test | Constat |
|---|---|---|
| Interblocage | `deadlockWhenEveryoneTakesLeftFork` | les 5 prennent leur gauche, toutes les demandes de droite sont refusées : attente circulaire |
| Course (race condition) | `raceConditionGivesSameForkTwice` | 4 threads demandent la fourchette 0 en même temps : plusieurs reçoivent « oui » |
| Libération par un autre | `anyoneCanReleaseSomeoneElsesFork` | P4 rend la fourchette de P2, P3 la prend alors que P2 mange |
| Aucun contrôle global | `noGlobalCoherenceCheck` | P3 peut prendre les fourchettes 0, 1 et 2 |

Pour rendre la course visible, `supervisor.simulated-work-ms` ajoute une pause entre « vérifier » et
« prendre ». Sans elle la fenêtre de course est très petite et le bug n'apparaît que rarement, ce qui est
justement ce qui le rend dangereux.

**Expérience réelle** (`./run.sh 5 supervised` avec des repas courts) : au bout de quelques secondes les
5 philosophes sont bloqués en `HUNGRY` avec 0 repas, et `GET /forks` renvoie
`{"owners":[0,1,2,3,4]}` : chacun tient sa fourchette gauche et attend la droite pour toujours.
Les quatre conditions de Coffman sont réunies : exclusion mutuelle, possession et attente,
pas de réquisition, attente circulaire.

---

## 4. Partie 3.1 et 3.2 : section critique

### 3.1 Sans verrou

Le philosophe demande ses deux fourchettes en une seule requête (`POST /pairs/take`). Cela supprime la
condition « possession et attente » (on n'a jamais une seule fourchette), donc plus d'interblocage.
Mais Tomcat traite les requêtes sur plusieurs threads, et le code « vérifier que les deux sont libres,
puis les réserver » n'est pas atomique : deux voisins peuvent tous les deux voir la fourchette commune
libre et recevoir « oui ».

### 3.2 Avec verrou

`ForkTable` avec `locked=true` : chaque opération est entourée d'un `ReentrantLock` (équitable).
La séquence « vérifier F_i et F_i+1, les deux libres ? réserver les deux, sinon refuser » devient une
section critique. En plus, seul le propriétaire peut rendre une fourchette.

### Résultats

Mesure sur 30 s, 5 philosophes, repas courts, pause de 20 ms dans le superviseur (`WORK_MS=20`) :

| Version | Conflits détectés par le moniteur | Repas par philosophe |
|---|---|---|
| 3.1 sans verrou | **464** | 174 à 177 |
| 3.2 avec verrou | **0** | 90 à 118 |

Sans verrou, les philosophes mangent plus... parce qu'ils mangent en même temps avec la même fourchette.
Avec le verrou il n'y a plus aucun conflit. Les tests `LockedForkTableTest` vérifient la même chose
sur des threads (une seule demande gagne, jamais deux voisins ensemble, tout ou rien, 2000 prises
concurrentes sans conflit).

**Limite observée :** avec le verrou, l'écart entre philosophes (90 contre 118) montre que la solution
n'est pas équitable. Le philosophe refusé réessaie après une attente aléatoire, il n'y a pas de file
d'attente : un philosophe peut être doublé plusieurs fois de suite par ses voisins (risque de famine).
Le protocole à jetons et ZooKeeper corrigent ce point.

---

## 5. Partie 3.3 : protocole distribué par jetons

### 5.1 Principe

- Il n'y a plus de superviseur. Chaque fourchette a **un jeton unique**. Au départ, Pi possède le jeton Fi.
- Pi utilise les fourchettes `i` et `(i+1) mod N` (règle d'attribution).
- Pour manger, Pi **diffuse** `REQUEST(i, horloge, fourchettes)` à tous les autres philosophes.
- Chaque philosophe **mémorise** les demandes reçues (map `pending`, une demande par philosophe).
- Un philosophe qui possède un jeton f le donne à la **demande la plus ancienne** qui a besoin de f, sauf :
  - a) s'il est en train de manger avec f ;
  - b) s'il a lui-même une demande plus ancienne qui a besoin de f.
- Quand Pi possède ses deux jetons, il mange. À la fin, il redistribue les jetons demandés et diffuse
  `DONE` pour que les autres oublient sa demande.

« Plus ancienne » = plus petite horloge de Lamport, et à égalité plus petit identifiant
(`Request.compareTo`). Deux demandes ne sont donc jamais à égalité.

Ce protocole s'inspire de Ricart-Agrawala (demandes horodatées, priorité à la plus ancienne), mais avec
des jetons par ressource au lieu de permissions.

### 5.2 Messages (HTTP)

| Message | Endpoint | Effet chez le destinataire |
|---|---|---|
| REQUEST | `POST /token/request` | mise à jour de l'horloge, mémorisation, éventuellement envoi d'un jeton |
| TOKEN | `POST /token/transfer?fork&from&clock` | ajout du jeton, réveil du philosophe s'il attendait |
| DONE | `POST /token/done?from&requestClock&clock` | oubli de la demande servie |

Toute la logique est dans `TokenProtocol`, une classe Java sans Spring. L'envoi passe par l'interface
`Messenger` : `HttpMessenger` en production, un faux réseau ou un mock Mockito dans les tests.

### 5.3 Pourquoi ça marche (raisonnement)

**Exclusion mutuelle (sûreté).** Un jeton n'existe qu'en un exemplaire et on ne mange qu'avec les deux
jetons. Dans le code, un jeton est retiré de `held` *sous le verrou* avant d'être envoyé : deux threads
ne peuvent pas envoyer le même jeton. Un philosophe qui mange ne donne aucun de ses jetons (règle a).

**Pas d'interblocage.** Les demandes sont totalement ordonnées. Prenons la plus ancienne demande en
attente, R. Tout philosophe qui possède un jeton dont R a besoin le lui donne : il ne mange pas avec
(ou finira son repas), et il ne peut pas avoir de demande plus ancienne que R. Une fois chez R,
le jeton y reste, puisque personne n'est prioritaire sur R. R finit donc par manger. Il n'y a pas
d'attente circulaire, puisque l'attente suit toujours l'ordre des horloges.

**Pas de famine, équité.** Quand Pj reçoit ma demande, son horloge dépasse celle de ma demande. Toute
demande que Pj fera ensuite sera donc plus récente que la mienne et passera après. Chaque autre
philosophe peut me doubler **au plus une fois** (avec une demande émise avant d'avoir reçu la mienne).
L'attente est bornée.

**Demandes simultanées.** Plusieurs requêtes HTTP arrivent en même temps sur des threads différents.
Tout l'état (`held`, `pending`, `myRequest`, `eating`) est protégé par `synchronized`. Les envois réseau
se font en dehors du verrou et dans un autre thread (voir la difficulté n°2 en partie 10).

### 5.4 Délais, pertes et retransmission

- **Demande perdue** : si un philosophe n'a pas ses jetons après `retry-ms`, il **renvoie la même
  demande** (même horloge, donc même priorité). Un doublon est sans effet : on garde une demande par
  philosophe, et une demande déjà servie est ignorée grâce à `lastDone`.
- **Destinataire injoignable** (connexion refusée, nom inconnu, délai de connexion dépassé) : le jeton
  n'est sûrement pas parti, on le garde et on oublie la demande du destinataire. S'il est vivant, il la
  renverra. Une tâche planifiée (`@Scheduled`) retente régulièrement les transferts.
- **Résultat incertain** (la requête est partie mais pas de réponse) : on ne sait pas si le jeton est
  arrivé. Nous avons choisi de le considérer comme envoyé : **on préfère risquer de perdre un jeton
  (blocage) plutôt que de le dupliquer (deux philosophes avec la même fourchette)**. La sûreté passe
  avant la vivacité.
- **Arrêt propre** d'un philosophe : avant de s'arrêter, il confie ses jetons à la plus ancienne demande
  ou à l'autre utilisateur de la fourchette (`TokenProtocol.shutdown`).
- **Redémarrage** : au démarrage, le philosophe interroge les autres (`GET /token/state`). Il recale son
  horloge sur la plus grande vue, et ne recrée pas son jeton si quelqu'un l'a déjà.

### 5.5 Résultats

| Scénario | Résultat |
|---|---|
| 5 philosophes HTTP (`./run.sh 5 token`), 30 s | 0 conflit, 179 à 181 repas chacun, environ 560 jetons envoyés par philosophe, 1 à 3 retransmissions |
| Test d'intégration, 5 services HTTP, 5 s | 0 conflit, environ 60 repas chacun, les 5 jetons présents à la fin |
| Simulation 7 philosophes (threads), 3 s | 352 à 367 repas : écart maximal 4 % |
| Simulation avec 10 % de messages perdus | 0 conflit, tout le monde mange (67 à 109 repas), environ 490 messages perdus |
| Un philosophe lent (200 ms par message) | 0 conflit, tout le monde mange (8 repas chacun en 6 s : tout le monde est ralenti) |
| P2 arrêté puis redémarré (test + Docker) | 0 conflit, aucun jeton dupliqué, aucun perdu, P2 remange après redémarrage |

Le cas « un philosophe lent » montre une propriété du protocole : comme les demandes sont servies dans
l'ordre, un philosophe lent ralentit tout le monde, mais personne n'est privé.

---

## 6. Partie 3.4 : ZooKeeper et comparaison

`ZooKeeperForks` utilise la recette `InterProcessMutex` d'Apache Curator : un verrou par fourchette
(`/philosophers/forks/f`). Le philosophe prend toujours **la fourchette de plus petit numéro en premier**.
Cet ordre global sur les ressources rend l'attente circulaire impossible, donc pas d'interblocage.
La recette crée des nœuds séquentiels éphémères : les attentes sont servies dans l'ordre d'arrivée.

Mesure sur 30 s (mêmes paramètres que pour les jetons) : **0 conflit, 155 à 187 repas**.

| Critère | Protocole à jetons (3.3) | ZooKeeper (3.4) |
|---|---|---|
| Composant central | aucun | un serveur ZooKeeper (point unique de panne si non répliqué) |
| Code à écrire | protocole complet (~390 lignes avec les commentaires) | ~60 lignes |
| Exclusion mutuelle | jeton unique | garantie par ZooKeeper |
| Interblocage | évité par l'ordre total des demandes | évité par l'ordre global des fourchettes |
| Équité mesurée (30 s) | 179 à 181 repas (très équitable) | 155 à 187 (P0 et P4 se disputent la fourchette 0, prise en premier par les deux) |
| Messages | diffusion à N-1 philosophes par demande : O(N) | quelques échanges avec ZooKeeper, indépendant de N |
| Panne brutale d'un philosophe | ses jetons sont perdus, ses voisins peuvent bloquer | sa session expire, ses verrous sont libérés automatiquement (testé : `crashReleasesLocks`) |
| Redémarrage | logique spécifique (récupération horloge, pas de recréation) | rien à faire |
| Preuve de correction | à notre charge (raisonnement partie 5.3) | repose sur ZooKeeper (protocole ZAB, éprouvé) |

**Conclusion.** Le protocole à jetons n'a pas de point central et il est très équitable. Il demande
cependant beaucoup de code délicat, et il gère mal les pannes brutales. ZooKeeper est beaucoup plus
simple à utiliser et gère les pannes grâce aux nœuds éphémères, mais il ajoute une dépendance qu'il faut
elle-même rendre fiable (ensemble de 3 ou 5 serveurs en production). Pour un vrai système nous
choisirions ZooKeeper (ou etcd). Écrire le protocole nous a surtout fait comprendre ce que ces outils
résolvent.

---

## 7. Partie 4 : stratégie de tests et résultats

`./mvnw verify` lance **77 tests**, tous au vert (environ 2 min 30).

| Module | Fichier | Type | Ce qui est testé |
|---|---|---|---|
| monitor | `EventStoreTest` | unitaire | tri de Lamport, événement en retard, philosophe redémarré, détection de conflits |
| monitor | `EventControllerTest` | intégration Spring (MockMvc) | réception d'un événement, état, `/actuator/health` |
| supervisor | `NaiveSupervisorFlawsTest` | unitaire + concurrence | les 4 failles de la partie 2 et la course de la partie 3.1 |
| supervisor | `LockedForkTableTest` | concurrence | une seule demande gagne, voisins jamais ensemble, tout ou rien, test de charge |
| supervisor | `ForkControllerTest` | intégration Spring | API REST, fourchette inconnue → 404 |
| philosopher | `LamportClockTest` | unitaire | règles de l'horloge |
| philosopher | `PhilosopherTest` | unitaire (Mockito) | séquence HUNGRY → EATING → DONE, horloge croissante, libération, erreur |
| philosopher | `TokenProtocolTest` | unitaire (Mockito) | 14 tests : jeton initial, don, report pendant le repas, priorité, égalité, demande périmée, doublon, injoignable, incertain, horloge, diffusion |
| philosopher | `TokenSimulationTest` | concurrence + résilience | threads + faux réseau : sûreté, vivacité, équité, délais, 10 % de pertes, conservation des jetons |
| philosopher | `KafkaEventPublisherTest` | unitaire (Mockito) | message JSON, clé = id |
| philosopher | `TokenClusterTest` | intégration | 5 vrais services HTTP : sûreté, vivacité, conservation, philosophe lent, panne, redémarrage |
| philosopher | `ZooKeeperClusterTest` | intégration | 5 services + ZooKeeper embarqué, panne d'un philosophe |
| philosopher | `GraphWorkerTest`, `GraphMasterTest` | unitaire (Mockito) | degrés, pas de double comptage, Worker en panne / lent / tous en panne, accessibilité |
| philosopher | `GraphClusterTest` | intégration | Master + Workers HTTP, Worker injoignable, Worker lent |

**Tests d'intégration.** `Cluster` démarre N contextes Spring Boot dans la JVM du test, chacun avec son
serveur Tomcat sur un port libre. Ils communiquent réellement en HTTP. Comme ils partagent la même JVM,
on peut comparer les instants de début et de fin des repas (`System.nanoTime()`) et vérifier qu'aucun
repas partageant une fourchette n'en chevauche un autre.

**Injection de pannes.** `philosopher.fault-delay-ms` ajoute un délai à chaque message reçu (philosophe
ou Worker lent). Fermer un contexte simule une panne. Le faux réseau de `TokenSimulationTest` retarde
et perd des messages au hasard.

### Analyse : ce qui est vérifié et ce qui ne l'est pas

Les tests montrent que **dans les exécutions observées** il n'y a eu aucun conflit, aucun jeton dupliqué,
et que tout le monde a mangé. Ils ne prouvent pas que c'est vrai **dans toutes les exécutions** :

- un test n'explore qu'une petite partie des entrelacements possibles des threads et des messages.
  Un bug qui demande un ordre très précis peut passer à travers (la course de la partie 3.1 n'apparaît
  qu'avec une pause artificielle) ;
- la vivacité (« tout le monde finira par manger ») et l'absence de famine sont des propriétés
  « infinies » : un test de quelques secondes ne peut que les illustrer ;
- la détection de conflits du moniteur dépend des horloges réelles des machines.

Pour une vraie garantie il faudrait une **vérification formelle** : modéliser le protocole en TLA+
(ou Promela / SPIN) et faire vérifier par un model checker les invariants « un jeton est à un seul
endroit » et « deux voisins ne mangent jamais ensemble » sur tous les états, et la vivacité sous
hypothèse d'équité. Notre raisonnement de la partie 5.3 est une preuve informelle, pas une preuve
vérifiée.

**Limites de notre stratégie :** Kafka est testé avec un mock (pas de Testcontainers, pour que les tests
tournent sans Docker), les tests de concurrence dépendent du temps (ils pourraient être plus lents sur
une machine très chargée), et les pannes simulées sont « propres » (fermeture du contexte) : un vrai
`kill -9` en pleine émission n'est pas testé automatiquement.

---

## 8. Partie 5 : calcul distribué sur un graphe

### 8.1 Architecture Master / Worker

N'importe quel philosophe peut être Master : on appelle `/graph/master/...` sur lui. Les autres
philosophes sont les Workers (`/graph/worker/...`). Le graphe est généré à partir d'une graine
(`Graph.random(nodes, edges, seed)`), et le Master le découpe et envoie les morceaux en HTTP (JSON).

### 8.2 Partitionnement

**Partitionnement par intervalles de nœuds** : avec k Workers, la partition p possède les nœuds
`[p·taille, (p+1)·taille)` (`Partition.split`). Chaque nœud appartient à exactement une partition.

Données envoyées au Worker p : son intervalle `[from, to)` et **toutes les arêtes qui touchent au moins
un de ses nœuds**. Une arête entre deux partitions est envoyée aux deux Workers.

### 8.3 Calcul et double comptage

Le Worker compte, pour chaque arête (u, v), +1 pour u **si u est à lui** et +1 pour v **si v est à lui**.
Une arête entre deux partitions est vue par deux Workers, mais chacun ne compte que son extrémité :
**pas de double comptage** (test `edgeBetweenTwoPartitionsIsNotCountedTwice`). Le Master recopie les
résultats partiels dans un tableau global, chaque partition à sa place. Vérification automatique :
la somme des degrés vaut 2 × le nombre d'arêtes, et le résultat est comparé au calcul séquentiel
(champ `correct` de la réponse).

### 8.4 Worker en panne ou en retard

- Chaque tâche a un délai maximum (`timeoutMs`, `CompletableFuture.orTimeout`).
- Si un Worker plante ou dépasse le délai, la même tâche est **relancée sur un autre Worker**, puis en
  dernier recours **calculée par le Master**.
- Le résultat reste correct : le calcul d'une partition ne dépend que de ses données (il est
  déterministe), le refaire donne le même résultat. Une réponse tardive est ignorée : le Master ne
  remplit chaque partition qu'une seule fois.
- Le journal de la réponse (`log`) indique qui a calculé chaque partition et les relances.

Tests : `failingWorkerIsReplaced`, `slowWorkerTimesOut`, `allWorkersDown`, `deadWorker`, `slowWorker`.

### 8.5 Accessibilité

Parcours en largeur **niveau par niveau** : chaque Worker reçoit une fois les arcs qui partent de ses
nœuds. À chaque niveau, le Master envoie à chaque Worker les nœuds de la frontière qui lui appartiennent.
Le Worker renvoie leurs successeurs, puis le Master construit la frontière suivante en ignorant les nœuds
déjà visités. On s'arrête quand la cible est atteinte ou quand la frontière est vide (cible
inaccessible). Si un Worker tombe pendant le parcours, le Master reprend sa partition (il garde le
graphe complet).

### 8.6 Performances

Mesures avec `scripts/benchmark.sh` (5 philosophes dans Docker, moyenne de 3 essais, temps en ms) :

| Nœuds | Arêtes | 0 Worker (Master seul) | 1 Worker | 2 Workers | 4 Workers | Séquentiel pur |
|---|---|---|---|---|---|---|
| 10 000 | 50 000 | 10 | 17 | 17 | 23 | 0 |
| 100 000 | 500 000 | 6 | 49 | 51 | 40 | 1 |
| 500 000 | 2 000 000 | 27 | 202 | 209 | 148 | 7 |

Accessibilité (100 000 nœuds, 300 000 arcs, 10 niveaux) : 42 ms avec le Master seul, 157 / 166 / 134 ms
avec 1 / 2 / 4 Workers, contre 18 à 40 ms en séquentiel.

**Analyse.** La version distribuée est **plus lente** que le calcul séquentiel, et c'est normal :

- calculer un degré coûte quelques nanosecondes par arête (une addition), alors qu'envoyer une arête
  en JSON coûte bien plus cher (sérialisation, réseau, désérialisation). Le temps est dominé par la
  communication, pas par le calcul ;
- avec 4 Workers on gagne un peu par rapport à 1 ou 2 (148 ms contre 202 ms), parce que les envois se
  font en parallèle et que chaque message est plus petit ;
- tous nos conteneurs tournent sur la même machine : on ne gagne ni mémoire ni processeurs ;
- pour l'accessibilité, chaque niveau du parcours est une étape de synchronisation (un aller-retour par
  Worker et par niveau). Plus le graphe est « profond », plus on paie de latence.

C'est la **loi d'Amdahl** et le rapport calcul / communication : distribuer n'est rentable que si le
calcul par donnée est lourd, ou si le graphe ne tient pas dans la mémoire d'une seule machine (le vrai
cas du « Big Graph »). Améliorations possibles : format binaire au lieu de JSON, envoyer aux Workers
seulement la graine et les laisser générer leur partie, partitionnement qui réduit les arêtes coupées
(METIS par exemple).

---

## 9. Partie 6 : approche DevOps

| Besoin | Solution |
|---|---|
| Conteneurisation | `Dockerfile` multi-étapes (construction Maven puis image JRE légère, utilisateur non root), un argument `MODULE` pour les 3 services |
| Lancement complet | `docker-compose.yml` : Kafka (mode KRaft), ZooKeeper, moniteur, superviseur, 5 philosophes, Prometheus |
| Communication asynchrone | Kafka : les philosophes publient leurs événements, le moniteur les consomme (`@KafkaListener`) |
| Orchestration | Kubernetes (`deploy/k8s`, `kubectl apply -k`) : StatefulSet de 5 philosophes (noms stables `philosopher-0..4`, l'id est déduit du nom), Deployments, Services, ConfigMap |
| CI/CD | GitHub Actions (`.github/workflows/ci.yml`) : tests à chaque push, validation des manifestes Kubernetes (kubeconform), construction des images, publication sur GitHub Container Registry sur `main` |
| Supervision | Spring Boot Actuator (`/actuator/health`, `/actuator/prometheus`), Prometheus qui collecte toutes les 5 s, compteur métier `philo_events_received_total` |
| Journalisation | logs SLF4J (fichiers `logs/` avec `run.sh`, `docker compose logs`, `kubectl logs`) |
| Gestion des pannes | `restart: on-failure` (Docker), sondes liveness / readiness (Kubernetes), délais sur tous les appels HTTP, Kafka optionnel (le philosophe continue si Kafka tombe) |

Vérifications faites : `docker compose up --build` fonctionne (événements reçus par Kafka, 0 conflit,
7 cibles Prometheus « up »). Arrêter puis redémarrer `philosopher-2` ne crée ni conflit ni jeton en double.
`MODE=zookeeper` fonctionne aussi. Les manifestes Kubernetes sont validés par kubeconform
(15 ressources valides). Nous ne les avons pas déployés sur un vrai cluster.

---

## 10. Difficultés rencontrées et solutions

1. **Les tests d'intégration démarraient tous sur le port 9000.** Les propriétés passées par
   `SpringApplicationBuilder.properties()` ont une priorité *plus faible* que `application.properties`.
   Solution : les passer comme arguments de ligne de commande (`--server.port=...`), qui sont
   prioritaires.

2. **Blocage complet du protocole en HTTP alors que la simulation marchait.** Avec 5 services, toutes
   les requêtes finissaient en délai dépassé. Le thread qui traitait une requête reçue envoyait lui-même
   le jeton suivant en HTTP, et attendait la réponse d'un autre service, qui attendait un autre service...
   Les threads de Tomcat se bloquaient en chaîne. Solution : un message reçu met seulement à jour l'état
   local, la réponse HTTP part tout de suite, et les envois de jetons se font dans un autre thread. Leçon :
   ne jamais faire d'appel distant bloquant pendant le traitement d'un appel distant.

3. **Jeton perdu quand un conteneur est arrêté.** Dans Docker, le nom d'un conteneur arrêté n'existe
   plus : l'erreur était `UnknownHostException`, que nous classions en « résultat incertain ». Le jeton
   était donc considéré comme envoyé, donc perdu, et tout le monde finissait bloqué. Solution :
   toute erreur où la connexion n'a jamais été établie veut dire « pas délivré » (on garde le jeton).

4. **Redémarrage d'un philosophe.** (a) Il recréait son jeton alors qu'un autre l'avait : jeton en
   double. (b) Son horloge repartait de 0 et ses nouvelles demandes étaient prises pour de vieilles
   demandes déjà servies : il ne mangeait plus jamais. (c) À l'arrêt, les jetons envoyés en arrière-plan
   n'avaient pas le temps de partir. Solutions : interroger les autres au démarrage (horloge et jetons),
   et confier ses jetons de façon synchrone à l'arrêt (`shutdown`).

5. **Le moniteur comptait mal après un redémarrage** : il ignorait les événements avec une horloge
   logique plus petite que la dernière vue, alors qu'un philosophe redémarré repart de 0. Solution :
   comparer l'heure réelle pour l'affichage, et compter tous les repas.

6. **La course de la partie 3.1 n'apparaissait presque jamais** : il a fallu ajouter une pause
   artificielle (`simulated-work-ms`) pour la rendre reproductible dans les tests.

---

## 11. Limites et pistes d'amélioration

- **Panne brutale dans le protocole à jetons** : si un philosophe meurt (`kill -9`) en possédant un jeton,
  ce jeton est perdu, et ses voisins qui en ont besoin attendent indéfiniment. Il faudrait un mécanisme de
  régénération (détecter la perte puis se mettre d'accord sur la recréation), donc un algorithme de
  consensus. C'est exactement ce que ZooKeeper apporte.
- **Résultat incertain** : dans le cas très rare d'un délai de lecture dépassé pendant un transfert,
  le jeton peut être perdu (choix volontaire de sûreté).
- **Passage à l'échelle** : chaque demande est diffusée à tous (O(N) messages). Avec beaucoup de
  philosophes, il faudrait n'envoyer la demande qu'aux détenteurs probables des jetons.
- **Moniteur** : historique en mémoire (perdu au redémarrage), détection de conflits basée sur l'heure
  réelle.
- **ZooKeeper** : un seul serveur dans notre déploiement ; en production il en faut 3 ou 5.
- **Graphe** : sérialisation JSON coûteuse, graphe régénéré à chaque appel.
