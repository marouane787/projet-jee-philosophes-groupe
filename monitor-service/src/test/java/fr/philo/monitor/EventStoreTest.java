package fr.philo.monitor;

import fr.philo.common.Event;
import fr.philo.common.EventType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventStoreTest {

    private static Event ev(int id, EventType type, long clock, long time, Integer... forks) {
        return new Event(id, type, clock, time, List.of(forks), "token");
    }

    @Test
    void historyIsSortedByClockThenId() {
        EventStore store = new EventStore();
        store.add(ev(1, EventType.EATING, 3, 0));
        store.add(ev(0, EventType.HUNGRY, 1, 0));
        store.add(ev(1, EventType.HUNGRY, 1, 0));

        List<Event> history = store.history(10);

        assertEquals(0, history.get(0).philosopherId());
        assertEquals(1, history.get(1).philosopherId());
        assertEquals(3, history.get(2).clock());
    }

    @Test
    void lateEventDoesNotOverwriteState() {
        EventStore store = new EventStore();
        store.add(ev(0, EventType.EATING, 5, 2000, 0, 1));
        store.add(ev(0, EventType.HUNGRY, 4, 1000)); // arrivé en retard

        assertEquals("EATING", store.philosophers().get(0).state);
        assertEquals(1, store.philosophers().get(0).meals);
    }

    @Test
    void restartedPhilosopherWithSmallerClockIsStillDisplayed() {
        EventStore store = new EventStore();
        store.add(ev(0, EventType.EATING, 900, 1000, 0, 1));
        store.add(ev(0, EventType.HUNGRY, 3, 5000)); // redémarré : horloge repartie de 0

        assertEquals("HUNGRY", store.philosophers().get(0).state);
    }

    @Test
    void detectsTwoPhilosophersEatingWithSameFork() {
        EventStore store = new EventStore();
        store.add(ev(0, EventType.EATING, 1, 100, 0, 1));
        store.add(ev(1, EventType.EATING, 1, 150, 1, 2)); // fourchette 1 déjà prise
        store.add(ev(0, EventType.DONE, 2, 200));
        store.add(ev(1, EventType.DONE, 2, 250));

        assertEquals(1, store.conflicts().size());
    }

    @Test
    void noConflictWhenMealsFollowEachOther() {
        EventStore store = new EventStore();
        store.add(ev(0, EventType.EATING, 1, 100, 0, 1));
        store.add(ev(0, EventType.DONE, 2, 200));
        store.add(ev(1, EventType.EATING, 1, 200, 1, 2));
        store.add(ev(1, EventType.DONE, 2, 300));

        assertTrue(store.conflicts().isEmpty());
    }
}
