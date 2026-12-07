package fr.philo.philosopher;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class PhilosopherController {

    private final Philosopher philosopher;
    private final LamportClock clock;

    public PhilosopherController(Philosopher philosopher, LamportClock clock) {
        this.philosopher = philosopher;
        this.clock = clock;
    }

    @GetMapping("/state")
    public Map<String, Object> state() {
        return Map.of(
                "id", philosopher.getId(),
                "mode", philosopher.getMode(),
                "state", philosopher.getState(),
                "meals", philosopher.getMealCount(),
                "clock", clock.get(),
                "running", philosopher.isRunning());
    }

    @PostMapping("/start")
    public void start() {
        philosopher.start();
    }

    @PostMapping("/stop")
    public void stop() {
        philosopher.stop();
    }
}
