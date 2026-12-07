package fr.philo.monitor;

import com.fasterxml.jackson.databind.ObjectMapper;
import fr.philo.common.Event;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Partie 6 : réception asynchrone des événements par Kafka.
 * Activé seulement si monitor.kafka.enabled=true (c'est le cas dans docker-compose).
 */
@Component
@ConditionalOnProperty(name = "monitor.kafka.enabled", havingValue = "true")
public class KafkaEventListener {

    private static final Logger log = LoggerFactory.getLogger(KafkaEventListener.class);

    private final EventStore store;
    private final ObjectMapper mapper;
    private final Counter received;

    public KafkaEventListener(EventStore store, ObjectMapper mapper, MeterRegistry registry) {
        this.store = store;
        this.mapper = mapper;
        // même compteur que pour HTTP (Micrometer renvoie le compteur déjà créé)
        this.received = Counter.builder("philo_events_received")
                .description("Nombre d'événements reçus par le moniteur")
                .register(registry);
    }

    @KafkaListener(topics = "${monitor.kafka.topic:philosopher-events}", groupId = "monitor")
    public void onMessage(String json) {
        try {
            store.add(mapper.readValue(json, Event.class));
            received.increment();
        } catch (Exception e) {
            // un message illisible ne doit pas bloquer la consommation des suivants
            log.warn("Message Kafka ignoré : {}", e.getMessage());
        }
    }
}
