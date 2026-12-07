package fr.philo.supervisor;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Partie 3.2 : avec le verrou, les failles précédentes disparaissent. */
class LockedForkTableTest {

    private static final int N = 5;

    @RepeatedTest(5)
    @DisplayName("Une seule demande gagne quand tout le monde veut la même fourchette")
    void onlyOneWinner() throws Exception {
        ForkTable table = new ForkTable(N, true, 5);

        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int p = 0; p < 8; p++) {
            int philosopher = p;
            tasks.add(() -> table.take(0, philosopher));
        }
        long granted = Concurrency.runTogether(tasks).stream().filter(b -> b).count();

        assertEquals(1, granted);
    }

    @RepeatedTest(5)
    @DisplayName("Deux voisins ne reçoivent jamais leur paire en même temps")
    void neighboursNeverGetPairTogether() throws Exception {
        ForkTable table = new ForkTable(N, true, 5);
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int p = 0; p < N; p++) {
            int philosopher = p;
            tasks.add(() -> table.takePair(philosopher, philosopher, (philosopher + 1) % N));
        }
        List<Boolean> results = Concurrency.runTogether(tasks);

        for (int p = 0; p < N; p++) {
            int next = (p + 1) % N;
            assertFalse(results.get(p) && results.get(next), "P" + p + " et P" + next + " mangent ensemble");
        }
        // les fourchettes réservées appartiennent bien à des gagnants
        for (int f = 0; f < N; f++) {
            int owner = table.owner(f);
            if (owner != ForkTable.FREE) {
                assertTrue(results.get(owner));
            }
        }
    }

    @Test
    @DisplayName("Tout ou rien : si une des deux fourchettes est prise, aucune n'est réservée")
    void allOrNothing() {
        ForkTable table = new ForkTable(N, true, 0);
        assertTrue(table.takePair(0, 0, 1));

        assertFalse(table.takePair(1, 1, 2));
        assertEquals(ForkTable.FREE, table.owner(2)); // la fourchette 2 n'a pas été bloquée pour rien
    }

    @Test
    @DisplayName("Seul le propriétaire peut rendre une fourchette")
    void onlyOwnerCanRelease() {
        ForkTable table = new ForkTable(N, true, 0);
        table.takePair(0, 0, 1);

        assertFalse(table.releasePair(3, 0, 1));
        assertTrue(table.releasePair(0, 0, 1));
        assertEquals(ForkTable.FREE, table.owner(0));
    }

    @Test
    @DisplayName("Test de charge : 2000 prises/libérations concurrentes, jamais deux propriétaires")
    void stressTest() throws Exception {
        ForkTable table = new ForkTable(N, true, 0);
        int[] eating = new int[N]; // nombre de philosophes qui utilisent chaque fourchette
        List<String> errors = java.util.Collections.synchronizedList(new ArrayList<>());

        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int p = 0; p < N; p++) {
            int me = p;
            int left = p;
            int right = (p + 1) % N;
            tasks.add(() -> {
                int meals = 0;
                for (int i = 0; i < 400; i++) {
                    if (table.takePair(me, left, right)) {
                        synchronized (eating) {
                            eating[left]++;
                            eating[right]++;
                            if (eating[left] > 1 || eating[right] > 1) {
                                errors.add("conflit sur " + left + "/" + right);
                            }
                        }
                        synchronized (eating) {
                            eating[left]--;
                            eating[right]--;
                        }
                        table.releasePair(me, left, right);
                        meals++;
                    }
                }
                return meals;
            });
        }
        List<Integer> meals = Concurrency.runTogether(tasks);

        assertTrue(errors.isEmpty(), errors.toString());
        assertTrue(meals.stream().mapToInt(Integer::intValue).sum() > 0);
    }
}
