package fr.philo.philosopher.cluster;

import fr.philo.philosopher.token.TokenProtocol;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests d'intégration du protocole à jetons : 5 microservices Spring Boot qui
 * communiquent réellement en HTTP.
 */
class TokenClusterTest {

    @Test
    @DisplayName("Intégration : 5 philosophes HTTP, exclusion mutuelle respectée et tout le monde mange")
    void fivePhilosophersOverHttp() throws Exception {
        try (Cluster cluster = Cluster.start(5, "token")) {
            cluster.startAll();
            Thread.sleep(5000);
            cluster.stopAll();

            List<String> violations = Cluster.violations(cluster.allMeals());
            assertTrue(violations.isEmpty(), violations.toString());

            long[] meals = new long[5];
            for (int i = 0; i < 5; i++) {
                meals[i] = cluster.philosopher(i).getMealCount();
                assertTrue(meals[i] > 5, "P" + i + " n'a mangé que " + meals[i] + " fois");
            }
            System.out.println("Repas par philosophe (HTTP, 5 s) : " + java.util.Arrays.toString(meals));

            // conservation : une fois tout arrêté, chaque jeton est chez exactement un philosophe
            Thread.sleep(500);
            List<Integer> tokens = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                tokens.addAll(cluster.bean(i, TokenProtocol.class).heldTokens());
                assertEquals(0, cluster.bean(i, TokenProtocol.class).duplicateTokens());
            }
            Collections.sort(tokens);
            assertEquals(List.of(0, 1, 2, 3, 4), tokens);
        }
    }

    @Test
    @DisplayName("Intégration : l'état du protocole est consultable en HTTP (GET /token/state)")
    void stateEndpoint() {
        try (Cluster cluster = Cluster.start(2, "token")) {
            Map<?, ?> state = RestClient.create().get().uri(cluster.url(1) + "/token/state")
                    .retrieve().body(Map.class);

            assertEquals(1, state.get("id"));
            assertEquals(List.of(1), state.get("heldTokens"));
        }
    }

    @Test
    @DisplayName("Résilience : un philosophe lent (200 ms par message) ne casse pas l'exclusion mutuelle")
    void slowPhilosopher() throws Exception {
        try (Cluster cluster = Cluster.start(5, "token",
                i -> i == 2 ? Map.of("philosopher.fault-delay-ms", 200) : Map.of())) {
            cluster.startAll();
            Thread.sleep(6000);
            cluster.stopAll();

            assertTrue(Cluster.violations(cluster.allMeals()).isEmpty());
            long[] meals = new long[5];
            for (int i = 0; i < 5; i++) {
                meals[i] = cluster.philosopher(i).getMealCount();
                assertTrue(meals[i] > 0, "P" + i + " n'a jamais mangé");
            }
            System.out.println("Repas avec P2 lent : " + java.util.Arrays.toString(meals));
        }
    }

    @Test
    @DisplayName("Résilience : un philosophe tombe en panne, les survivants restent corrects")
    void crashedPhilosopher() throws Exception {
        try (Cluster cluster = Cluster.start(5, "token")) {
            cluster.startAll();
            Thread.sleep(2000);

            cluster.kill(2);
            long[] before = new long[5];
            for (int i = 0; i < 5; i++) {
                before[i] = i == 2 ? 0 : cluster.philosopher(i).getMealCount();
            }
            Thread.sleep(4000);

            assertTrue(Cluster.violations(cluster.allMeals()).isEmpty());
            StringBuilder report = new StringBuilder("Repas après la panne de P2 : ");
            for (int i = 0; i < 5; i++) {
                if (i != 2) {
                    assertTrue(cluster.philosopher(i).isRunning(), "P" + i + " a planté");
                    report.append("P").append(i).append("=+")
                            .append(cluster.philosopher(i).getMealCount() - before[i]).append(" ");
                }
            }
            // pas d'assertion de vivacité ici : si P2 est mort avec un jeton, ses voisins
            // qui en ont besoin attendent (limite du protocole, voir le rapport)
            System.out.println(report);
        }
    }

    @Test
    @DisplayName("Résilience : un philosophe s'arrête puis redémarre, aucun jeton perdu ni dupliqué")
    void restartedPhilosopherDoesNotDuplicateTokens() throws Exception {
        try (Cluster cluster = Cluster.start(5, "token")) {
            cluster.startAll();
            Thread.sleep(2000);
            cluster.kill(2);
            Thread.sleep(1500);
            cluster.restart(2);
            cluster.philosopher(2).start();
            Thread.sleep(3000);
            cluster.stopAll();
            Thread.sleep(500);

            assertTrue(Cluster.violations(cluster.allMeals()).isEmpty());
            List<Integer> tokens = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                tokens.addAll(cluster.bean(i, TokenProtocol.class).heldTokens());
            }
            Collections.sort(tokens);
            // arrêt propre : P2 a confié ses jetons avant de s'arrêter, et ne les a pas recréés au redémarrage
            assertEquals(List.of(0, 1, 2, 3, 4), tokens);
            assertTrue(cluster.philosopher(2).getMealCount() > 0, "P2 doit pouvoir remanger après son redémarrage");
            System.out.println("Jetons après redémarrage de P2 : " + tokens
                    + ", repas de P2 après redémarrage : " + cluster.philosopher(2).getMealCount());
        }
    }
}
