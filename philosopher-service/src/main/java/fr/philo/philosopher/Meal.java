package fr.philo.philosopher;

import java.util.List;

/** Un repas : début et fin en System.nanoTime(), et les fourchettes utilisées. Sert aux tests. */
public record Meal(int philosopher, long startNanos, long endNanos, List<Integer> forks) {

    public boolean overlaps(Meal other) {
        return startNanos < other.endNanos && other.startNanos < endNanos;
    }

    public boolean sharesForkWith(Meal other) {
        return forks.stream().anyMatch(other.forks::contains);
    }
}
