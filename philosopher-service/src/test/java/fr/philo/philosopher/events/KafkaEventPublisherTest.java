package fr.philo.philosopher.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import fr.philo.common.Event;
import fr.philo.common.EventType;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KafkaEventPublisherTest {

    @Test
    @SuppressWarnings("unchecked")
    void sendsJsonWithPhilosopherIdAsKey() {
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(new CompletableFuture<>());
        KafkaEventPublisher publisher = new KafkaEventPublisher(kafka, new ObjectMapper(), "philosopher-events");

        publisher.publish(new Event(3, EventType.EATING, 12, 1000, List.of(3, 4), "token"));

        verify(kafka).send(eq("philosopher-events"), eq("3"), contains("\"type\":\"EATING\""));
    }
}
