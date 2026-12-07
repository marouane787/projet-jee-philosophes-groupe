package fr.philo.philosopher.token;

import fr.philo.philosopher.LamportClock;
import fr.philo.philosopher.forks.Forks;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLongArray;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests de concurrence et de résilience du protocole, sans HTTP : les philosophes
 * sont des threads et le réseau est simulé en mémoire. On peut ainsi ajouter des
 * délais et des pertes de messages facilement, et faire beaucoup de repas en peu de temps.
 */
class TokenSimulationTest {

    /** Faux réseau : livraison asynchrone avec délai aléatoire et pertes éventuelles. */
    static class FakeNetwork implements Messenger {
        final List<TokenProtocol> nodes = new ArrayList<>();
        final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        final int maxDelayMs;
        final double lossRate;
        final Random random = new Random(1);
        final AtomicInteger lost = new AtomicInteger();

        FakeNetwork(int maxDelayMs, double lossRate) {
            this.maxDelayMs = maxDelayMs;
            this.lossRate = lossRate;
        }

        private synchronized boolean lose() {
            return random.nextDouble() < lossRate;
        }

        private void deliver(Runnable r) {
            executor.submit(() -> {
                try {
                    if (maxDelayMs > 0) {
                        Thread.sleep(ThreadLocalRandom.current().nextInt(maxDelayMs + 1));
                    }
                    r.run();
                } catch (InterruptedException ignored) {
                    // arrêt du test
                }
            });
        }

        @Override
        public Delivery sendRequest(int to, Request request) {
            if (lose()) {
                lost.incrementAndGet();
                return Delivery.DELIVERED; // perdu en silence : seule la retransmission peut sauver
            }
            deliver(() -> nodes.get(to).onRequest(request));
            return Delivery.DELIVERED;
        }

        @Override
        public Delivery sendToken(int to, int fork, int from, long clock) {
            if (lose()) {
                lost.incrementAndGet();
                return Delivery.NOT_DELIVERED; // comme une connexion refusée
            }
            deliver(() -> nodes.get(to).onToken(fork, from, clock));
            return Delivery.DELIVERED;
        }

        @Override
        public Delivery sendDone(int to, int from, long requestClock, long clock) {
            if (lose()) {
                lost.incrementAndGet();
                return Delivery.DELIVERED;
            }
            deliver(() -> nodes.get(to).onDone(from, requestClock, clock));
            return Delivery.DELIVERED;
        }
    }

    record Result(long[] meals, List<String> violations, FakeNetwork network) { }

    /** Fait tourner N philosophes pendant durationMs et surveille l'usage des fourchettes. */
    static Result simulate(int n, long durationMs, int maxDelayMs, double lossRate) throws Exception {
        FakeNetwork network = new FakeNetwork(maxDelayMs, lossRate);
        for (int i = 0; i < n; i++) {
            network.nodes.add(new TokenProtocol(i, n, Forks.forksOf(i, n), new LamportClock(), network, 50));
        }
        AtomicIntegerArray users = new AtomicIntegerArray(n); // combien de philosophes utilisent chaque fourchette
        AtomicLongArray meals = new AtomicLongArray(n);
        List<String> violations = Collections.synchronizedList(new ArrayList<>());

        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int me = i;
            TokenProtocol protocol = network.nodes.get(i);
            Thread t = new Thread(() -> {
                try {
                    while (!Thread.currentThread().isInterrupted()) {
                        Thread.sleep(ThreadLocalRandom.current().nextInt(1, 5)); // pense
                        protocol.acquire();                                       // a faim
                        for (int f : protocol.myForks()) {                        // mange
                            if (users.incrementAndGet(f) > 1) {
                                violations.add("fourchette " + f + " utilisée par plusieurs philosophes (P" + me + ")");
                            }
                        }
                        Thread.sleep(ThreadLocalRandom.current().nextInt(1, 4));
                        for (int f : protocol.myForks()) {
                            users.decrementAndGet(f);
                        }
                        meals.incrementAndGet(me);
                        protocol.release();
                    }
                } catch (InterruptedException ignored) {
                    // fin
                }
            });
            threads.add(t);
        }
        // tâche de retransmission des jetons, comme le @Scheduled du vrai service
        var retry = Executors.newSingleThreadScheduledExecutor();
        retry.scheduleWithFixedDelay(() -> network.nodes.forEach(TokenProtocol::retry), 50, 50, TimeUnit.MILLISECONDS);

        threads.forEach(Thread::start);
        Thread.sleep(durationMs);
        threads.forEach(Thread::interrupt);
        for (Thread t : threads) {
            t.join(2000);
        }
        retry.shutdownNow();
        network.executor.shutdownNow();

        long[] result = new long[n];
        for (int i = 0; i < n; i++) {
            result[i] = meals.get(i);
        }
        return new Result(result, violations, network);
    }

    @Test
    @DisplayName("Concurrence : 5 philosophes, jamais deux sur la même fourchette, tout le monde mange")
    void safetyAndLivenessWithFiveThreads() throws Exception {
        Result r = simulate(5, 3000, 0, 0);

        assertTrue(r.violations().isEmpty(), r.violations().toString());
        for (int i = 0; i < 5; i++) {
            assertTrue(r.meals()[i] > 10, "P" + i + " n'a mangé que " + r.meals()[i] + " fois");
        }
        System.out.println("Repas sans panne : " + java.util.Arrays.toString(r.meals()));
    }

    @Test
    @DisplayName("Équité : aucun philosophe ne mange beaucoup moins que les autres")
    void fairness() throws Exception {
        Result r = simulate(7, 3000, 0, 0);

        long min = Long.MAX_VALUE;
        long max = 0;
        for (long m : r.meals()) {
            min = Math.min(min, m);
            max = Math.max(max, m);
        }
        System.out.println("Repas (7 philosophes) : " + java.util.Arrays.toString(r.meals()));
        assertTrue(max <= 3 * min, "écart trop grand entre philosophes : min=" + min + " max=" + max);
    }

    @Test
    @DisplayName("Résilience : messages retardés (jusqu'à 20 ms)")
    void delayedMessages() throws Exception {
        Result r = simulate(5, 3000, 20, 0);

        assertTrue(r.violations().isEmpty(), r.violations().toString());
        for (long m : r.meals()) {
            assertTrue(m > 0);
        }
        System.out.println("Repas avec délais : " + java.util.Arrays.toString(r.meals()));
    }

    @Test
    @DisplayName("Résilience : 10 % de messages perdus, la retransmission permet de continuer")
    void lostMessages() throws Exception {
        Result r = simulate(5, 4000, 5, 0.10);

        assertTrue(r.violations().isEmpty(), r.violations().toString());
        for (long m : r.meals()) {
            assertTrue(m > 0, "un philosophe n'a jamais mangé malgré les retransmissions");
        }
        assertTrue(r.network().lost.get() > 0);
        System.out.println("Repas avec pertes : " + java.util.Arrays.toString(r.meals())
                + ", messages perdus : " + r.network().lost.get());
    }

    @Test
    @DisplayName("Après l'arrêt, chaque jeton existe exactement une fois")
    void tokensAreConserved() throws Exception {
        int n = 5;
        FakeNetwork network = new FakeNetwork(0, 0);
        for (int i = 0; i < n; i++) {
            network.nodes.add(new TokenProtocol(i, n, Forks.forksOf(i, n), new LamportClock(), network, 50));
        }
        // tout le monde demande en même temps, une seule fois
        List<Thread> threads = new ArrayList<>();
        for (TokenProtocol p : network.nodes) {
            Thread t = new Thread(() -> {
                try {
                    p.acquire();
                    Thread.sleep(5);
                    p.release();
                } catch (InterruptedException ignored) {
                    // rien
                }
            });
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) {
            t.join(5000);
        }
        Thread.sleep(200); // laisse arriver les derniers messages

        List<Integer> all = new ArrayList<>();
        network.nodes.forEach(p -> all.addAll(p.heldTokens()));
        Collections.sort(all);
        assertEquals(List.of(0, 1, 2, 3, 4), all);
        network.executor.shutdownNow();
    }
}
