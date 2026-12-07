package fr.philo.philosopher;

/**
 * Horloge logique de Lamport.
 *  - tick()        : événement local ou envoi de message -> on incrémente ;
 *  - update(reçu)  : réception d'un message -> max(local, reçu) + 1.
 * Si un événement a "causé" un autre, son horloge est plus petite.
 */
public class LamportClock {

    private long value = 0;

    public synchronized long tick() {
        return ++value;
    }

    public synchronized long update(long received) {
        value = Math.max(value, received) + 1;
        return value;
    }

    public synchronized long get() {
        return value;
    }
}
