package fr.philo.philosopher.cluster;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Partie 5 : Master et Workers sont de vrais microservices, les tâches passent en HTTP. */
class GraphClusterTest {

    private final RestClient http = RestClient.create();

    @Test
    @DisplayName("Degrés distribués sur 3 Workers HTTP")
    void distributedDegrees() {
        try (Cluster cluster = Cluster.start(4, "free")) {
            Map<?, ?> report = http.post()
                    .uri(cluster.url(0) + "/graph/master/degrees?nodes=5000&edges=20000&workers=3")
                    .retrieve().body(Map.class);

            assertEquals(true, report.get("correct"));
            assertEquals(40000, ((Number) report.get("degreeSum")).intValue());
        }
    }

    @Test
    @DisplayName("Un Worker injoignable : sa tâche est relancée et le résultat reste correct")
    void deadWorker() {
        try (Cluster cluster = Cluster.start(3, "free")) {
            String workers = cluster.url(1) + "," + "http://localhost:1" + "," + cluster.url(2);
            Map<?, ?> report = http.post()
                    .uri(cluster.url(0) + "/graph/master/degrees?nodes=3000&edges=10000&workerUrls={w}", workers)
                    .retrieve().body(Map.class);

            assertEquals(true, report.get("correct"));
            assertTrue(report.get("log").toString().contains("relancée"), report.get("log").toString());
        }
    }

    @Test
    @DisplayName("Un Worker trop lent : délai dépassé, tâche relancée, résultat correct")
    void slowWorker() {
        try (Cluster cluster = Cluster.start(3, "free",
                i -> i == 2 ? Map.of("philosopher.fault-delay-ms", 3000) : Map.of())) {
            Map<?, ?> report = http.post()
                    .uri(cluster.url(0) + "/graph/master/degrees?nodes=3000&edges=10000&workers=2&timeoutMs=1000")
                    .retrieve().body(Map.class);

            assertEquals(true, report.get("correct"));
        }
    }

    @Test
    @DisplayName("Accessibilité distribuée : même réponse que le parcours séquentiel")
    void distributedReachability() {
        try (Cluster cluster = Cluster.start(4, "free")) {
            for (int target : List.of(10, 4999)) {
                Map<?, ?> report = http.post()
                        .uri(cluster.url(0) + "/graph/master/reachability?nodes=5000&edges=8000&source=0&target={t}", target)
                        .retrieve().body(Map.class);
                assertEquals(true, report.get("correct"), report.toString());
            }
        }
    }
}
