package fr.philo.common;

import java.util.List;

/**
 * Un événement envoyé par un philosophe au moniteur.
 *
 * @param philosopherId identifiant du philosophe (0 .. N-1)
 * @param type          HUNGRY, EATING ou DONE
 * @param clock         horloge logique locale du philosophe (compteur de Lamport)
 * @param time          heure réelle en millisecondes (sert seulement à l'affichage
 *                      et à la détection de conflits sur une même machine)
 * @param forks         fourchettes utilisées (vide si le mode n'utilise pas de fourchettes)
 * @param mode          mode de fonctionnement du philosophe (free, token, ...)
 */
public record Event(int philosopherId, EventType type, long clock, long time, List<Integer> forks, String mode) {

    public Event {
        forks = forks == null ? List.of() : List.copyOf(forks);
    }
}
