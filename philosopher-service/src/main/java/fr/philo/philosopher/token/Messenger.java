package fr.philo.philosopher.token;

/**
 * Envoi des messages du protocole à un autre philosophe.
 * L'implémentation réelle passe par HTTP (HttpMessenger). Les tests utilisent
 * un faux réseau en mémoire ou un mock Mockito.
 */
public interface Messenger {

    enum Delivery {
        /** le destinataire a bien reçu le message */
        DELIVERED,
        /** le message n'est sûrement pas arrivé (connexion refusée...) */
        NOT_DELIVERED,
        /** on ne sait pas (délai dépassé pendant la réponse) */
        UNKNOWN
    }

    Delivery sendRequest(int to, Request request);

    Delivery sendToken(int to, int fork, int from, long clock);

    Delivery sendDone(int to, int from, long requestClock, long clock);
}
