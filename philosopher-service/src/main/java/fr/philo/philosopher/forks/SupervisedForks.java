package fr.philo.philosopher.forks;

import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * Partie 2 : version naïve. Le philosophe demande sa fourchette gauche au superviseur,
 * la garde, puis demande la droite. S'il n'obtient pas la droite il attend... en gardant
 * la gauche. Si tous les philosophes ont pris leur gauche en même temps : interblocage.
 */
public class SupervisedForks implements Forks {

    private final RestClient supervisor;
    private final int me;
    private final int left;
    private final int right;
    private final long pollMs;

    public SupervisedForks(RestClient supervisor, int me, int count, long pollMs) {
        this.supervisor = supervisor;
        this.me = me;
        this.left = me;
        this.right = (me + 1) % count;
        this.pollMs = pollMs;
    }

    @Override
    public List<Integer> acquire() throws InterruptedException {
        takeOne(left);
        takeOne(right); // on garde la gauche pendant qu'on attend la droite
        return List.of(left, right);
    }

    private void takeOne(int fork) throws InterruptedException {
        while (true) {
            // 1. "la fourchette est-elle disponible ?"
            Map<?, ?> state = supervisor.get().uri("/forks/{f}", fork).retrieve().body(Map.class);
            if (state != null && Boolean.TRUE.equals(state.get("free"))) {
                // 2. "alors je la demande"
                Map<?, ?> answer = supervisor.post().uri("/forks/{f}/take?philosopher={p}", fork, me)
                        .retrieve().body(Map.class);
                if (answer != null && Boolean.TRUE.equals(answer.get("granted"))) {
                    return;
                }
            }
            Thread.sleep(pollMs);
        }
    }

    @Override
    public void release() {
        supervisor.post().uri("/forks/{f}/release?philosopher={p}", left, me).retrieve().toBodilessEntity();
        supervisor.post().uri("/forks/{f}/release?philosopher={p}", right, me).retrieve().toBodilessEntity();
    }
}
