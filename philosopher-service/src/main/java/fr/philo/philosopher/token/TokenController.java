package fr.philo.philosopher.token;

import fr.philo.philosopher.PhilosopherProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Points d'entrée HTTP du protocole à jetons. N'existe qu'en mode token. */
@RestController
@RequestMapping("/token")
@ConditionalOnProperty(name = "philosopher.mode", havingValue = "token")
public class TokenController {

    private final TokenProtocol protocol;
    private final PhilosopherProperties props;

    public TokenController(TokenProtocol protocol, PhilosopherProperties props) {
        this.protocol = protocol;
        this.props = props;
    }

    @PostMapping("/request")
    public void request(@RequestBody Request request) throws InterruptedException {
        simulateSlowNetwork();
        protocol.onRequest(request);
    }

    @PostMapping("/transfer")
    public void transfer(@RequestParam int fork, @RequestParam int from, @RequestParam long clock)
            throws InterruptedException {
        simulateSlowNetwork();
        protocol.onToken(fork, from, clock);
    }

    @PostMapping("/done")
    public void done(@RequestParam int from, @RequestParam long requestClock, @RequestParam long clock)
            throws InterruptedException {
        simulateSlowNetwork();
        protocol.onDone(from, requestClock, clock);
    }

    @GetMapping("/state")
    public Map<String, Object> state() {
        return protocol.state();
    }

    /** Injection de pannes (tests de résilience) : philosopher.fault-delay-ms. */
    private void simulateSlowNetwork() throws InterruptedException {
        if (props.getFaultDelayMs() > 0) {
            Thread.sleep(props.getFaultDelayMs());
        }
    }
}
