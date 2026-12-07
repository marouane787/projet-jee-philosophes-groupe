package fr.philo.monitor;

import fr.philo.common.Event;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** API REST du moniteur. Le tableau de bord (index.html) l'interroge régulièrement. */
@RestController
@RequestMapping("/api")
public class EventController {

    private final EventStore store;
    private final Counter received;

    public EventController(EventStore store, MeterRegistry registry) {
        this.store = store;
        this.received = Counter.builder("philo_events_received")
                .description("Nombre d'événements reçus par le moniteur")
                .register(registry);
    }

    /** Réception d'un événement envoyé en HTTP par un philosophe. */
    @PostMapping("/events")
    public void receive(@RequestBody Event event) {
        store.add(event);
        received.increment();
    }

    @GetMapping("/events")
    public List<Event> history(@RequestParam(defaultValue = "100") int limit) {
        return store.history(limit);
    }

    /** Résumé utilisé par le tableau de bord. */
    @GetMapping("/state")
    public Map<String, Object> state() {
        return Map.of(
                "philosophers", store.philosophers(),
                "totalEvents", store.totalReceived(),
                "conflicts", store.conflicts());
    }

    @DeleteMapping("/events")
    public void clear() {
        store.clear();
    }
}
