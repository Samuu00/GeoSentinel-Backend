// Eccezione di refuge e ski: i posti di un rifugio o di un impianto non bastano per una prenotazione, oppure
// il gestore prova a ridurre la capacità sotto gli ospiti già confermati. La capacità si controlla notte
// per notte; la risposta è un 409 capacity-exceeded.
package it.unical.geosentinel.shared.domain.exception;

import java.util.UUID;

/**
 * Segnala che un'operazione sui posti di un rifugio o di un impianto supererebbe la capacità disponibile.
 * Viene tradotta in 409 {@code capacity-exceeded}.
 */
public class CapacityExceededException extends DomainException {
    /**
     * Costruisce l'errore per una prenotazione che chiede più posti di quelli liberi.
     *
     * @param refugeId  rifugio richiesto
     * @param requested numero di posti richiesti
     * @param available posti liberi nella notte più piena dell'intervallo (un valore negativo viene
     *                  mostrato come zero)
     */
    public CapacityExceededException(UUID refugeId, int requested, int available) {
        super("Cannot book %d beds for refuge '%s'. Only %d beds available in the selected range"
                .formatted(requested, refugeId, Math.max(0, available)));
    }

    /**
     * Costruttore usato dai metodi factory che preparano un messaggio diverso.
     *
     * @param message messaggio già formattato
     */
    private CapacityExceededException(String message) {
        super(message);
    }

    /**
     * Costruisce l'errore per l'aggiornamento della capacità di un rifugio: la nuova capacità non può
     * scendere sotto il numero di ospiti già confermati in una delle notti future.
     *
     * @param refugeId        rifugio da aggiornare
     * @param capacity        capacità richiesta dal gestore
     * @param confirmedGuests ospiti confermati nella notte più piena
     * @return l'eccezione pronta da lanciare
     */
    public static CapacityExceededException belowConfirmedBookings(UUID refugeId, int capacity, int confirmedGuests) {
        return new CapacityExceededException("Cannot set capacity of refuge '%s' to %d: %d guests are already confirmed for one night"
                .formatted(refugeId, capacity, confirmedGuests));
    }

    /**
     * Errore per uno skipass che chiede più posti di quelli liberi.
     *
     * @param resortId  impianto
     * @param requested sciatori richiesti
     * @param available posti liberi nel giorno più pieno
     * @return l'eccezione pronta da lanciare
     */
    public static CapacityExceededException skiPass(UUID resortId, int requested, int available) {
        return new CapacityExceededException("Cannot book %d ski passes for resort '%s'. Only %d available in the selected days"
                .formatted(requested, resortId, Math.max(0, available)));
    }

    /**
     * Errore per una capienza giornaliera sotto gli skipass già venduti in un giorno.
     *
     * @param resortId impianto
     * @param capacity capienza richiesta
     * @param sold     skipass venduti nel giorno più pieno
     * @return l'eccezione pronta da lanciare
     */
    public static CapacityExceededException belowSoldSkiPasses(UUID resortId, int capacity, int sold) {
        return new CapacityExceededException("Cannot set daily capacity of resort '%s' to %d: %d ski passes are already sold for one day"
                .formatted(resortId, capacity, sold));
    }
}
