package fr.philo.philosopher.forks;

import java.util.List;

/** Partie 1 : aucune ressource partagée, tout le monde peut manger en même temps. */
public class NoForks implements Forks {

    @Override
    public List<Integer> acquire() {
        return List.of();
    }

    @Override
    public void release() {
        // rien à rendre
    }
}
