package fr.philo.philosopher.graph;

import fr.philo.philosopher.graph.Messages.DegreeResult;
import fr.philo.philosopher.graph.Messages.DegreeTask;
import fr.philo.philosopher.graph.Messages.ExpandRequest;
import fr.philo.philosopher.graph.Messages.ExpandResult;
import fr.philo.philosopher.graph.Messages.ReachLoad;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Rôle Master (partie 5).
 *
 * Degrés :
 *  1. on découpe les nœuds en autant d'intervalles que de Workers ;
 *  2. chaque Worker reçoit son intervalle + les arêtes qui touchent ses nœuds ;
 *  3. chaque Worker renvoie le degré de SES nœuds ;
 *  4. le Master recopie les résultats : chaque nœud appartient à une seule partition,
 *     il n'y a donc ni double comptage ni oubli.
 *
 * Pannes : chaque appel a un délai maximum. Si un Worker ne répond pas à temps
 * (ou plante), la même tâche est relancée sur un autre Worker, puis en dernier
 * recours calculée par le Master lui-même. Le calcul d'une partition ne dépend que
 * de ses données : le refaire donne le même résultat. Une réponse tardive est
 * simplement ignorée (on ne remplit chaque partition qu'une seule fois).
 */
@Component
public class GraphMaster {

    private static final Logger log = LoggerFactory.getLogger(GraphMaster.class);

    private final WorkerClient client;
    private final GraphWorker localWorker;
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    public GraphMaster(WorkerClient client, GraphWorker localWorker) {
        this.client = client;
        this.localWorker = localWorker;
    }

    public record DegreeReport(int nodes, int edges, int workers, long distributedMs, long sequentialMs,
                               boolean correct, long degreeSum, int maxDegreeNode, int maxDegree,
                               List<String> log) { }

    public record ReachReport(int nodes, int edges, int workers, int source, int target, boolean reachable,
                              boolean correct, int levels, int visited, long distributedMs, long sequentialMs,
                              List<String> log) { }

    // =====================================================================
    //  Degrés
    // =====================================================================

    public DegreeReport degrees(Graph graph, List<String> workers, long timeoutMs) {
        List<String> journal = new ArrayList<>();
        long start = System.nanoTime();

        int parts = Math.max(1, workers.size());
        Partition[] partitions = Partition.split(graph.nodes(), parts);
        DegreeTask[] tasks = buildDegreeTasks(graph, partitions, UUID.randomUUID().toString());

        // envoi de toutes les tâches en parallèle
        List<CompletableFuture<DegreeResult>> futures = new ArrayList<>();
        for (int p = 0; p < parts; p++) {
            if (workers.isEmpty()) {
                futures.add(CompletableFuture.completedFuture(localWorker.computeDegrees(tasks[p])));
            } else {
                String url = workers.get(p);
                DegreeTask task = tasks[p];
                futures.add(async(() -> client.degrees(url, task), timeoutMs));
            }
        }

        // collecte
        int[] degree = new int[graph.nodes()];
        for (int p = 0; p < parts; p++) {
            DegreeResult result = await(futures.get(p));
            if (result != null) {
                journal.add("partition " + p + " calculée par " + (workers.isEmpty() ? "le master" : workers.get(p)));
            } else {
                result = retryDegrees(tasks[p], workers, p, timeoutMs, journal);
            }
            System.arraycopy(result.degrees(), 0, degree, result.from(), result.degrees().length);
        }
        long distributedMs = (System.nanoTime() - start) / 1_000_000;

        // vérification avec le calcul séquentiel
        long seqStart = System.nanoTime();
        int[] expected = graph.degreesSequential();
        long sequentialMs = (System.nanoTime() - seqStart) / 1_000_000;

        long sum = 0;
        int maxNode = 0;
        for (int i = 0; i < degree.length; i++) {
            sum += degree[i];
            if (degree[i] > degree[maxNode]) {
                maxNode = i;
            }
        }
        return new DegreeReport(graph.nodes(), graph.edges(), workers.size(), distributedMs, sequentialMs,
                Arrays.equals(degree, expected), sum, maxNode, degree.length == 0 ? 0 : degree[maxNode], journal);
    }

    /** Relance une tâche sur les autres Workers, puis localement. */
    private DegreeResult retryDegrees(DegreeTask task, List<String> workers, int failed, long timeoutMs,
                                      List<String> journal) {
        journal.add("partition " + task.partition() + " : " + workers.get(failed) + " n'a pas répondu à temps");
        for (int i = 1; i < workers.size(); i++) {
            String other = workers.get((failed + i) % workers.size());
            DegreeResult r = await(async(() -> client.degrees(other, task), timeoutMs));
            if (r != null) {
                journal.add("partition " + task.partition() + " relancée et calculée par " + other);
                return r;
            }
        }
        journal.add("partition " + task.partition() + " calculée par le master (aucun worker disponible)");
        return localWorker.computeDegrees(task);
    }

    /**
     * Pour chaque partition on garde les arêtes qui touchent au moins un de ses nœuds.
     * Une arête entre deux partitions est envoyée aux deux.
     */
    static DegreeTask[] buildDegreeTasks(Graph graph, Partition[] partitions, String jobId) {
        int parts = partitions.length;
        int[] count = new int[parts];
        for (int k = 0; k < graph.edges(); k++) {
            int pu = Partition.ownerOf(graph.src()[k], graph.nodes(), parts);
            int pv = Partition.ownerOf(graph.dst()[k], graph.nodes(), parts);
            count[pu]++;
            if (pv != pu) {
                count[pv]++;
            }
        }
        int[][] src = new int[parts][];
        int[][] dst = new int[parts][];
        for (int p = 0; p < parts; p++) {
            src[p] = new int[count[p]];
            dst[p] = new int[count[p]];
        }
        int[] fill = new int[parts];
        for (int k = 0; k < graph.edges(); k++) {
            int u = graph.src()[k];
            int v = graph.dst()[k];
            int pu = Partition.ownerOf(u, graph.nodes(), parts);
            int pv = Partition.ownerOf(v, graph.nodes(), parts);
            src[pu][fill[pu]] = u;
            dst[pu][fill[pu]++] = v;
            if (pv != pu) {
                src[pv][fill[pv]] = u;
                dst[pv][fill[pv]++] = v;
            }
        }
        DegreeTask[] tasks = new DegreeTask[parts];
        for (int p = 0; p < parts; p++) {
            tasks[p] = new DegreeTask(jobId, p, partitions[p].from(), partitions[p].to(), src[p], dst[p]);
        }
        return tasks;
    }

    // =====================================================================
    //  Accessibilité : parcours en largeur parallèle, niveau par niveau
    // =====================================================================

    /**
     * Chaque Worker garde les arcs qui partent de ses nœuds. À chaque niveau, le Master
     * envoie à chaque Worker les nœuds de la frontière qui lui appartiennent, le Worker
     * renvoie leurs successeurs, et le Master construit la frontière suivante en
     * ignorant les nœuds déjà visités. On s'arrête dès que la cible est atteinte ou
     * que la frontière est vide (cible inaccessible).
     */
    public ReachReport reachability(Graph graph, int source, int target, List<String> workers, long timeoutMs) {
        List<String> journal = new ArrayList<>();
        long start = System.nanoTime();
        String jobId = UUID.randomUUID().toString();
        int parts = Math.max(1, workers.size());
        Partition[] partitions = Partition.split(graph.nodes(), parts);

        // le Master garde le graphe complet pour pouvoir remplacer un Worker en panne
        List<List<Integer>> localSuccessors = graph.successors();

        // 1. chargement des morceaux de graphe sur les Workers
        String[] assigned = new String[parts]; // null = calcul local
        List<CompletableFuture<Void>> loads = new ArrayList<>();
        for (int p = 0; p < parts; p++) {
            if (workers.isEmpty()) {
                loads.add(null);
                continue;
            }
            ReachLoad load = buildReachLoad(graph, partitions[p], jobId);
            String url = workers.get(p);
            loads.add(async(() -> {
                client.load(url, load);
                return null;
            }, timeoutMs));
        }
        for (int p = 0; p < parts; p++) {
            if (loads.get(p) == null) {
                continue;
            }
            if (succeeded(loads.get(p))) {
                assigned[p] = workers.get(p);
            } else {
                journal.add("partition " + p + " : chargement impossible sur " + workers.get(p) + ", calcul par le master");
            }
        }

        // 2. parcours niveau par niveau
        boolean[] visited = new boolean[graph.nodes()];
        visited[source] = true;
        int visitedCount = 1;
        List<Integer> frontier = new ArrayList<>(List.of(source));
        int levels = 0;
        while (!frontier.isEmpty() && !visited[target]) {
            // frontière découpée par propriétaire
            List<List<Integer>> byPartition = new ArrayList<>();
            for (int p = 0; p < parts; p++) {
                byPartition.add(new ArrayList<>());
            }
            for (int u : frontier) {
                byPartition.get(Partition.ownerOf(u, graph.nodes(), parts)).add(u);
            }

            List<CompletableFuture<ExpandResult>> futures = new ArrayList<>();
            for (int p = 0; p < parts; p++) {
                int[] nodes = byPartition.get(p).stream().mapToInt(Integer::intValue).toArray();
                ExpandRequest request = new ExpandRequest(jobId, p, nodes);
                if (nodes.length == 0) {
                    futures.add(CompletableFuture.completedFuture(new ExpandResult(p, new int[0])));
                } else if (assigned[p] == null) {
                    futures.add(CompletableFuture.completedFuture(expandLocally(localSuccessors, request)));
                } else {
                    String url = assigned[p];
                    futures.add(async(() -> client.expand(url, request), timeoutMs));
                }
            }

            List<Integer> next = new ArrayList<>();
            for (int p = 0; p < parts; p++) {
                ExpandResult result = await(futures.get(p));
                if (result == null) {
                    // le Worker est tombé : le Master reprend sa partition jusqu'à la fin
                    journal.add("niveau " + levels + " : " + assigned[p] + " en panne, partition " + p + " reprise par le master");
                    assigned[p] = null;
                    int[] nodes = byPartition.get(p).stream().mapToInt(Integer::intValue).toArray();
                    result = expandLocally(localSuccessors, new ExpandRequest(jobId, p, nodes));
                }
                for (int v : result.successors()) {
                    if (!visited[v]) {
                        visited[v] = true;
                        visitedCount++;
                        next.add(v);
                    }
                }
            }
            frontier = next;
            levels++;
        }
        long distributedMs = (System.nanoTime() - start) / 1_000_000;

        for (String url : assigned) {
            if (url != null) {
                pool.submit(() -> {
                    try {
                        client.forget(url, jobId);
                    } catch (Exception ignored) {
                        // pas grave : le worker gardera juste un peu de mémoire
                    }
                });
            }
        }

        long seqStart = System.nanoTime();
        boolean expected = graph.reachableSequential(source, target);
        long sequentialMs = (System.nanoTime() - seqStart) / 1_000_000;

        return new ReachReport(graph.nodes(), graph.edges(), workers.size(), source, target, visited[target],
                visited[target] == expected, levels, visitedCount, distributedMs, sequentialMs, journal);
    }

    static ReachLoad buildReachLoad(Graph graph, Partition partition, String jobId) {
        int count = 0;
        for (int k = 0; k < graph.edges(); k++) {
            if (partition.owns(graph.src()[k])) {
                count++;
            }
        }
        int[] src = new int[count];
        int[] dst = new int[count];
        int i = 0;
        for (int k = 0; k < graph.edges(); k++) {
            if (partition.owns(graph.src()[k])) {
                src[i] = graph.src()[k];
                dst[i++] = graph.dst()[k];
            }
        }
        return new ReachLoad(jobId, partition.index(), partition.from(), partition.to(), src, dst);
    }

    private static ExpandResult expandLocally(List<List<Integer>> successors, ExpandRequest request) {
        List<Integer> out = new ArrayList<>();
        for (int u : request.frontier()) {
            out.addAll(successors.get(u));
        }
        return new ExpandResult(request.partition(), out.stream().mapToInt(Integer::intValue).toArray());
    }

    // =====================================================================
    //  Outils
    // =====================================================================

    private <T> CompletableFuture<T> async(Supplier<T> call, long timeoutMs) {
        return CompletableFuture.supplyAsync(call, pool).orTimeout(timeoutMs, TimeUnit.MILLISECONDS);
    }

    private static boolean succeeded(CompletableFuture<?> future) {
        try {
            future.join();
            return true;
        } catch (Exception e) {
            log.warn("Appel worker en échec : {}", e.getMessage());
            return false;
        }
    }

    /** Attend le résultat ; renvoie null si erreur ou délai dépassé. */
    private static <T> T await(CompletableFuture<T> future) {
        try {
            return future.join();
        } catch (Exception e) {
            log.warn("Appel worker en échec : {}", e.getMessage());
            return null;
        }
    }
}
