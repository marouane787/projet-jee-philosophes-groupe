package fr.philo.philosopher.graph;

import fr.philo.philosopher.graph.Messages.DegreeResult;
import fr.philo.philosopher.graph.Messages.DegreeTask;
import fr.philo.philosopher.graph.Messages.ExpandRequest;
import fr.philo.philosopher.graph.Messages.ExpandResult;
import fr.philo.philosopher.graph.Messages.ReachLoad;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Component
public class HttpWorkerClient implements WorkerClient {

    private final RestClient client;

    public HttpWorkerClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(1));
        factory.setReadTimeout(Duration.ofSeconds(30));
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public DegreeResult degrees(String workerUrl, DegreeTask task) {
        return client.post().uri(workerUrl + "/graph/worker/degrees").body(task).retrieve().body(DegreeResult.class);
    }

    @Override
    public void load(String workerUrl, ReachLoad load) {
        client.post().uri(workerUrl + "/graph/worker/reach/load").body(load).retrieve().toBodilessEntity();
    }

    @Override
    public ExpandResult expand(String workerUrl, ExpandRequest request) {
        return client.post().uri(workerUrl + "/graph/worker/reach/expand").body(request).retrieve().body(ExpandResult.class);
    }

    @Override
    public void forget(String workerUrl, String jobId) {
        client.delete().uri(workerUrl + "/graph/worker/reach/{job}", jobId).retrieve().toBodilessEntity();
    }
}
