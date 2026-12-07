package fr.philo.philosopher.forks;

import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Parties 3.1 et 3.2 : le philosophe demande ses deux fourchettes en une seule requête.
 * Le superviseur répond oui (les deux sont réservées) ou non (rien n'est réservé).
 * Si c'est non, on réessaie après une petite attente aléatoire.
 * La correction dépend du superviseur : sans verrou (3.1) deux voisins peuvent
 * recevoir "oui" en même temps, avec verrou (3.2) c'est impossible.
 */
public class PairForks implements Forks {

    private final RestClient supervisor;
    private final int me;
    private final int left;
    private final int right;

    public PairForks(RestClient supervisor, int me, int count) {
        this.supervisor = supervisor;
        this.me = me;
        this.left = me;
        this.right = (me + 1) % count;
    }

    @Override
    public List<Integer> acquire() throws InterruptedException {
        while (true) {
            Map<?, ?> answer = supervisor.post()
                    .uri("/pairs/take?philosopher={p}&left={l}&right={r}", me, left, right)
                    .retrieve().body(Map.class);
            if (answer != null && Boolean.TRUE.equals(answer.get("granted"))) {
                return List.of(left, right);
            }
            // attente aléatoire pour éviter que deux voisins réessaient toujours ensemble
            Thread.sleep(ThreadLocalRandom.current().nextLong(20, 100));
        }
    }

    @Override
    public void release() {
        supervisor.post().uri("/pairs/release?philosopher={p}&left={l}&right={r}", me, left, right)
                .retrieve().toBodilessEntity();
    }
}
