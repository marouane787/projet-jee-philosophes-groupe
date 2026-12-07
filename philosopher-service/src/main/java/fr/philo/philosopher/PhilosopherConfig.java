package fr.philo.philosopher;

import com.fasterxml.jackson.databind.ObjectMapper;
import fr.philo.philosopher.events.EventPublisher;
import fr.philo.philosopher.events.HttpEventPublisher;
import fr.philo.philosopher.events.KafkaEventPublisher;
import fr.philo.philosopher.forks.Forks;
import fr.philo.philosopher.forks.NoForks;
import fr.philo.philosopher.forks.PairForks;
import fr.philo.philosopher.forks.SupervisedForks;
import fr.philo.philosopher.forks.TokenForks;
import fr.philo.philosopher.forks.ZooKeeperForks;
import fr.philo.philosopher.token.HttpMessenger;
import fr.philo.philosopher.token.TokenProtocol;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.CuratorFrameworkFactory;
import org.apache.curator.retry.ExponentialBackoffRetry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Duration;

/**
 * Assemblage des objets selon le mode choisi (philosopher.mode).
 * C'est ici qu'on choisit quelle partie de l'énoncé on fait tourner.
 */
@Configuration
@EnableScheduling
public class PhilosopherConfig {

    /** Client HTTP avec des délais : un service qui ne répond pas ne doit pas bloquer indéfiniment. */
    static org.springframework.web.client.RestClient restClient(String baseUrl, Duration connect, Duration read) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connect);
        factory.setReadTimeout(read);
        var builder = org.springframework.web.client.RestClient.builder().requestFactory(factory);
        if (baseUrl != null) {
            builder.baseUrl(baseUrl);
        }
        return builder.build();
    }

    @Bean
    public LamportClock lamportClock() {
        return new LamportClock();
    }

    @Bean
    public EventPublisher eventPublisher(PhilosopherProperties props,
                                         ObjectProvider<KafkaTemplate<String, String>> kafka,
                                         ObjectMapper mapper) {
        return switch (props.getEvents()) {
            case "http" -> new HttpEventPublisher(
                    restClient(props.getMonitorUrl(), Duration.ofSeconds(1), Duration.ofSeconds(2)));
            case "kafka" -> new KafkaEventPublisher(kafka.getObject(), mapper, props.getKafkaTopic());
            default -> event -> { }; // "none" : on n'envoie rien (tests)
        };
    }

    // ---------------------------------------------------------------- fourchettes

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(name = "philosopher.mode", havingValue = "token")
    public TokenProtocol tokenProtocol(PhilosopherProperties props, LamportClock clock) {
        int me = props.resolveId();
        var client = restClient(null, Duration.ofSeconds(1), Duration.ofSeconds(5));
        HttpMessenger messenger = new HttpMessenger(props.getPeers(), client);
        boolean createOwnToken = !joinRunningSystem(me, props, client, clock);
        return new TokenProtocol(me, props.getCount(), Forks.forksOf(me, props.getCount()),
                clock, messenger, props.getRetryMs(), createOwnToken);
    }

    /**
     * Au démarrage on interroge les autres philosophes (GET /token/state).
     *  - On recale notre horloge sur la plus grande horloge vue : après un redémarrage
     *    notre horloge repartirait de 0 et nos demandes seraient prises pour de vieilles
     *    demandes déjà servies.
     *  - Si un autre philosophe a déjà notre jeton, il ne faut pas en recréer un
     *    (il y en aurait deux). Au premier démarrage personne ne l'a : on le crée.
     * @return true si notre jeton existe déjà chez un autre philosophe
     */
    private static boolean joinRunningSystem(int me, PhilosopherProperties props,
                                             org.springframework.web.client.RestClient client,
                                             LamportClock clock) {
        boolean someoneHasIt = false;
        for (int other = 0; other < props.getPeers().size(); other++) {
            if (other == me) {
                continue;
            }
            try {
                java.util.Map<?, ?> state = client.get().uri(props.getPeers().get(other) + "/token/state")
                        .retrieve().body(java.util.Map.class);
                if (state == null) {
                    continue;
                }
                if (state.get("clock") instanceof Number otherClock) {
                    clock.update(otherClock.longValue());
                }
                if (state.get("heldTokens") instanceof java.util.List<?> held && held.contains(me)) {
                    org.slf4j.LoggerFactory.getLogger(PhilosopherConfig.class)
                            .warn("P{} redémarre : son jeton est chez P{}, il n'est pas recréé", me, other);
                    someoneHasIt = true;
                }
            } catch (Exception e) {
                // philosophe pas encore démarré ou en panne : on passe au suivant
            }
        }
        return someoneHasIt;
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = "philosopher.mode", havingValue = "zookeeper")
    public CuratorFramework curator(PhilosopherProperties props) {
        CuratorFramework client = CuratorFrameworkFactory.builder()
                .connectString(props.getZookeeper())
                .sessionTimeoutMs(10_000)
                .retryPolicy(new ExponentialBackoffRetry(500, 5))
                .build();
        client.start();
        return client;
    }

    @Bean
    public Forks forks(PhilosopherProperties props,
                       ObjectProvider<TokenProtocol> token,
                       ObjectProvider<CuratorFramework> curator) {
        int me = props.resolveId();
        int n = props.getCount();
        var supervisor = restClient(props.getSupervisorUrl(), Duration.ofSeconds(1), Duration.ofSeconds(5));
        return switch (props.getMode()) {
            case "free" -> new NoForks();
            case "supervised" -> new SupervisedForks(supervisor, me, n, 50);
            case "pair" -> new PairForks(supervisor, me, n);
            case "token" -> new TokenForks(token.getObject());
            case "zookeeper" -> new ZooKeeperForks(curator.getObject(), me, n);
            default -> throw new IllegalArgumentException("mode inconnu : " + props.getMode());
        };
    }

    @Bean(destroyMethod = "stop")
    public Philosopher philosopher(PhilosopherProperties props, Forks forks, EventPublisher events, LamportClock clock) {
        return new Philosopher(props.resolveId(), props.getMode(), forks, events, clock, props);
    }

    /** Démarre la boucle du philosophe quand l'application est prête. */
    @Bean
    public ApplicationRunner startPhilosopher(Philosopher philosopher, PhilosopherProperties props) {
        return args -> {
            if (props.isAutostart()) {
                philosopher.start();
            }
        };
    }

    /** Retente régulièrement les envois de jetons qui ont échoué (mode token). */
    @Configuration
    @ConditionalOnProperty(name = "philosopher.mode", havingValue = "token")
    static class TokenRetry {

        private final TokenProtocol protocol;

        TokenRetry(TokenProtocol protocol) {
            this.protocol = protocol;
        }

        @Scheduled(fixedDelayString = "${philosopher.retry-ms:1000}")
        void retry() {
            protocol.retry();
        }
    }
}
