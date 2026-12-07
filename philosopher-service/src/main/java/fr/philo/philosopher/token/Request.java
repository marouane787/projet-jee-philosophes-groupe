package fr.philo.philosopher.token;

import java.util.List;

/**
 * Une demande de fourchettes, diffusée à tous les philosophes.
 *
 * L'ordre entre deux demandes : la plus petite horloge est prioritaire,
 * et à horloge égale le plus petit identifiant. Deux demandes différentes ne sont
 * donc jamais "à égalité" : c'est ce qui évite l'interblocage.
 */
public record Request(int from, long clock, List<Integer> forks) implements Comparable<Request> {

    @Override
    public int compareTo(Request other) {
        if (clock != other.clock) {
            return Long.compare(clock, other.clock);
        }
        return Integer.compare(from, other.from);
    }

    public boolean isOlderThan(Request other) {
        return compareTo(other) < 0;
    }
}
