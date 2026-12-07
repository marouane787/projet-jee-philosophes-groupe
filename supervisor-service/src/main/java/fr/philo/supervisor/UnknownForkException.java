package fr.philo.supervisor;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** Fourchette qui n'existe pas : on répond 404 au lieu d'une erreur 500. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class UnknownForkException extends RuntimeException {

    public UnknownForkException(int fork) {
        super("Fourchette inconnue : " + fork);
    }
}
