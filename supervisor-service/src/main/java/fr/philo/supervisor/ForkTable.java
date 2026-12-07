package fr.philo.supervisor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * État des fourchettes géré par le superviseur (parties 2, 3.1 et 3.2).
 *
 * owners[f] = identifiant du philosophe qui tient la fourchette f, ou -1 si elle est libre.
 *
 * Le même code sert pour la version naïve et pour la version avec verrou :
 *  - locked = false : aucune protection. Plusieurs threads HTTP peuvent exécuter
 *    "vérifier puis prendre" en même temps (parties 2 et 3.1) ;
 *  - locked = true  : chaque opération est une section critique protégée par
 *    un ReentrantLock (partie 3.2).
 *
 * simulatedWorkMs ajoute une petite pause entre la vérification et la prise.
 * Elle ne sert qu'à rendre les courses (race conditions) visibles dans les tests :
 * sans elle, la fenêtre est si petite que le bug n'apparaît que rarement.
 */
public class ForkTable {

    public static final int FREE = -1;

    private final int[] owners;
    private final boolean locked;
    private final long simulatedWorkMs;
    private final ReentrantLock lock = new ReentrantLock(true); // verrou équitable (FIFO)

    public ForkTable(int forks, boolean locked, long simulatedWorkMs) {
        this.owners = new int[forks];
        this.locked = locked;
        this.simulatedWorkMs = simulatedWorkMs;
        for (int i = 0; i < forks; i++) {
            owners[i] = FREE;
        }
    }

    public int size() {
        return owners.length;
    }

    public boolean isLocked() {
        return locked;
    }

    // ------------------------------------------------------------------ partie 2

    /** "Est-ce que la fourchette f est disponible ?" */
    public boolean isFree(int fork) {
        check(fork);
        return owners[fork] == FREE;
    }

    /**
     * Le philosophe demande UNE fourchette. Version naïve : on vérifie puis on prend.
     * Le superviseur ne regarde pas si le philosophe a déjà l'autre fourchette.
     */
    public boolean take(int fork, int philosopher) {
        check(fork);
        lockIfNeeded();
        try {
            if (owners[fork] != FREE) {
                return false;
            }
            pause();
            owners[fork] = philosopher;
            return true;
        } finally {
            unlockIfNeeded();
        }
    }

    /**
     * Libération d'une fourchette. Dans la version naïve on ne vérifie pas
     * que c'est bien le propriétaire qui la rend (c'est une des failles).
     */
    public boolean release(int fork, int philosopher) {
        check(fork);
        lockIfNeeded();
        try {
            if (locked && owners[fork] != philosopher) {
                return false; // version corrigée : seul le propriétaire peut rendre
            }
            owners[fork] = FREE;
            return true;
        } finally {
            unlockIfNeeded();
        }
    }

    // ------------------------------------------------------------ parties 3.1 / 3.2

    /**
     * Le philosophe demande ses deux fourchettes d'un coup.
     * vérifier F_i et F_j -> les deux libres ? -> oui : réserver les deux / non : refuser.
     */
    public boolean takePair(int philosopher, int left, int right) {
        check(left);
        check(right);
        lockIfNeeded();
        try {
            if (owners[left] != FREE || owners[right] != FREE) {
                return false;
            }
            pause();
            owners[left] = philosopher;
            owners[right] = philosopher;
            return true;
        } finally {
            unlockIfNeeded();
        }
    }

    public boolean releasePair(int philosopher, int left, int right) {
        lockIfNeeded();
        try {
            boolean ok = true;
            for (int fork : new int[]{left, right}) {
                check(fork);
                if (owners[fork] == philosopher || !locked) {
                    owners[fork] = FREE;
                } else {
                    ok = false;
                }
            }
            return ok;
        } finally {
            unlockIfNeeded();
        }
    }

    public int owner(int fork) {
        check(fork);
        return owners[fork];
    }

    public List<Integer> snapshot() {
        lockIfNeeded();
        try {
            List<Integer> list = new ArrayList<>();
            for (int o : owners) {
                list.add(o);
            }
            return list;
        } finally {
            unlockIfNeeded();
        }
    }

    public void reset() {
        lockIfNeeded();
        try {
            for (int i = 0; i < owners.length; i++) {
                owners[i] = FREE;
            }
        } finally {
            unlockIfNeeded();
        }
    }

    // ------------------------------------------------------------------ outils

    private void lockIfNeeded() {
        if (locked) {
            lock.lock();
        }
    }

    private void unlockIfNeeded() {
        if (locked) {
            lock.unlock();
        }
    }

    private void pause() {
        if (simulatedWorkMs <= 0) {
            return;
        }
        try {
            Thread.sleep(simulatedWorkMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void check(int fork) {
        if (fork < 0 || fork >= owners.length) {
            throw new UnknownForkException(fork);
        }
    }
}
