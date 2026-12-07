package fr.philo.philosopher.graph;

import fr.philo.philosopher.graph.Messages.DegreeResult;
import fr.philo.philosopher.graph.Messages.DegreeTask;
import fr.philo.philosopher.graph.Messages.ExpandRequest;
import fr.philo.philosopher.graph.Messages.ExpandResult;
import fr.philo.philosopher.graph.Messages.ReachLoad;

/** Appel d'un Worker distant. Interface pour pouvoir la remplacer par un mock dans les tests. */
public interface WorkerClient {

    DegreeResult degrees(String workerUrl, DegreeTask task);

    void load(String workerUrl, ReachLoad load);

    ExpandResult expand(String workerUrl, ExpandRequest request);

    void forget(String workerUrl, String jobId);
}
