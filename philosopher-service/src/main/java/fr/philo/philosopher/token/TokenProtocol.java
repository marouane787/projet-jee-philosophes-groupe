package fr.philo.philosopher.token;

import fr.philo.philosopher.LamportClock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Partie 3.3 : protocole distribué par jetons (inspiré de Ricart-Agrawala).
 *
 * Principe
 *  - Il y a un jeton par fourchette. Au départ le philosophe Pi possède le jeton Fi.
 *  - Règle d'attribution : Pi utilise les fourchettes i et (i+1) mod N.
 *  - Pour manger, Pi diffuse REQUEST(i, horloge, fourchettes) à tout le monde.
 *  - Chaque philosophe mémorise les demandes reçues (map "pending").
 *  - Un philosophe qui possède un jeton f le donne à la demande la plus ancienne qui
 *    en a besoin, SAUF :
 *      a) s'il est en train de manger avec f ;
 *      b) s'il a lui-même une demande plus ancienne qui a besoin de f.
 *  - Quand Pi a les deux jetons, il mange. Ensuite il redistribue les jetons demandés
 *    et diffuse DONE pour que les autres oublient sa demande.
 *
 * Pourquoi ça marche
 *  - Exclusion mutuelle : un jeton existe en un seul exemplaire et on ne mange
 *    qu'avec les deux jetons.
 *  - Pas d'interblocage : les demandes sont totalement ordonnées (horloge, id).
 *    La plus ancienne demande obtient forcément tous ses jetons : personne ne la refuse.
 *  - Pas de famine : grâce aux horloges de Lamport, une demande émise après avoir
 *    reçu la mienne a une horloge plus grande, elle passe après moi. Chaque autre
 *    philosophe peut me doubler au plus une fois.
 *  - Messages perdus : une demande non satisfaite est renvoyée toutes les retryMs.
 *
 * Concurrence : plusieurs requêtes HTTP arrivent en même temps sur des threads
 * différents. Tout l'état est protégé par le moniteur de l'objet (synchronized).
 * Les envois réseau se font EN DEHORS du verrou, et dans un autre thread :
 * un message reçu est traité tout de suite (mise à jour de l'état local) et la
 * réponse HTTP part immédiatement. Si on envoyait le jeton suivant depuis le thread
 * qui traite la requête, on créerait des chaînes d'attente entre services
 * (A attend B qui attend C qui attend A...) : c'est le bug que nous avons eu
 * pendant les tests d'intégration.
 */
public class TokenProtocol {

    private static final Logger log = LoggerFactory.getLogger(TokenProtocol.class);

    private final int me;
    private final int count;
    private final List<Integer> myForks;
    private final List<Integer> others;
    private final LamportClock clock;
    private final Messenger messenger;
    private final long retryMs;
    private final ExecutorService broadcaster = Executors.newVirtualThreadPerTaskExecutor();

    // ---- état partagé (protégé par synchronized) ----
    private final Set<Integer> held = new TreeSet<>();
    private final Map<Integer, Request> pending = new LinkedHashMap<>();
    private final Map<Integer, Long> lastDone = new HashMap<>();
    private Request myRequest;
    private boolean eating;

    // ---- statistiques ----
    private long tokensSent;
    private long tokensReceived;
    private long retransmissions;
    private long failedTransfers;
    private long duplicateTokens;

    private record Transfer(int to, int fork, long clock) { }

    public TokenProtocol(int me, int count, List<Integer> myForks, LamportClock clock, Messenger messenger, long retryMs) {
        this(me, count, myForks, clock, messenger, retryMs, true);
    }

    /**
     * @param createOwnToken false si le philosophe redémarre après une panne et qu'un
     *                       autre philosophe possède déjà son jeton (voir PhilosopherConfig)
     */
    public TokenProtocol(int me, int count, List<Integer> myForks, LamportClock clock, Messenger messenger,
                         long retryMs, boolean createOwnToken) {
        this.me = me;
        this.count = count;
        this.myForks = List.copyOf(myForks);
        this.clock = clock;
        this.messenger = messenger;
        this.retryMs = retryMs;
        this.others = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            if (i != me) {
                others.add(i);
            }
        }
        if (createOwnToken) {
            held.add(me); // Pi gère la fourchette Fi au départ
        }
    }

    public List<Integer> myForks() {
        return myForks;
    }

    // ===================================================================
    //  Côté philosophe : demander et rendre les fourchettes
    // ===================================================================

    /** Bloque jusqu'à posséder les deux jetons. */
    public void acquire() throws InterruptedException {
        Request request;
        synchronized (this) {
            if (myRequest != null) {
                throw new IllegalStateException("demande déjà en cours");
            }
            request = new Request(me, clock.tick(), myForks);
            myRequest = request;
            if (held.containsAll(myForks)) {
                eating = true;
                return;
            }
        }
        broadcast(request);

        try {
            while (true) {
                synchronized (this) {
                    long deadline = System.currentTimeMillis() + retryMs;
                    while (!held.containsAll(myForks)) {
                        long remaining = deadline - System.currentTimeMillis();
                        if (remaining <= 0) {
                            break;
                        }
                        wait(remaining);
                    }
                    if (held.containsAll(myForks)) {
                        eating = true;
                        return;
                    }
                    retransmissions++;
                }
                // pas encore les deux jetons après retryMs : on renvoie la MÊME demande
                // (même horloge, donc on garde notre priorité). Les doublons sont sans effet.
                log.debug("P{} renvoie sa demande {}", me, request);
                broadcast(request);
            }
        } catch (InterruptedException e) {
            cancel();
            throw e;
        }
    }

    /** Fin du repas : on redistribue les jetons demandés et on prévient tout le monde. */
    public void release() {
        List<Transfer> transfers;
        long requestClock;
        long now;
        synchronized (this) {
            if (myRequest == null) {
                return;
            }
            requestClock = myRequest.clock();
            myRequest = null;
            eating = false;
            now = clock.tick();
            transfers = computeTransfers();
        }
        send(transfers);
        for (int other : others) {
            broadcaster.submit(() -> messenger.sendDone(other, me, requestClock, now));
        }
    }

    /** Abandon d'une demande (arrêt du service pendant l'attente). */
    private void cancel() {
        release();
    }

    // ===================================================================
    //  Côté réseau : messages reçus des autres philosophes
    // ===================================================================

    public void onRequest(Request request) {
        List<Transfer> transfers;
        synchronized (this) {
            clock.update(request.clock());
            if (request.from() == me) {
                return;
            }
            Long done = lastDone.get(request.from());
            if (done != null && request.clock() <= done) {
                return; // vieille demande déjà servie (arrivée en retard ou renvoyée)
            }
            Request known = pending.get(request.from());
            if (known == null || request.clock() > known.clock()) {
                pending.put(request.from(), request);
            }
            transfers = computeTransfers();
        }
        send(transfers);
    }

    public void onToken(int fork, int from, long senderClock) {
        List<Transfer> transfers;
        synchronized (this) {
            clock.update(senderClock);
            if (!held.add(fork)) {
                duplicateTokens++; // ne doit jamais arriver : ce serait un bug du protocole
                log.error("P{} reçoit un jeton {} qu'il possède déjà !", me, fork);
            }
            tokensReceived++;
            notifyAll(); // réveille acquire() qui attend peut-être ce jeton
            transfers = computeTransfers();
        }
        send(transfers);
    }

    public void onDone(int from, long requestClock, long senderClock) {
        synchronized (this) {
            clock.update(senderClock);
            lastDone.merge(from, requestClock, Math::max);
            Request known = pending.get(from);
            if (known != null && known.clock() <= requestClock) {
                pending.remove(from);
            }
        }
    }

    /** Appelée régulièrement : retente les transferts qui avaient échoué. */
    public void retry() {
        List<Transfer> transfers;
        synchronized (this) {
            transfers = computeTransfers();
        }
        send(transfers);
    }

    /**
     * Arrêt propre du service : on ne doit pas emporter de jetons avec soi.
     * Chaque jeton est donné à la plus ancienne demande, ou à défaut à un autre
     * philosophe qui utilise cette fourchette. (Un arrêt brutal, kill -9 ou coupure
     * de courant, perd les jetons : voir les limites dans le rapport.)
     */
    public void shutdown() {
        Map<Integer, List<Integer>> candidatesByFork = new LinkedHashMap<>();
        synchronized (this) {
            myRequest = null;
            eating = false;
            for (Integer fork : held) {
                List<Integer> candidates = new ArrayList<>();
                Request best = oldestRequestFor(fork);
                if (best != null) {
                    candidates.add(best.from());
                }
                candidates.add(fork != me ? fork : (me - 1 + count) % count); // l'autre utilisateur de la fourchette
                candidates.addAll(others);
                candidatesByFork.put(fork, candidates);
            }
            held.clear();
        }
        candidatesByFork.forEach((fork, candidates) -> {
            for (int to : candidates) {
                if (to != me && messenger.sendToken(to, fork, me, clock.tick()) == Messenger.Delivery.DELIVERED) {
                    log.info("P{} s'arrête et confie le jeton {} à P{}", me, fork, to);
                    return;
                }
            }
            log.error("P{} s'arrête sans avoir pu confier le jeton {}", me, fork);
        });
        broadcaster.shutdown();
    }

    // ===================================================================
    //  Cœur du protocole
    // ===================================================================

    /**
     * Décide quels jetons donner et à qui. Appelée avec le verrou.
     * Les jetons choisis sont retirés de "held" tout de suite : ainsi deux threads
     * ne peuvent jamais envoyer le même jeton.
     */
    private List<Transfer> computeTransfers() {
        List<Transfer> transfers = new ArrayList<>();
        for (Integer fork : new ArrayList<>(held)) {
            boolean iNeedIt = myRequest != null && myRequest.forks().contains(fork);
            if (eating && iNeedIt) {
                continue; // règle a) on ne donne pas une fourchette pendant qu'on mange
            }
            Request best = oldestRequestFor(fork);
            if (best == null) {
                continue; // personne d'autre ne la veut : on la garde
            }
            if (iNeedIt && myRequest.isOlderThan(best)) {
                continue; // règle b) ma demande est prioritaire
            }
            held.remove(fork);
            transfers.add(new Transfer(best.from(), fork, clock.tick()));
        }
        return transfers;
    }

    private Request oldestRequestFor(int fork) {
        Request best = null;
        for (Request r : pending.values()) {
            if (r.forks().contains(fork) && (best == null || r.isOlderThan(best))) {
                best = r;
            }
        }
        return best;
    }

    /** Envoi des jetons dans un autre thread (voir le commentaire de la classe). */
    private void send(List<Transfer> transfers) {
        if (!transfers.isEmpty()) {
            broadcaster.submit(() -> deliver(transfers));
        }
    }

    private void deliver(List<Transfer> transfers) {
        for (Transfer t : transfers) {
            Messenger.Delivery result = messenger.sendToken(t.to(), t.fork(), me, t.clock());
            synchronized (this) {
                switch (result) {
                    case DELIVERED -> tokensSent++;
                    case NOT_DELIVERED -> {
                        // le destinataire est injoignable : on garde le jeton
                        // et on oublie sa demande (s'il est vivant, il la renverra)
                        failedTransfers++;
                        held.add(t.fork());
                        pending.remove(t.to());
                        notifyAll();
                        log.warn("P{} : P{} injoignable, le jeton {} est conservé", me, t.to(), t.fork());
                    }
                    case UNKNOWN -> {
                        // on ne sait pas si le jeton est arrivé. On préfère le considérer
                        // comme envoyé : risquer de perdre un jeton (blocage) plutôt que
                        // de le dupliquer (deux philosophes avec la même fourchette).
                        failedTransfers++;
                        log.error("P{} : transfert du jeton {} vers P{} incertain", me, t.fork(), t.to());
                    }
                }
            }
        }
    }

    private void broadcast(Request request) {
        for (int other : others) {
            broadcaster.submit(() -> messenger.sendRequest(other, request));
        }
    }

    // ===================================================================
    //  Observation (GET /token/state, tests)
    // ===================================================================

    public synchronized Map<String, Object> state() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("id", me);
        s.put("clock", clock.get());
        s.put("myForks", myForks);
        s.put("heldTokens", new ArrayList<>(held));
        s.put("eating", eating);
        s.put("myRequest", myRequest);
        s.put("pendingRequests", new ArrayList<>(pending.values()));
        s.put("tokensSent", tokensSent);
        s.put("tokensReceived", tokensReceived);
        s.put("retransmissions", retransmissions);
        s.put("failedTransfers", failedTransfers);
        s.put("duplicateTokens", duplicateTokens);
        return s;
    }

    public synchronized Set<Integer> heldTokens() {
        return new TreeSet<>(held);
    }

    public synchronized boolean isEating() {
        return eating;
    }

    public synchronized long duplicateTokens() {
        return duplicateTokens;
    }
}
