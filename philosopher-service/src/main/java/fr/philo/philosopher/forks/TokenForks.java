package fr.philo.philosopher.forks;

import fr.philo.philosopher.token.TokenProtocol;

import java.util.List;

/** Partie 3.3 : les fourchettes sont obtenues par le protocole distribué à jetons. */
public class TokenForks implements Forks {

    private final TokenProtocol protocol;

    public TokenForks(TokenProtocol protocol) {
        this.protocol = protocol;
    }

    @Override
    public List<Integer> acquire() throws InterruptedException {
        protocol.acquire();
        return protocol.myForks();
    }

    @Override
    public void release() {
        protocol.release();
    }
}
