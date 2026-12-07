package fr.philo.philosopher.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import fr.philo.common.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Partie 6 : envoi asynchrone par Kafka. La clé du message est l'id du philosophe :
 * tous ses événements vont dans la même partition et gardent donc leur ordre.
 */
public class KafkaEventPublisher implements EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(KafkaEventPublisher.class);

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper mapper;
    private final String topic;

    public KafkaEventPublisher(KafkaTemplate<String, String> kafka, ObjectMapper mapper, String topic) {
        this.kafka = kafka;
        this.mapper = mapper;
        this.topic = topic;
    }

    @Override
    public void publish(Event event) {
        try {
            String json = mapper.writeValueAsString(event);
            kafka.send(topic, String.valueOf(event.philosopherId()), json)
                    .whenComplete((result, error) -> {
                        if (error != null) {
                            log.warn("Envoi Kafka impossible : {}", error.getMessage());
                        }
                    });
        } catch (JsonProcessingException e) {
            log.error("Événement impossible à convertir en JSON", e);
        } catch (Exception e) {
            // Kafka indisponible : on perd l'événement mais le philosophe continue
            log.warn("Kafka indisponible : {}", e.getMessage());
        }
    }
}
