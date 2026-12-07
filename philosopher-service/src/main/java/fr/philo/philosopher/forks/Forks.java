package fr.philo.philosopher.forks;

import java.util.List;

/**
 * Stratégie d'obtention des fourchettes. Il y a une implémentation par partie de l'énoncé :
 *  - NoForks        : partie 1 (philosophes gâtés) ;
 *  - SupervisedForks: partie 2 (une fourchette à la fois auprès du superviseur) ;
 *  - PairForks      : parties 3.1 / 3.2 (les deux d'un coup auprès du superviseur) ;
 *  - TokenForks     : partie 3.3 (protocole distribué par jetons) ;
 *  - ZooKeeperForks : partie 3.4 (verrous distribués ZooKeeper).
 */
public interface Forks {

    /** Bloque jusqu'à obtenir les fourchettes et renvoie leurs numéros. */
    List<Integer> acquire() throws InterruptedException;

    /** Rend les fourchettes obtenues par le dernier acquire(). */
    void release();

    /** Règle d'attribution : le philosophe i utilise les fourchettes i et (i+1) mod N. */
    static List<Integer> forksOf(int philosopher, int count) {
        if (count < 2) {
            throw new IllegalArgumentException("il faut au moins 2 philosophes");
        }
        int a = philosopher;
        int b = (philosopher + 1) % count;
        return List.of(Math.min(a, b), Math.max(a, b));
    }
}
