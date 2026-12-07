package fr.philo.philosopher.events;

import fr.philo.common.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Partie 1 : envoi en HTTP (POST /api/events).
 * L'envoi se fait dans un autre thread : si le moniteur est lent ou arrêté,
 * le philosophe continue de vivre normalement.
 */
public class HttpEventPublisher implements EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(HttpEventPublisher.class);

    private final RestClient client;
    private final ExecutorService sender = Executors.newSingleThreadExecutor();

    public HttpEventPublisher(RestClient client) {
        this.client = client;
    }

    @Override
    public void publish(Event event) {
        sender.submit(() -> {
            try {
                client.post().uri("/api/events").body(event).retrieve().toBodilessEntity();
            } catch (Exception e) {
                log.debug("Moniteur injoignable : {}", e.getMessage());
            }
        });
    }
}
