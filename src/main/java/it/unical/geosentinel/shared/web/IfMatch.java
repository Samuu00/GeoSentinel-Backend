// Lettura dell'header If-Match, usato da ticket di manutenzione e impianti sciistici per il lock ottimistico.
package it.unical.geosentinel.shared.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Versione inviata dal client con l'header If-Match.
 */
public final class IfMatch {
    private IfMatch() {}

    /**
     * Estrae la versione dall'header If-Match. Accetta la forma standard tra virgolette, il numero senza
     * virgolette e l'ETag debole con il prefisso W/.
     *
     * @param ifMatch valore dell'header
     * @return la versione numerica
     * @throws ResponseStatusException con stato 400 se il valore non contiene un numero
     */
    public static long parseVersion(String ifMatch) {
        String value = ifMatch.trim();
        if (value.startsWith("W/")) {
            value = value.substring(2);
        }
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1);
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "If-Match must contain the resource version, e.g. \"3\"");
        }
    }
}
