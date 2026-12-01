// Eccezione della feature ski: in uno dei giorni richiesti l'impianto non risulta aperto. Diventa 422 resort-closed.
package it.unical.geosentinel.shared.domain.exception;

import java.time.LocalDate;

/**
 * L'impianto è chiuso, o il suo stato non si conosce, in un giorno dello skipass.
 */
public class ResortClosedException extends DomainException {
    /** @param day primo giorno in cui non risulta aperto */
    public ResortClosedException(LocalDate day) {
        super("The resort is not open on " + day);
    }
}
