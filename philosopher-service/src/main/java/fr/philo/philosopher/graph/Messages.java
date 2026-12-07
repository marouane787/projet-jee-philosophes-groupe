package fr.philo.philosopher.graph;

/** Les messages échangés entre le Master et les Workers (convertis en JSON). */
public final class Messages {

    private Messages() {
    }

    /**
     * Tâche "degrés" : la partition [from, to) et les arêtes qui touchent au moins
     * un nœud de la partition.
     */
    public record DegreeTask(String jobId, int partition, int from, int to, int[] src, int[] dst) { }

    /** Résultat : degrees[j] est le degré du nœud from + j. */
    public record DegreeResult(int partition, int from, int[] degrees) { }

    /** Chargement d'un morceau de graphe pour l'accessibilité : les arcs qui PARTENT de [from, to). */
    public record ReachLoad(String jobId, int partition, int from, int to, int[] src, int[] dst) { }

    /** "Voici les nœuds de ta partition atteints à ce niveau, donne-moi leurs successeurs." */
    public record ExpandRequest(String jobId, int partition, int[] frontier) { }

    public record ExpandResult(int partition, int[] successors) { }
}
