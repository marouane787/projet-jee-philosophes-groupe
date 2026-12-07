package fr.philo.supervisor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SupervisorConfig {

    @Bean
    public ForkTable forkTable(@Value("${supervisor.forks:5}") int forks,
                               @Value("${supervisor.locked:false}") boolean locked,
                               @Value("${supervisor.simulated-work-ms:0}") long simulatedWorkMs) {
        return new ForkTable(forks, locked, simulatedWorkMs);
    }
}
