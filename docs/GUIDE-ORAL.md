# Guide pour comprendre et présenter le projet

Ce document est pour nous : dans quel ordre lire le code, et les questions que la prof risque de poser.
L'énoncé demande d'être capables d'expliquer et de défendre chaque choix. Chacun du groupe doit pouvoir
répondre à toutes les questions ci-dessous.

## 1. Ordre de lecture du code (environ 2 heures)

1. `common/.../Event.java` : ce qu'un philosophe envoie au moniteur.
2. `philosopher-service/.../Philosopher.java` : la boucle penser / faim / manger. C'est le cœur.
3. `forks/Forks.java` puis `NoForks`, `SupervisedForks`, `PairForks` : les stratégies simples.
4. `supervisor-service/.../ForkTable.java` : le même code avec et sans verrou (`locked`).
5. `supervisor-service/src/test/.../NaiveSupervisorFlawsTest.java` : les failles de la partie 2.
6. `token/Request.java` puis `token/TokenProtocol.java` : le protocole. Lire d'abord le grand
   commentaire en haut, puis `acquire`, `onRequest`, `computeTransfers`, `release`.
7. `token/TokenProtocolTest.java` : chaque test illustre une règle du protocole.
8. `forks/ZooKeeperForks.java` : la solution ZooKeeper (courte).
9. `graph/GraphMaster.java` et `graph/GraphWorker.java` : partie 5.
10. `PhilosopherConfig.java` : comment tout est assemblé selon le mode.
11. `docker-compose.yml`, `deploy/k8s/`, `.github/workflows/ci.yml` : partie 6.

Exercice conseillé : lancer `./run.sh 5 supervised` et voir l'interblocage, puis
`WORK_MS=20 ./run.sh 5 pair` et voir les conflits, puis `./run.sh 5 token` sur le tableau de bord.

## 2. Questions probables et réponses

**Pourquoi une horloge de Lamport ?**
Chaque philosophe a sa propre horloge, il n'y a pas d'heure commune fiable. Lamport donne un ordre
compatible avec la causalité : si A a causé B, horloge(A) < horloge(B). Le moniteur trie par
(horloge, id) pour reconstruire l'historique. Dans le protocole à jetons, elle sert aussi à décider
quelle demande est prioritaire.

**Pourquoi la version naïve de la partie 2 peut-elle bloquer ?**
Les 4 conditions de Coffman sont réunies : exclusion mutuelle, possession et attente (on garde la gauche
en attendant la droite), pas de réquisition, attente circulaire (P0 attend P1 qui attend P2 ... qui
attend P0). On l'a vu en vrai : `owners = [0,1,2,3,4]`.

**Demander les deux fourchettes d'un coup suffit-il ?**
Ça supprime « possession et attente », donc l'interblocage. Mais sans verrou, « vérifier puis
réserver » n'est pas atomique : deux threads Tomcat peuvent vérifier en même temps et réserver tous les
deux (464 conflits en 30 s). Il faut une section critique (3.2).

**Pourquoi un `ReentrantLock(true)` et pas `synchronized` ?**
Les deux marchent. Le `true` rend le verrou équitable (FIFO) et `lockIfNeeded()` permet d'activer ou non
le verrou avec la même classe, pour comparer 3.1 et 3.2.

**La solution avec verrou est-elle équitable ?**
Non : un philosophe refusé réessaie plus tard, sans file d'attente. Un voisin peut le doubler plusieurs
fois (on a mesuré 90 repas pour l'un contre 118 pour un autre).

**Expliquez le protocole à jetons en 30 secondes.**
Un jeton par fourchette. Pour manger, je diffuse une demande horodatée. Celui qui a un jeton le donne à
la plus ancienne demande, sauf s'il mange avec ou si sa propre demande est plus ancienne. Je mange
quand j'ai mes deux jetons, puis je les redonne et je dis « DONE ».

**Pourquoi pas d'interblocage ?**
Les demandes sont totalement ordonnées (horloge puis id). La plus ancienne demande ne se fait jamais
refuser un jeton, donc elle finit par manger. Il ne peut pas y avoir de cycle d'attente.

**Pourquoi pas de famine ?**
Dès qu'un philosophe a reçu ma demande, son horloge est plus grande que la mienne. Ses demandes
suivantes passent donc après moi. Chacun peut me doubler au plus une fois.

**Que se passe-t-il si un message est perdu ?**
Demande perdue : je la renvoie toutes les `retry-ms`, avec la même horloge (je garde ma priorité).
Les doublons sont sans effet. Jeton non délivré (connexion impossible) : on le garde et on réessaie.

**Et si on ne sait pas si le jeton est arrivé ?**
On le considère comme envoyé. Si on le gardait et qu'il était arrivé, il y aurait deux jetons pour la
même fourchette : deux philosophes pourraient manger avec. On préfère perdre la vivacité (blocage)
que la sûreté (conflit).

**Et si un philosophe tombe en panne ?**
Arrêt propre : il confie ses jetons avant de partir. Panne brutale : ses jetons sont perdus, ses voisins
peuvent bloquer. C'est la grosse limite du protocole, et l'avantage de ZooKeeper (nœuds éphémères).

**Pourquoi les envois de jetons se font dans un autre thread ?**
C'est le bug qu'on a eu (partie 10 du rapport) : si le thread qui traite une requête HTTP envoie
lui-même une requête HTTP et attend, les services s'attendent en chaîne et tout se bloque.

**Comment ZooKeeper évite-t-il l'interblocage ?**
On prend toujours la fourchette de plus petit numéro d'abord : ordre global sur les ressources, donc pas
d'attente circulaire. Le verrou Curator utilise des nœuds séquentiels : les attentes sont servies
dans l'ordre (FIFO).

**Jetons ou ZooKeeper, que choisiriez-vous ?**
ZooKeeper pour un vrai système : beaucoup moins de code, éprouvé, gère les pannes. Les jetons n'ont
pas de point central et sont très équitables, mais il faudrait un consensus pour régénérer un jeton perdu.

**Vos tests prouvent-ils que le protocole est correct ?**
Non. Ils montrent qu'il n'y a pas eu de conflit dans les exécutions testées. Un test n'explore qu'une
petite partie des entrelacements possibles. Pour une preuve il faudrait un model checker (TLA+).
Notre argument de correction est un raisonnement, pas une preuve vérifiée.

**Comment vérifiez-vous l'exclusion mutuelle dans les tests d'intégration ?**
Les services tournent dans la même JVM, donc on peut comparer leurs `System.nanoTime()`. On vérifie
qu'aucun repas qui partage une fourchette n'en chevauche un autre.

**Partie 5 : comment évitez-vous le double comptage ?**
Chaque nœud appartient à un seul Worker. Une arête entre deux partitions est envoyée aux deux, mais
chacun ne compte que son extrémité.

**Que se passe-t-il si un Worker est lent ou mort ?**
Délai maximum par tâche. Passé ce délai, la tâche est relancée sur un autre Worker, sinon calculée par
le Master. Le calcul est déterministe, donc le refaire donne le même résultat, et une réponse tardive
est ignorée.

**Pourquoi la version distribuée est-elle plus lente ?**
Le calcul d'un degré ne coûte presque rien, l'envoi des arêtes en JSON coûte beaucoup plus : c'est la
communication qui domine. Et tous les conteneurs sont sur la même machine. Distribuer est utile quand le
calcul est lourd ou quand le graphe ne tient pas sur une machine (loi d'Amdahl).

**À quoi sert Kafka ici ?**
À envoyer les événements au moniteur de façon asynchrone : si le moniteur est lent ou redémarre, les
événements attendent dans Kafka au lieu d'être perdus. La clé = id du philosophe garantit l'ordre des
événements d'un même philosophe (même partition).

**Pourquoi un StatefulSet pour les philosophes dans Kubernetes ?**
Pour avoir des noms stables (`philosopher-0` ... `philosopher-4`) : l'id du philosophe est déduit du nom
et les autres le joignent par `philosopher-3.philosopher:9000`.
