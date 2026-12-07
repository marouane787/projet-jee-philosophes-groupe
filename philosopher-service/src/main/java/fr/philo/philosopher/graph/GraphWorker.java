package fr.philo.philosopher.graph;

import fr.philo.philosopher.graph.Messages.DegreeResult;
import fr.philo.philosopher.graph.Messages.DegreeTask;
import fr.philo.philosopher.graph.Messages.ExpandRequest;
import fr.philo.philosopher.graph.Messages.ExpandResult;
import fr.philo.philosopher.graph.Messages.ReachLoad;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Rôle Worker : calcul sur la partie du graphe reçue du Master. */
@Component
public class GraphWorker {

    /** jobId + partition -> successeurs des nœuds de la partition */
    private final Map<String, Map<Integer, List<Integer>>> loaded = new ConcurrentHashMap<>();

    /**
     * Degré des nœuds de la partition. Une arête (u, v) compte +1 pour u et +1 pour v,
     * MAIS seulement pour les extrémités qui appartiennent à cette partition.
     * Une arête entre deux partitions est envoyée aux deux Workers, chacun compte
     * uniquement son extrémité : pas de double comptage.
     */
    public DegreeResult computeDegrees(DegreeTask task) {
        int[] degrees = new int[task.to() - task.from()];
        for (int k = 0; k < task.src().length; k++) {
            int u = task.src()[k];
            int v = task.dst()[k];
            if (u >= task.from() && u < task.to()) {
                degrees[u - task.from()]++;
            }
            if (v >= task.from() && v < task.to()) {
                degrees[v - task.from()]++;
            }
        }
        return new DegreeResult(task.partition(), task.from(), degrees);
    }

    public void load(ReachLoad load) {
        Map<Integer, List<Integer>> adj = new HashMap<>();
        for (int k = 0; k < load.src().length; k++) {
            adj.computeIfAbsent(load.src()[k], x -> new ArrayList<>()).add(load.dst()[k]);
        }
        loaded.put(key(load.jobId(), load.partition()), adj);
    }

    public ExpandResult expand(ExpandRequest request) {
        Map<Integer, List<Integer>> adj = loaded.get(key(request.jobId(), request.partition()));
        if (adj == null) {
            throw new IllegalStateException("partition non chargée : " + request.jobId() + "/" + request.partition());
        }
        List<Integer> out = new ArrayList<>();
        for (int u : request.frontier()) {
            out.addAll(adj.getOrDefault(u, List.of()));
        }
        return new ExpandResult(request.partition(), out.stream().mapToInt(Integer::intValue).toArray());
    }

    public void forget(String jobId) {
        loaded.keySet().removeIf(k -> k.startsWith(jobId + "/"));
    }

    private static String key(String jobId, int partition) {
        return jobId + "/" + partition;
    }
}
