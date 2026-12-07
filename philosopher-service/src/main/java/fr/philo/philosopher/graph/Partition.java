package fr.philo.philosopher.graph;

/**
 * Stratégie de partitionnement : découpage des nœuds en intervalles contigus.
 * La partition p possède les nœuds [from, to). Chaque nœud a exactement un propriétaire.
 */
public record Partition(int index, int from, int to) {

    public boolean owns(int node) {
        return node >= from && node < to;
    }

    public static Partition[] split(int nodes, int parts) {
        Partition[] result = new Partition[parts];
        int size = (nodes + parts - 1) / parts; // arrondi au-dessus
        for (int p = 0; p < parts; p++) {
            int from = Math.min(nodes, p * size);
            int to = Math.min(nodes, from + size);
            result[p] = new Partition(p, from, to);
        }
        return result;
    }

    public static int ownerOf(int node, int nodes, int parts) {
        int size = (nodes + parts - 1) / parts;
        return node / size;
    }
}
