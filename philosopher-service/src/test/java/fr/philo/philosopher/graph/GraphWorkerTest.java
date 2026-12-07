package fr.philo.philosopher.graph;

import fr.philo.philosopher.graph.Messages.DegreeResult;
import fr.philo.philosopher.graph.Messages.DegreeTask;
import fr.philo.philosopher.graph.Messages.ExpandRequest;
import fr.philo.philosopher.graph.Messages.ReachLoad;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GraphWorkerTest {

    private final GraphWorker worker = new GraphWorker();

    @Test
    void countsOnlyNodesOfItsPartition() {
        // partition [0, 2) ; arêtes 0-1, 1-5 (5 est ailleurs), 0-0 (boucle)
        DegreeTask task = new DegreeTask("job", 0, 0, 2, new int[]{0, 1, 0}, new int[]{1, 5, 0});

        DegreeResult result = worker.computeDegrees(task);

        // nœud 0 : arête 0-1 (+1) et boucle 0-0 (+2) = 3 ; nœud 1 : 0-1 et 1-5 = 2
        assertArrayEquals(new int[]{3, 2}, result.degrees());
    }

    @Test
    void edgeBetweenTwoPartitionsIsNotCountedTwice() {
        Graph g = new Graph(4, new int[]{1}, new int[]{2}); // une seule arête entre P0=[0,2) et P1=[2,4)
        DegreeTask[] tasks = GraphMaster.buildDegreeTasks(g, Partition.split(4, 2), "job");

        int[] left = worker.computeDegrees(tasks[0]).degrees();
        int[] right = worker.computeDegrees(tasks[1]).degrees();

        assertArrayEquals(new int[]{0, 1}, left);
        assertArrayEquals(new int[]{1, 0}, right);
    }

    @Test
    void expandReturnsSuccessors() {
        worker.load(new ReachLoad("job", 0, 0, 3, new int[]{0, 0, 2}, new int[]{1, 5, 7}));

        int[] succ = worker.expand(new ExpandRequest("job", 0, new int[]{0, 1})).successors();

        assertArrayEquals(new int[]{1, 5}, succ);
    }

    @Test
    void expandOnUnknownJobFails() {
        assertThrows(IllegalStateException.class,
                () -> worker.expand(new ExpandRequest("inconnu", 0, new int[]{0})));
    }

    @Test
    void partitionsCoverAllNodes() {
        Partition[] parts = Partition.split(10, 3);
        assertArrayEquals(new int[]{0, 4, 8}, new int[]{parts[0].from(), parts[1].from(), parts[2].from()});
        assertArrayEquals(new int[]{4, 8, 10}, new int[]{parts[0].to(), parts[1].to(), parts[2].to()});
    }
}
