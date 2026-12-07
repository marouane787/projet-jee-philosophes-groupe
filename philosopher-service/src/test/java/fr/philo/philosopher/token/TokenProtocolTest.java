package fr.philo.philosopher.token;

import fr.philo.philosopher.LamportClock;
import fr.philo.philosopher.token.Messenger.Delivery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests unitaires du protocole à jetons avec un Messenger simulé par Mockito.
 * On teste le point de vue de P0 (fourchettes 0 et 1) dans une table de 5.
 */
class TokenProtocolTest {

    private Messenger messenger;
    private TokenProtocol p0;

    @BeforeEach
    void setUp() {
        messenger = mock(Messenger.class);
        when(messenger.sendToken(anyInt(), anyInt(), anyInt(), anyLong())).thenReturn(Delivery.DELIVERED);
        when(messenger.sendRequest(anyInt(), any())).thenReturn(Delivery.DELIVERED);
        when(messenger.sendDone(anyInt(), anyInt(), anyLong(), anyLong())).thenReturn(Delivery.DELIVERED);
        p0 = new TokenProtocol(0, 5, List.of(0, 1), new LamportClock(), messenger, 10_000);
    }

    /** Donne à P0 le jeton 1 et le fait manger. */
    private void makeP0Eat() throws InterruptedException {
        p0.onToken(1, 1, 0);
        p0.acquire(); // P0 possède 0 et 1 : il mange tout de suite
        assertTrue(p0.isEating());
    }

    /** Lance acquire() dans un autre thread et attend que la demande soit enregistrée. */
    private Thread makeP0Hungry() throws InterruptedException {
        Thread t = new Thread(() -> {
            try {
                p0.acquire();
            } catch (InterruptedException ignored) {
                // fin du test
            }
        });
        t.start();
        while (p0.state().get("myRequest") == null) {
            Thread.sleep(5);
        }
        return t;
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long end = System.currentTimeMillis() + 2000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        assertTrue(condition.getAsBoolean());
    }

    @Test
    @DisplayName("Au départ Pi possède le jeton Fi")
    void initiallyHoldsOwnToken() {
        assertEquals(Set.of(0), p0.heldTokens());
    }

    @Test
    @DisplayName("Un philosophe qui pense donne son jeton à celui qui le demande")
    void idleHolderGivesToken() {
        p0.onRequest(new Request(4, 1, List.of(0, 4)));

        verify(messenger, timeout(1000)).sendToken(eq(4), eq(0), eq(0), anyLong());
        assertTrue(p0.heldTokens().isEmpty());
    }

    @Test
    @DisplayName("Un philosophe qui mange garde ses jetons et les donne à la fin du repas")
    void eatingHolderDefers() throws Exception {
        makeP0Eat();

        p0.onRequest(new Request(4, 1, List.of(0, 4)));
        verify(messenger, after(300).never()).sendToken(eq(4), anyInt(), anyInt(), anyLong());

        p0.release();
        verify(messenger, timeout(1000)).sendToken(eq(4), eq(0), eq(0), anyLong());
        verify(messenger, timeout(1000)).sendDone(eq(4), eq(0), anyLong(), anyLong());
    }

    @Test
    @DisplayName("Si ma demande est plus ancienne, je garde le jeton")
    void olderOwnRequestKeepsToken() throws Exception {
        Thread hungry = makeP0Hungry(); // demande de P0 avec horloge 1

        p0.onRequest(new Request(4, 5, List.of(0, 4)));

        verify(messenger, after(300).never()).sendToken(eq(4), anyInt(), anyInt(), anyLong());
        assertEquals(Set.of(0), p0.heldTokens());
        hungry.interrupt();
    }

    @Test
    @DisplayName("Si l'autre demande est plus ancienne, je cède le jeton même si j'ai faim")
    void olderOtherRequestGetsToken() throws Exception {
        Thread hungry = makeP0Hungry(); // horloge 1

        p0.onRequest(new Request(4, 0, List.of(0, 4))); // horloge 0 : plus ancienne

        verify(messenger, timeout(1000)).sendToken(eq(4), eq(0), eq(0), anyLong());
        hungry.interrupt();
    }

    @Test
    @DisplayName("À horloge égale, le plus petit identifiant est prioritaire")
    void tieBrokenById() throws Exception {
        Thread hungry = makeP0Hungry(); // horloge 1, id 0

        p0.onRequest(new Request(4, 1, List.of(0, 4))); // horloge 1, id 4

        verify(messenger, after(300).never()).sendToken(eq(4), anyInt(), anyInt(), anyLong());
        hungry.interrupt();
    }

    @Test
    @DisplayName("À la fin du repas, le jeton va à la demande la plus ancienne")
    void tokenGoesToOldestRequest() throws Exception {
        makeP0Eat();
        p0.onRequest(new Request(4, 9, List.of(0, 4)));
        p0.onRequest(new Request(2, 3, List.of(0, 2))); // plus ancienne

        p0.release();

        verify(messenger, timeout(1000)).sendToken(eq(2), eq(0), eq(0), anyLong());
        verify(messenger, after(300).never()).sendToken(eq(4), eq(0), anyInt(), anyLong());
    }

    @Test
    @DisplayName("Une demande déjà servie (DONE reçu) arrivée en retard est ignorée")
    void staleRequestIgnored() {
        p0.onDone(4, 7, 8);
        p0.onRequest(new Request(4, 7, List.of(0, 4)));

        verify(messenger, after(300).never()).sendToken(anyInt(), anyInt(), anyInt(), anyLong());
    }

    @Test
    @DisplayName("Une demande reçue deux fois (retransmission) ne fait envoyer le jeton qu'une fois")
    void duplicateRequestIsHarmless() {
        Request r = new Request(4, 1, List.of(0, 4));
        p0.onRequest(r);
        p0.onRequest(r);

        verify(messenger, timeout(1000)).sendToken(eq(4), eq(0), eq(0), anyLong());
    }

    @Test
    @DisplayName("Destinataire injoignable : le jeton est conservé et sa demande oubliée")
    void unreachableRequesterKeepsToken() throws Exception {
        when(messenger.sendToken(eq(4), anyInt(), anyInt(), anyLong())).thenReturn(Delivery.NOT_DELIVERED);

        p0.onRequest(new Request(4, 1, List.of(0, 4)));

        verify(messenger, timeout(1000)).sendToken(eq(4), eq(0), eq(0), anyLong());
        waitUntil(() -> p0.heldTokens().equals(Set.of(0)));
        assertTrue(((List<?>) p0.state().get("pendingRequests")).isEmpty());
    }

    @Test
    @DisplayName("Résultat incertain : on ne garde pas le jeton (pas de duplication possible)")
    void unknownDeliveryDoesNotDuplicate() {
        when(messenger.sendToken(eq(4), anyInt(), anyInt(), anyLong())).thenReturn(Delivery.UNKNOWN);

        p0.onRequest(new Request(4, 1, List.of(0, 4)));

        assertTrue(p0.heldTokens().isEmpty());
    }

    @Test
    @DisplayName("L'horloge de Lamport avance avec les messages reçus")
    void clockFollowsMessages() {
        p0.onRequest(new Request(3, 50, List.of(3, 4)));

        assertTrue((long) p0.state().get("clock") > 50);
    }

    @Test
    @DisplayName("Erreur : recevoir un jeton qu'on a déjà est détecté")
    void duplicateTokenDetected() {
        p0.onToken(0, 3, 1);

        assertEquals(1, p0.duplicateTokens());
    }

    @Test
    @DisplayName("La demande est diffusée à tous les autres philosophes")
    void requestIsBroadcast() throws Exception {
        Thread hungry = makeP0Hungry();

        for (int other = 1; other < 5; other++) {
            verify(messenger, timeout(1000)).sendRequest(eq(other), any(Request.class));
        }
        hungry.interrupt();
    }
}
