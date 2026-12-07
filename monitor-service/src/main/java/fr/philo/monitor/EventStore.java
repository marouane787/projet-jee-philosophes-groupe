package fr.philo.monitor;

import fr.philo.common.Event;
import fr.philo.common.EventType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Mémorise les événements reçus des philosophes.
 *
 * Les événements arrivent dans le désordre (réseau, threads...). Pour reconstruire
 * l'historique on les trie par (horloge logique, identifiant du philosophe) :
 * c'est l'ordre total classique de Lamport.
 *
 * Toutes les méthodes sont synchronized car plusieurs requêtes HTTP (ou le
 * consommateur Kafka) peuvent appeler le store en même temps.
 */
@Component
public class EventStore {

    /** On garde un nombre limité d'événements pour ne pas saturer la mémoire. */
    static final int MAX_EVENTS = 5000;

    static final Comparator<Event> LAMPORT_ORDER =
            Comparator.comparingLong(Event::clock).thenComparingInt(Event::philosopherId);

    private final List<Event> events = new ArrayList<>();
    private final Map<Integer, PhilosopherView> philosophers = new TreeMap<>();
    private long totalReceived = 0;

    public synchronized void add(Event e) {
        events.add(e);
        totalReceived++;
        if (events.size() > MAX_EVENTS) {
            events.remove(0);
        }
        PhilosopherView view = philosophers.computeIfAbsent(e.philosopherId(), PhilosopherView::new);
        view.apply(e);
    }

    /** Les derniers événements, triés dans l'ordre de Lamport. */
    public synchronized List<Event> history(int limit) {
        List<Event> sorted = new ArrayList<>(events);
        sorted.sort(LAMPORT_ORDER);
        int from = Math.max(0, sorted.size() - limit);
        return sorted.subList(from, sorted.size());
    }

    public synchronized List<PhilosopherView> philosophers() {
        List<PhilosopherView> copy = new ArrayList<>();
        for (PhilosopherView v : philosophers.values()) {
            copy.add(v.copy());
        }
        return copy;
    }

    public synchronized long totalReceived() {
        return totalReceived;
    }

    public synchronized void clear() {
        events.clear();
        philosophers.clear();
        totalReceived = 0;
    }

    /**
     * Cherche les conflits : deux philosophes qui mangent en même temps avec
     * une même fourchette. On reconstruit pour chaque philosophe ses repas
     * (EATING suivi de DONE) et on regarde si deux repas qui partagent une
     * fourchette se chevauchent dans le temps.
     *
     * On utilise l'heure réelle des événements : c'est valable parce que tous
     * nos services tournent sur la même machine (ou le même cluster avec des
     * horloges synchronisées). C'est un outil d'observation, pas une preuve.
     */
    public synchronized List<String> conflicts() {
        record Meal(int philosopher, long start, long end, List<Integer> forks) { }

        List<Meal> meals = new ArrayList<>();
        Map<Integer, Event> openMeal = new HashMap<>();
        List<Event> byPhilosopherClock = new ArrayList<>(events);
        byPhilosopherClock.sort(LAMPORT_ORDER);
        for (Event e : byPhilosopherClock) {
            if (e.type() == EventType.EATING) {
                openMeal.put(e.philosopherId(), e);
            } else if (e.type() == EventType.DONE) {
                Event start = openMeal.remove(e.philosopherId());
                if (start != null && !start.forks().isEmpty()) {
                    meals.add(new Meal(e.philosopherId(), start.time(), e.time(), start.forks()));
                }
            }
        }

        List<String> result = new ArrayList<>();
        for (int i = 0; i < meals.size(); i++) {
            for (int j = i + 1; j < meals.size(); j++) {
                Meal a = meals.get(i);
                Meal b = meals.get(j);
                if (a.philosopher() == b.philosopher()) {
                    continue;
                }
                boolean overlap = a.start() < b.end() && b.start() < a.end();
                if (!overlap) {
                    continue;
                }
                for (Integer fork : a.forks()) {
                    if (b.forks().contains(fork)) {
                        result.add("Fourchette " + fork + " utilisée en même temps par P"
                                + a.philosopher() + " et P" + b.philosopher());
                    }
                }
            }
        }
        return result;
    }

    /** Vue simplifiée de l'état d'un philosophe pour le tableau de bord. */
    public static class PhilosopherView {
        public int id;
        public String state = "THINKING";
        public long clock;
        public long meals;
        public String mode = "";
        public List<Integer> forks = List.of();
        public long lastUpdate;

        PhilosopherView(int id) {
            this.id = id;
        }

        void apply(Event e) {
            if (e.type() == EventType.EATING) {
                meals++; // un repas compte même si l'événement arrive en retard
            }
            // un événement plus ancien (arrivé en retard) ne doit pas écraser l'état affiché.
            // On compare l'heure réelle et pas l'horloge logique : si un philosophe
            // redémarre, son horloge logique repart de 0.
            if (e.time() < lastUpdate) {
                return;
            }
            clock = e.clock();
            mode = e.mode();
            lastUpdate = e.time();
            switch (e.type()) {
                case HUNGRY -> {
                    state = "HUNGRY";
                    forks = List.of();
                }
                case EATING -> {
                    state = "EATING";
                    forks = e.forks();
                }
                case DONE -> {
                    state = "THINKING";
                    forks = List.of();
                }
            }
        }

        PhilosopherView copy() {
            PhilosopherView c = new PhilosopherView(id);
            c.state = state;
            c.clock = clock;
            c.meals = meals;
            c.mode = mode;
            c.forks = forks;
            c.lastUpdate = lastUpdate;
            return c;
        }
    }
}
