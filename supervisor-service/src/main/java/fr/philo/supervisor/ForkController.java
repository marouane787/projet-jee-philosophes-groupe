package fr.philo.supervisor;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * API du superviseur.
 *
 * Partie 2  : GET /forks/{f}, POST /forks/{f}/take, POST /forks/{f}/release
 * Partie 3  : POST /pairs/take, POST /pairs/release (les deux fourchettes d'un coup)
 */
@RestController
public class ForkController {

    private final ForkTable table;

    public ForkController(ForkTable table) {
        this.table = table;
    }

    @GetMapping("/forks")
    public Map<String, Object> all() {
        List<Integer> owners = table.snapshot();
        return Map.of("locked", table.isLocked(), "owners", owners);
    }

    @GetMapping("/forks/{fork}")
    public Map<String, Object> isFree(@PathVariable int fork) {
        return Map.of("fork", fork, "free", table.isFree(fork));
    }

    @PostMapping("/forks/{fork}/take")
    public Map<String, Object> take(@PathVariable int fork, @RequestParam int philosopher) {
        return Map.of("fork", fork, "granted", table.take(fork, philosopher));
    }

    @PostMapping("/forks/{fork}/release")
    public Map<String, Object> release(@PathVariable int fork, @RequestParam int philosopher) {
        return Map.of("fork", fork, "released", table.release(fork, philosopher));
    }

    @PostMapping("/pairs/take")
    public Map<String, Object> takePair(@RequestParam int philosopher, @RequestParam int left, @RequestParam int right) {
        return Map.of("granted", table.takePair(philosopher, left, right));
    }

    @PostMapping("/pairs/release")
    public Map<String, Object> releasePair(@RequestParam int philosopher, @RequestParam int left, @RequestParam int right) {
        return Map.of("released", table.releasePair(philosopher, left, right));
    }

    @DeleteMapping("/forks")
    public void reset() {
        table.reset();
    }
}
