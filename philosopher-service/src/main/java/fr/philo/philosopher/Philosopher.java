package fr.philo.philosopher;

import fr.philo.common.Event;
import fr.philo.common.EventType;
import fr.philo.philosopher.events.EventPublisher;
import fr.philo.philosopher.forks.Forks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * La boucle infinie du philosophe : penser -> avoir faim -> manger -> penser ...
 * Elle tourne dans son propre thread (start / stop).
 */
public class Philosopher implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(Philosopher.class);
    private static final int MEALS_KEPT = 1000;

    public enum State { THINKING, HUNGRY, EATING }

    private final int id;
    private final String mode;
    private final Forks forks;
    private final EventPublisher events;
    private final LamportClock clock;
    private final PhilosopherProperties props;

    private volatile State state = State.THINKING;
    private volatile boolean running;
    private Thread thread;
    private long mealCount;
    private final LinkedList<Meal> meals = new LinkedList<>();

    public Philosopher(int id, String mode, Forks forks, EventPublisher events, LamportClock clock,
                       PhilosopherProperties props) {
        this.id = id;
        this.mode = mode;
        this.forks = forks;
        this.events = events;
        this.clock = clock;
        this.props = props;
    }

    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        thread = new Thread(this, "philosopher-" + id);
        thread.start();
    }

    public void stop() {
        Thread t;
        synchronized (this) {
            running = false;
            t = thread;
        }
        if (t != null) {
            t.interrupt();
            try {
                t.join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public void run() {
        log.info("P{} démarre en mode {}", id, mode);
        boolean holdingForks = false;
        try {
            while (running) {
                // 1. penser
                state = State.THINKING;
                sleepBetween(props.getThinkMinMs(), props.getThinkMaxMs());

                // 2. avoir faim
                state = State.HUNGRY;
                publish(EventType.HUNGRY, List.of());
                List<Integer> myForks = forks.acquire();
                holdingForks = true;

                // 3. manger
                state = State.EATING;
                long start = System.nanoTime();
                publish(EventType.EATING, myForks);
                sleepBetween(props.getEatMinMs(), props.getEatMaxMs());
                long end = System.nanoTime();

                // 4. fin du repas : on prévient AVANT de rendre les fourchettes
                publish(EventType.DONE, myForks);
                recordMeal(new Meal(id, start, end, myForks));
                holdingForks = false;
                forks.release();
            }
        } catch (InterruptedException e) {
            log.info("P{} arrêté", id);
        } catch (Exception e) {
            log.error("P{} s'arrête sur une erreur", id, e);
        } finally {
            // arrêt pendant le repas : on rend quand même les fourchettes
            if (holdingForks) {
                try {
                    forks.release();
                } catch (Exception e) {
                    log.warn("P{} n'a pas pu rendre ses fourchettes : {}", id, e.getMessage());
                }
            }
            state = State.THINKING;
        }
    }

    private void publish(EventType type, List<Integer> usedForks) {
        events.publish(new Event(id, type, clock.tick(), System.currentTimeMillis(), usedForks, mode));
    }

    private void sleepBetween(long min, long max) throws InterruptedException {
        long duration = max > min ? ThreadLocalRandom.current().nextLong(min, max + 1) : min;
        Thread.sleep(duration);
    }

    private synchronized void recordMeal(Meal meal) {
        mealCount++;
        meals.add(meal);
        if (meals.size() > MEALS_KEPT) {
            meals.removeFirst();
        }
    }

    public int getId() {
        return id;
    }

    public State getState() {
        return state;
    }

    public synchronized long getMealCount() {
        return mealCount;
    }

    public synchronized List<Meal> getMeals() {
        return new ArrayList<>(meals);
    }

    public boolean isRunning() {
        return running;
    }

    public String getMode() {
        return mode;
    }
}
