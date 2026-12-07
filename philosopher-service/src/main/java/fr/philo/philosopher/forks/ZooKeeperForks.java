package fr.philo.philosopher.forks;

import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.recipes.locks.InterProcessMutex;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Partie 3.4 : un verrou ZooKeeper (recette "lock" d'Apache Curator) par fourchette.
 *
 * - Exclusion mutuelle : garantie par ZooKeeper (un seul détenteur du verrou /forks/f).
 * - Pas d'interblocage : on prend TOUJOURS la fourchette de plus petit numéro en premier
 *   (ordre global sur les ressources : l'attente circulaire est impossible).
 * - Équité : la recette Curator crée des nœuds séquentiels, les attentes sont servies
 *   dans l'ordre d'arrivée (FIFO).
 * - Panne : les nœuds de verrou sont éphémères. Si un philosophe meurt, sa session
 *   expire et ses verrous sont libérés automatiquement.
 */
public class ZooKeeperForks implements Forks {

    private final List<Integer> forks;        // triées par ordre croissant
    private final InterProcessMutex first;
    private final InterProcessMutex second;

    public ZooKeeperForks(CuratorFramework client, int me, int count) {
        this.forks = Forks.forksOf(me, count);
        this.first = new InterProcessMutex(client, "/philosophers/forks/" + forks.get(0));
        this.second = new InterProcessMutex(client, "/philosophers/forks/" + forks.get(1));
    }

    @Override
    public List<Integer> acquire() throws InterruptedException {
        try {
            while (!first.acquire(5, TimeUnit.SECONDS)) {
                // on attend encore : ZooKeeper nous servira dans l'ordre d'arrivée
            }
            try {
                while (!second.acquire(5, TimeUnit.SECONDS)) {
                    // idem
                }
            } catch (Exception e) {
                first.release(); // on ne garde pas la première si on abandonne
                throw e;
            }
            return forks;
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Erreur ZooKeeper", e);
        }
    }

    @Override
    public void release() {
        try {
            second.release();
            first.release();
        } catch (Exception e) {
            throw new IllegalStateException("Erreur ZooKeeper", e);
        }
    }
}
