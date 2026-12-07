package fr.philo.philosopher.cluster;

import org.apache.curator.test.TestingServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Partie 3.4 : 5 philosophes coordonnés par un vrai serveur ZooKeeper (embarqué pour le test). */
class ZooKeeperClusterTest {

    @Test
    @DisplayName("ZooKeeper : exclusion mutuelle et tout le monde mange")
    void philosophersWithZooKeeper() throws Exception {
        try (TestingServer zk = new TestingServer(true);
             Cluster cluster = Cluster.start(5, "zookeeper",
                     i -> Map.of("philosopher.zookeeper", zk.getConnectString()))) {
            cluster.startAll();
            Thread.sleep(5000);
            cluster.stopAll();

            assertTrue(Cluster.violations(cluster.allMeals()).isEmpty());
            long[] meals = new long[5];
            for (int i = 0; i < 5; i++) {
                meals[i] = cluster.philosopher(i).getMealCount();
                assertTrue(meals[i] > 5, "P" + i + " n'a mangé que " + meals[i] + " fois");
            }
            System.out.println("Repas par philosophe (ZooKeeper, 5 s) : " + java.util.Arrays.toString(meals));
        }
    }

    @Test
    @DisplayName("ZooKeeper : si un philosophe meurt, ses verrous sont libérés et les autres continuent")
    void crashReleasesLocks() throws Exception {
        try (TestingServer zk = new TestingServer(true);
             Cluster cluster = Cluster.start(5, "zookeeper",
                     i -> Map.of("philosopher.zookeeper", zk.getConnectString()))) {
            cluster.startAll();
            Thread.sleep(2000);
            cluster.kill(2); // fermeture de la session ZooKeeper : nœuds éphémères supprimés

            long[] before = new long[5];
            for (int i = 0; i < 5; i++) {
                before[i] = i == 2 ? 0 : cluster.philosopher(i).getMealCount();
            }
            Thread.sleep(3000);

            assertTrue(Cluster.violations(cluster.allMeals()).isEmpty());
            for (int i = 0; i < 5; i++) {
                if (i != 2) {
                    long after = cluster.philosopher(i).getMealCount();
                    assertTrue(after > before[i], "P" + i + " ne mange plus après la panne de P2");
                }
            }
        }
    }
}
