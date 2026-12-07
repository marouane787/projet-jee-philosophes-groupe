package fr.philo.philosopher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LamportClockTest {

    @Test
    void tickIncrements() {
        LamportClock clock = new LamportClock();
        assertEquals(1, clock.tick());
        assertEquals(2, clock.tick());
    }

    @Test
    void receivingABiggerClockJumpsAhead() {
        LamportClock clock = new LamportClock();
        clock.tick();
        assertEquals(11, clock.update(10));
    }

    @Test
    void receivingASmallerClockStillIncrements() {
        LamportClock clock = new LamportClock();
        clock.update(10);
        assertEquals(12, clock.update(3));
    }
}
