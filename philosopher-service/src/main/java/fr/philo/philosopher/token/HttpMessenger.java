package fr.philo.philosopher.token;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.List;

/** Envoi des messages du protocole en HTTP (contrainte de l'énoncé). */
public class HttpMessenger implements Messenger {

    private static final Logger log = LoggerFactory.getLogger(HttpMessenger.class);

    private final List<String> peers;
    private final RestClient client;

    public HttpMessenger(List<String> peers, RestClient client) {
        this.peers = peers;
        this.client = client;
    }

    @Override
    public Delivery sendRequest(int to, Request request) {
        return call(() -> client.post().uri(peers.get(to) + "/token/request").body(request)
                .retrieve().toBodilessEntity());
    }

    @Override
    public Delivery sendToken(int to, int fork, int from, long clock) {
        return call(() -> client.post()
                .uri(peers.get(to) + "/token/transfer?fork={f}&from={from}&clock={c}", fork, from, clock)
                .retrieve().toBodilessEntity());
    }

    @Override
    public Delivery sendDone(int to, int from, long requestClock, long clock) {
        return call(() -> client.post()
                .uri(peers.get(to) + "/token/done?from={from}&requestClock={r}&clock={c}", from, requestClock, clock)
                .retrieve().toBodilessEntity());
    }

    private Delivery call(Runnable http) {
        try {
            http.run();
            return Delivery.DELIVERED;
        } catch (ResourceAccessException e) {
            log.debug("Message non délivré : {}", e.getMessage());
            // la connexion n'a jamais été établie = le message n'est sûrement pas arrivé ;
            // sinon (délai de lecture dépassé après l'envoi...) = on ne sait pas
            return neverConnected(e) ? Delivery.NOT_DELIVERED : Delivery.UNKNOWN;
        } catch (RestClientResponseException e) {
            log.debug("Message refusé : {}", e.getMessage());
            return Delivery.NOT_DELIVERED; // le destinataire a répondu par une erreur
        } catch (RuntimeException e) {
            log.warn("Erreur inattendue à l'envoi : {}", e.toString());
            return Delivery.NOT_DELIVERED;
        }
    }

    private static boolean neverConnected(Exception e) {
        if (hasCause(e, ConnectException.class)            // connexion refusée
                || hasCause(e, UnknownHostException.class)     // nom inconnu (conteneur arrêté)
                || hasCause(e, NoRouteToHostException.class)) {
            return true;
        }
        // délai de CONNEXION dépassé (et pas délai de lecture)
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SocketTimeoutException && String.valueOf(t.getMessage()).toLowerCase().contains("connect")) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasCause(Throwable e, Class<? extends Throwable> type) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
    }
}
