package fr.philo.philosopher.graph;

import fr.philo.philosopher.graph.GraphMaster.DegreeReport;
import fr.philo.philosopher.graph.GraphMaster.ReachReport;
import fr.philo.philosopher.graph.Messages.DegreeTask;
import fr.philo.philosopher.graph.Messages.ExpandRequest;
import fr.philo.philosopher.graph.Messages.ReachLoad;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Le Master avec des Workers simulés par Mockito. Les "bons" Workers délèguent à un
 * vrai GraphWorker ; les "mauvais" plantent ou répondent trop tard.
 */
class GraphMasterTest {

    private final GraphWorker realWorker = new GraphWorker();
    private final Graph graph = Graph.random(2000, 8000, 7);

    private WorkerClient healthyClient() {
        WorkerClient client = mock(WorkerClient.class);
        when(client.degrees(any(), any())).thenAnswer(inv -> realWorker.computeDegrees(inv.getArgument(1, DegreeTask.class)));
        doAnswer(inv -> {
            realWorker.load(inv.getArgument(1, ReachLoad.class));
            return null;
        }).when(client).load(any(), any());
        when(client.expand(any(), any())).thenAnswer(inv -> realWorker.expand(inv.getArgument(1, ExpandRequest.class)));
        return client;
    }

    @Test
    @DisplayName("Degrés : résultat identique au calcul séquentiel, somme = 2 x nombre d'arêtes")
    void degreesAreCorrect() {
        GraphMaster master = new GraphMaster(healthyClient(), realWorker);

        DegreeReport report = master.degrees(graph, List.of("w1", "w2", "w3"), 2000);

        assertTrue(report.correct());
        assertEquals(2L * graph.edges(), report.degreeSum());
    }

    @Test
    @DisplayName("Degrés : un Worker en panne, sa tâche est relancée ailleurs")
    void failingWorkerIsReplaced() {
        WorkerClient client = healthyClient();
        doThrow(new RuntimeException("connexion refusée")).when(client).degrees(eq("w2"), any());
        GraphMaster master = new GraphMaster(client, realWorker);

        DegreeReport report = master.degrees(graph, List.of("w1", "w2", "w3"), 2000);

        assertTrue(report.correct());
        assertTrue(report.log().stream().anyMatch(l -> l.contains("relancée")), report.log().toString());
    }

    @Test
    @DisplayName("Degrés : un Worker trop lent, délai dépassé, résultat toujours correct")
    void slowWorkerTimesOut() {
        WorkerClient client = healthyClient();
        doAnswer(inv -> {
            Thread.sleep(3000);
            return realWorker.computeDegrees(inv.getArgument(1, DegreeTask.class));
        }).when(client).degrees(eq("lent"), any());
        GraphMaster master = new GraphMaster(client, realWorker);

        long start = System.currentTimeMillis();
        DegreeReport report = master.degrees(graph, List.of("w1", "lent"), 300);

        assertTrue(report.correct());
        assertTrue(System.currentTimeMillis() - start < 2500, "le master ne doit pas attendre le worker lent");
    }

    @Test
    @DisplayName("Degrés : tous les Workers en panne, le Master calcule seul")
    void allWorkersDown() {
        WorkerClient client = mock(WorkerClient.class);
        when(client.degrees(any(), any())).thenThrow(new RuntimeException("panne"));
        GraphMaster master = new GraphMaster(client, realWorker);

        assertTrue(master.degrees(graph, List.of("w1", "w2"), 500).correct());
    }

    @Test
    @DisplayName("Accessibilité : même réponse que le parcours séquentiel")
    void reachabilityIsCorrect() {
        GraphMaster master = new GraphMaster(healthyClient(), realWorker);

        for (int target : new int[]{1, 500, 1999}) {
            ReachReport report = master.reachability(graph, 0, target, List.of("w1", "w2", "w3"), 2000);
            assertTrue(report.correct(), "cible " + target);
        }
    }

    @Test
    @DisplayName("Accessibilité : cible inaccessible")
    void unreachableTarget() {
        // 0 -> 1 -> 2, et 3 isolé
        Graph small = new Graph(4, new int[]{0, 1}, new int[]{1, 2});
        GraphMaster master = new GraphMaster(healthyClient(), realWorker);

        ReachReport report = master.reachability(small, 0, 3, List.of("w1", "w2"), 2000);

        assertTrue(report.correct());
        assertEquals(false, report.reachable());
    }

    @Test
    @DisplayName("Accessibilité : un Worker tombe pendant le parcours, le Master reprend sa partition")
    void workerDiesDuringBfs() {
        WorkerClient client = healthyClient();
        doThrow(new RuntimeException("panne")).when(client).expand(eq("w2"), any());
        GraphMaster master = new GraphMaster(client, realWorker);

        ReachReport report = master.reachability(graph, 0, 1999, List.of("w1", "w2", "w3"), 2000);

        assertTrue(report.correct());
    }
}
