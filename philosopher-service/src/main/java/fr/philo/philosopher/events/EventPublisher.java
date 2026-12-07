package fr.philo.philosopher.events;

import fr.philo.common.Event;

/** Envoi des événements HUNGRY / EATING / DONE au moniteur. */
public interface EventPublisher {

    void publish(Event event);
}
