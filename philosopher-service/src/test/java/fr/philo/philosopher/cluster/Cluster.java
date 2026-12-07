package fr.philo.philosopher.cluster;

import fr.philo.philosopher.Meal;
import fr.philo.philosopher.Philosopher;
import fr.philo.philosopher.PhilosopherApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * Démarre N vrais microservices philosophes (N contextes Spring Boot, chacun avec
 * son serveur Tomcat sur son port) dans la JVM du test. Ils communiquent en HTTP
 * comme en production.
 */
public class Cluster implements AutoCloseable {

    private final List<ConfigurableApplicationContext> contexts = new ArrayList<>();
    private final List<String> urls = new ArrayList<>();
    private final List<String[]> arguments = new ArrayList<>();

    public static Cluster start(int n, String mode, IntFunction<Map<String, Object>> extraProperties) {
        Cluster cluster = new Cluster();
        List<Integer> ports = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            ports.add(freePort());
            cluster.urls.add("http://localhost:" + ports.get(i));
        }
        String peers = String.join(",", cluster.urls);
        for (int i = 0; i < n; i++) {
            Map<String, Object> props = new HashMap<>();
            props.put("server.port", ports.get(i));
            props.put("philosopher.id", i);
            props.put("philosopher.count", n);
            props.put("philosopher.mode", mode);
            props.put("philosopher.peers", peers);
            props.put("philosopher.events", "none");
            props.put("philosopher.autostart", false);
            props.put("philosopher.think-min-ms", 5);
            props.put("philosopher.think-max-ms", 30);
            props.put("philosopher.eat-min-ms", 5);
            props.put("philosopher.eat-max-ms", 20);
            props.put("philosopher.retry-ms", 200);
            props.put("spring.main.banner-mode", "off");
            props.put("logging.level.root", "WARN");
            props.putAll(extraProperties.apply(i));
            // passées comme arguments de ligne de commande pour être prioritaires
            // sur application.properties
            String[] args = props.entrySet().stream()
                    .map(e -> "--" + e.getKey() + "=" + e.getValue())
                    .toArray(String[]::new);
            cluster.arguments.add(args);
            cluster.contexts.add(new SpringApplicationBuilder(PhilosopherApplication.class).run(args));
        }
        return cluster;
    }

    public static Cluster start(int n, String mode) {
        return start(n, mode, i -> Map.of());
    }

    public void startAll() {
        for (int i = 0; i < contexts.size(); i++) {
            philosopher(i).start();
        }
    }

    public void stopAll() {
        for (int i = 0; i < contexts.size(); i++) {
            if (contexts.get(i).isActive()) {
                philosopher(i).stop();
            }
        }
    }

    public Philosopher philosopher(int i) {
        return contexts.get(i).getBean(Philosopher.class);
    }

    public <T> T bean(int i, Class<T> type) {
        return contexts.get(i).getBean(type);
    }

    public String url(int i) {
        return urls.get(i);
    }

    public boolean isAlive(int i) {
        return contexts.get(i).isActive();
    }

    /** Arrêt brutal d'un philosophe (simulation de panne). */
    public void kill(int i) {
        contexts.get(i).close();
    }

    /** Redémarre un philosophe arrêté, sur le même port (comme un redémarrage de conteneur). */
    public void restart(int i) {
        contexts.set(i, new SpringApplicationBuilder(PhilosopherApplication.class).run(arguments.get(i)));
    }

    public int size() {
        return contexts.size();
    }

    /** Tous les repas de tous les philosophes encore vivants. */
    public List<Meal> allMeals() {
        List<Meal> meals = new ArrayList<>();
        for (int i = 0; i < contexts.size(); i++) {
            if (isAlive(i)) {
                meals.addAll(philosopher(i).getMeals());
            }
        }
        return meals;
    }

    /** Vérifie l'exclusion mutuelle : deux repas qui partagent une fourchette ne se chevauchent pas. */
    public static List<String> violations(List<Meal> meals) {
        List<String> result = new ArrayList<>();
        for (int a = 0; a < meals.size(); a++) {
            for (int b = a + 1; b < meals.size(); b++) {
                Meal x = meals.get(a);
                Meal y = meals.get(b);
                if (x.philosopher() != y.philosopher() && x.sharesForkWith(y) && x.overlaps(y)) {
                    result.add("P" + x.philosopher() + " et P" + y.philosopher() + " mangent ensemble avec "
                            + x.forks() + "/" + y.forks());
                }
            }
        }
        return result;
    }

    @Override
    public void close() {
        stopAll();
        for (ConfigurableApplicationContext c : contexts) {
            if (c.isActive()) {
                c.close();
            }
        }
    }

    private static int freePort() {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
