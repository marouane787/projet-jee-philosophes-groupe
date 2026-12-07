package fr.philo.philosopher.graph;

import fr.philo.philosopher.PhilosopherProperties;
import fr.philo.philosopher.graph.GraphMaster.DegreeReport;
import fr.philo.philosopher.graph.GraphMaster.ReachReport;
import fr.philo.philosopher.graph.Messages.DegreeResult;
import fr.philo.philosopher.graph.Messages.DegreeTask;
import fr.philo.philosopher.graph.Messages.ExpandRequest;
import fr.philo.philosopher.graph.Messages.ExpandResult;
import fr.philo.philosopher.graph.Messages.ReachLoad;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Partie 5. N'importe quel philosophe peut être Master : il suffit d'appeler
 * /graph/master/... sur lui. Les autres philosophes servent de Workers.
 */
@RestController
@RequestMapping("/graph")
public class GraphController {

    private final GraphMaster master;
    private final GraphWorker worker;
    private final PhilosopherProperties props;

    public GraphController(GraphMaster master, GraphWorker worker, PhilosopherProperties props) {
        this.master = master;
        this.worker = worker;
        this.props = props;
    }

    // ------------------------------------------------------------- Master

    /**
     * Exemple : POST /graph/master/degrees?nodes=20000&edges=100000&workers=4
     * workers = nombre de Workers à utiliser (0 = calcul local par le Master).
     * workerUrls (optionnel) = liste d'adresses à utiliser à la place des autres philosophes.
     */
    @PostMapping("/master/degrees")
    public DegreeReport degrees(@RequestParam int nodes, @RequestParam int edges,
                                @RequestParam(defaultValue = "42") long seed,
                                @RequestParam(defaultValue = "-1") int workers,
                                @RequestParam(required = false) String workerUrls,
                                @RequestParam(defaultValue = "5000") long timeoutMs) {
        Graph graph = Graph.random(nodes, edges, seed);
        return master.degrees(graph, chooseWorkers(workers, workerUrls), timeoutMs);
    }

    @PostMapping("/master/reachability")
    public ReachReport reachability(@RequestParam int nodes, @RequestParam int edges,
                                    @RequestParam int source, @RequestParam int target,
                                    @RequestParam(defaultValue = "42") long seed,
                                    @RequestParam(defaultValue = "-1") int workers,
                                    @RequestParam(required = false) String workerUrls,
                                    @RequestParam(defaultValue = "5000") long timeoutMs) {
        Graph graph = Graph.random(nodes, edges, seed);
        return master.reachability(graph, source, target, chooseWorkers(workers, workerUrls), timeoutMs);
    }

    private List<String> chooseWorkers(int count, String workerUrls) {
        List<String> all;
        if (workerUrls != null && !workerUrls.isBlank()) {
            all = Arrays.asList(workerUrls.split(","));
        } else {
            // tous les autres philosophes
            all = new ArrayList<>(props.getPeers());
            int me = props.resolveId();
            if (me < all.size()) {
                all.remove(me);
            }
        }
        if (count < 0 || count > all.size()) {
            return all;
        }
        return all.subList(0, count);
    }

    // ------------------------------------------------------------- Worker

    @PostMapping("/worker/degrees")
    public DegreeResult workerDegrees(@RequestBody DegreeTask task) throws InterruptedException {
        simulateSlowWorker();
        return worker.computeDegrees(task);
    }

    @PostMapping("/worker/reach/load")
    public void workerLoad(@RequestBody ReachLoad load) throws InterruptedException {
        simulateSlowWorker();
        worker.load(load);
    }

    @PostMapping("/worker/reach/expand")
    public ExpandResult workerExpand(@RequestBody ExpandRequest request) throws InterruptedException {
        simulateSlowWorker();
        return worker.expand(request);
    }

    @DeleteMapping("/worker/reach/{jobId}")
    public void workerForget(@PathVariable String jobId) {
        worker.forget(jobId);
    }

    private void simulateSlowWorker() throws InterruptedException {
        if (props.getFaultDelayMs() > 0) {
            Thread.sleep(props.getFaultDelayMs());
        }
    }
}
