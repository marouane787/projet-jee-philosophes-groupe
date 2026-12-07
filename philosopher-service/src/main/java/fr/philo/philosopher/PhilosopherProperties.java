package fr.philo.philosopher;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Toute la configuration d'un philosophe (préfixe "philosopher." dans application.properties).
 * Chaque valeur peut être changée en ligne de commande, par exemple --philosopher.id=3,
 * ou par variable d'environnement, par exemple PHILOSOPHER_ID=3.
 */
@ConfigurationProperties(prefix = "philosopher")
public class PhilosopherProperties {

    /** Identifiant 0..N-1. -1 = le déduire du nom de machine (philosopher-3 -> 3, utile dans Kubernetes). */
    private int id = -1;
    /** Nombre total de philosophes (et donc de fourchettes). */
    private int count = 5;
    /** free | supervised | pair | token | zookeeper */
    private String mode = "free";
    private boolean autostart = true;

    private long thinkMinMs = 500;
    private long thinkMaxMs = 1500;
    private long eatMinMs = 300;
    private long eatMaxMs = 1000;

    /** Comment envoyer les événements au moniteur : http | kafka | none */
    private String events = "http";
    private String monitorUrl = "http://localhost:8080";
    private String kafkaTopic = "philosopher-events";

    private String supervisorUrl = "http://localhost:8090";
    private String zookeeper = "localhost:2181";

    /** Adresses de tous les philosophes, dans l'ordre des identifiants (y compris soi-même). */
    private List<String> peers = new ArrayList<>();

    /** Délai avant de renvoyer une demande ou un jeton qui n'a pas pu être envoyé. */
    private long retryMs = 1000;

    /** Injection de pannes pour les tests : délai ajouté à chaque message reçu. */
    private long faultDelayMs = 0;

    public int resolveId() {
        if (id >= 0) {
            return id;
        }
        String host = System.getenv().getOrDefault("HOSTNAME", "");
        String digits = host.replaceAll("^.*?(\\d+)$", "$1");
        if (!digits.isEmpty() && digits.chars().allMatch(Character::isDigit)) {
            return Integer.parseInt(digits);
        }
        throw new IllegalStateException("philosopher.id non défini et impossible à déduire de HOSTNAME=" + host);
    }

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }
    public int getCount() { return count; }
    public void setCount(int count) { this.count = count; }
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public boolean isAutostart() { return autostart; }
    public void setAutostart(boolean autostart) { this.autostart = autostart; }
    public long getThinkMinMs() { return thinkMinMs; }
    public void setThinkMinMs(long thinkMinMs) { this.thinkMinMs = thinkMinMs; }
    public long getThinkMaxMs() { return thinkMaxMs; }
    public void setThinkMaxMs(long thinkMaxMs) { this.thinkMaxMs = thinkMaxMs; }
    public long getEatMinMs() { return eatMinMs; }
    public void setEatMinMs(long eatMinMs) { this.eatMinMs = eatMinMs; }
    public long getEatMaxMs() { return eatMaxMs; }
    public void setEatMaxMs(long eatMaxMs) { this.eatMaxMs = eatMaxMs; }
    public String getEvents() { return events; }
    public void setEvents(String events) { this.events = events; }
    public String getMonitorUrl() { return monitorUrl; }
    public void setMonitorUrl(String monitorUrl) { this.monitorUrl = monitorUrl; }
    public String getKafkaTopic() { return kafkaTopic; }
    public void setKafkaTopic(String kafkaTopic) { this.kafkaTopic = kafkaTopic; }
    public String getSupervisorUrl() { return supervisorUrl; }
    public void setSupervisorUrl(String supervisorUrl) { this.supervisorUrl = supervisorUrl; }
    public String getZookeeper() { return zookeeper; }
    public void setZookeeper(String zookeeper) { this.zookeeper = zookeeper; }
    public List<String> getPeers() { return peers; }
    public void setPeers(List<String> peers) { this.peers = peers; }
    public long getRetryMs() { return retryMs; }
    public void setRetryMs(long retryMs) { this.retryMs = retryMs; }
    public long getFaultDelayMs() { return faultDelayMs; }
    public void setFaultDelayMs(long faultDelayMs) { this.faultDelayMs = faultDelayMs; }
}
