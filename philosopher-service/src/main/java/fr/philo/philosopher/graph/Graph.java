package fr.philo.philosopher.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Un graphe stocké comme une liste d'arêtes : l'arête k va de src[k] à dst[k].
 * Pour les degrés on le considère non orienté, pour l'accessibilité orienté.
 */
public record Graph(int nodes, int[] src, int[] dst) {

    public int edges() {
        return src.length;
    }

    /** Graphe aléatoire reproductible (même graine = même graphe sur toutes les machines). */
    public static Graph random(int nodes, int edges, long seed) {
        Random random = new Random(seed);
        int[] src = new int[edges];
        int[] dst = new int[edges];
        for (int k = 0; k < edges; k++) {
            src[k] = random.nextInt(nodes);
            dst[k] = random.nextInt(nodes);
        }
        return new Graph(nodes, src, dst);
    }

    /** Listes de successeurs (graphe orienté). */
    public List<List<Integer>> successors() {
        List<List<Integer>> adj = new ArrayList<>(nodes);
        for (int i = 0; i < nodes; i++) {
            adj.add(new ArrayList<>());
        }
        for (int k = 0; k < src.length; k++) {
            adj.get(src[k]).add(dst[k]);
        }
        return adj;
    }

    /** Calcul séquentiel des degrés, sert de référence. */
    public int[] degreesSequential() {
        int[] degree = new int[nodes];
        for (int k = 0; k < src.length; k++) {
            degree[src[k]]++;
            degree[dst[k]]++;
        }
        return degree;
    }

    /** Parcours en largeur séquentiel, sert de référence. */
    public boolean reachableSequential(int source, int target) {
        List<List<Integer>> adj = successors();
        boolean[] visited = new boolean[nodes];
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        visited[source] = true;
        queue.add(source);
        while (!queue.isEmpty()) {
            int u = queue.poll();
            if (u == target) {
                return true;
            }
            for (int v : adj.get(u)) {
                if (!visited[v]) {
                    visited[v] = true;
                    queue.add(v);
                }
            }
        }
        return false;
    }
}
