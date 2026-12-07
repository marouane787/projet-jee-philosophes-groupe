package fr.philo.supervisor;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Partie 2 : "donner une implémentation naïve, puis recenser ses failles à l'aide d'un jeu de tests".
 *
 * Chaque test ci-dessous MONTRE une faille : il passe parce que le comportement
 * incorrect se produit bien.
 */
class NaiveSupervisorFlawsTest {

    private static final int N = 5;

    @Test
    @DisplayName("Faille 1 : interblocage si chacun prend sa fourchette gauche")
    void deadlockWhenEveryoneTakesLeftFork() {
        ForkTable table = new ForkTable(N, false, 0);

        // chaque philosophe i prend sa fourchette gauche i : le superviseur accepte
        for (int i = 0; i < N; i++) {
            assertTrue(table.take(i, i));
        }
        // puis chacun demande sa fourchette droite (i+1) % N : tout est refusé
        for (int i = 0; i < N; i++) {
            assertFalse(table.take((i + 1) % N, i));
        }
        // personne ne peut manger et personne ne rend sa fourchette : attente circulaire
    }

    @Test
    @DisplayName("Faille 2 : deux threads peuvent obtenir la même fourchette (course)")
    void raceConditionGivesSameForkTwice() throws Exception {
        // 20 ms entre "vérifier" et "prendre" pour élargir la fenêtre de course
        ForkTable table = new ForkTable(N, false, 20);

        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int p = 0; p < 4; p++) {
            int philosopher = p;
            tasks.add(() -> table.take(0, philosopher));
        }
        List<Boolean> results = Concurrency.runTogether(tasks);

        long granted = results.stream().filter(b -> b).count();
        assertTrue(granted > 1, "plusieurs philosophes ont reçu la fourchette 0 : " + granted);
    }

    @Test
    @DisplayName("Faille 3 : n'importe qui peut rendre la fourchette d'un autre")
    void anyoneCanReleaseSomeoneElsesFork() {
        ForkTable table = new ForkTable(N, false, 0);
        table.take(2, 2);

        assertTrue(table.release(2, 4)); // P4 rend la fourchette de P2...
        assertTrue(table.take(2, 3));    // ...et P3 la récupère alors que P2 mange encore
    }

    @Test
    @DisplayName("Faille 4 : aucun contrôle global (un philosophe peut prendre des fourchettes qui ne sont pas les siennes)")
    void noGlobalCoherenceCheck() {
        ForkTable table = new ForkTable(N, false, 0);

        assertTrue(table.take(0, 3));
        assertTrue(table.take(1, 3));
        assertTrue(table.take(2, 3));
        assertEquals(3, table.owner(2));
    }

    @Test
    @DisplayName("Partie 3.1 : même en demandant les deux fourchettes d'un coup, sans verrou deux voisins peuvent manger ensemble")
    void pairWithoutLockIsNotAtomic() throws Exception {
        int conflicts = 0;
        // on répète l'expérience : la course ne se produit pas forcément à chaque fois
        for (int round = 0; round < 10 && conflicts == 0; round++) {
            ForkTable table = new ForkTable(N, false, 20);
            List<Callable<Boolean>> tasks = List.of(
                    () -> table.takePair(0, 0, 1),
                    () -> table.takePair(1, 1, 2));
            List<Boolean> results = Concurrency.runTogether(tasks);
            if (results.get(0) && results.get(1)) {
                conflicts++; // P0 et P1 partagent la fourchette 1 et ont tous les deux reçu "oui"
            }
        }
        assertTrue(conflicts > 0);
    }
}
