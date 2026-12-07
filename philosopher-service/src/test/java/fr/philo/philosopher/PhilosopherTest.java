package fr.philo.philosopher;

import fr.philo.common.Event;
import fr.philo.common.EventType;
import fr.philo.philosopher.events.EventPublisher;
import fr.philo.philosopher.forks.Forks;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PhilosopherTest {

    private static PhilosopherProperties fastProps() {
        PhilosopherProperties props = new PhilosopherProperties();
        props.setThinkMinMs(1);
        props.setThinkMaxMs(2);
        props.setEatMinMs(1);
        props.setEatMaxMs(2);
        return props;
    }

    @Test
    void cycleIsHungryEatingDoneWithIncreasingClock() throws Exception {
        Forks forks = mock(Forks.class);
        when(forks.acquire()).thenReturn(List.of(1, 2));
        EventPublisher events = mock(EventPublisher.class);

        Philosopher p = new Philosopher(1, "test", forks, events, new LamportClock(), fastProps());
        p.start();
        Thread.sleep(200);
        p.stop();

        ArgumentCaptor<Event> captor = ArgumentCaptor.forClass(Event.class);
        verify(events, atLeast(3)).publish(captor.capture());
        List<Event> sent = captor.getAllValues();

        assertEquals(EventType.HUNGRY, sent.get(0).type());
        assertEquals(EventType.EATING, sent.get(1).type());
        assertEquals(List.of(1, 2), sent.get(1).forks());
        assertEquals(EventType.DONE, sent.get(2).type());
        for (int i = 1; i < sent.size(); i++) {
            assertTrue(sent.get(i).clock() > sent.get(i - 1).clock(), "l'horloge doit toujours augmenter");
        }
        assertTrue(p.getMealCount() > 0);
    }

    @Test
    void forksAreReleasedAfterEachMeal() throws Exception {
        Forks forks = mock(Forks.class);
        when(forks.acquire()).thenReturn(List.of(0, 1));

        Philosopher p = new Philosopher(0, "test", forks, e -> { }, new LamportClock(), fastProps());
        p.start();
        Thread.sleep(200);
        p.stop();

        verify(forks, atLeast((int) p.getMealCount())).release();
    }

    @Test
    void errorInForksStopsThePhilosopherCleanly() throws Exception {
        Forks forks = mock(Forks.class);
        when(forks.acquire()).thenThrow(new IllegalStateException("superviseur injoignable"));

        Philosopher p = new Philosopher(0, "test", forks, e -> { }, new LamportClock(), fastProps());
        p.start();
        Thread.sleep(100);
        p.stop();

        assertEquals(0, p.getMealCount());
        verify(forks, org.mockito.Mockito.never()).release();
    }

    @Test
    void forkAssignmentRule() {
        assertEquals(List.of(0, 1), Forks.forksOf(0, 5));
        assertEquals(List.of(2, 3), Forks.forksOf(2, 5));
        assertEquals(List.of(0, 4), Forks.forksOf(4, 5)); // le dernier partage la fourchette 0 avec le premier
    }
}
