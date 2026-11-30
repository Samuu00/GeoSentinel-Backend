// Coordina prenotazioni e pagamenti: prima il commit nel database, poi la chiamata al provider, fuori da ogni
// transazione e senza lock sul rifugio.
package it.unical.geosentinel.refuge.application;

import it.unical.geosentinel.payment.application.PaymentService;
import it.unical.geosentinel.payment.domain.PaymentTarget;
import it.unical.geosentinel.refuge.application.dto.RefugeBookingCommands.BookingCommand;
import it.unical.geosentinel.refuge.application.dto.RefugeBookingCommands.BookingResult;
import it.unical.geosentinel.refuge.application.dto.RefugeBookingCommands.BookingView;
import it.unical.geosentinel.refuge.domain.BookingStatus;
import it.unical.geosentinel.shared.domain.exception.PaymentExpiredException;
import it.unical.geosentinel.shared.domain.exception.PaymentUnavailableException;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Prenotazione, pagamento e annullamento visti dal controller. Non è {@code @Transactional} di proposito: con
 * il lock sul rifugio preso, uno Stripe lento farebbe fallire le altre prenotazioni dello stesso rifugio.
 */
@Service
public class BookingCheckoutService {
    private final RefugeBookingService bookingService;
    private final PaymentService paymentService;

    public BookingCheckoutService(RefugeBookingService bookingService, PaymentService paymentService) {
        this.bookingService = bookingService;
        this.paymentService = paymentService;
    }

    /**
     * Prenota e, se si paga online, apre la pagina di pagamento. Se il provider non risponde la prenotazione
     * resta in attesa e il ritentativo con la stessa chiave riparte da lì.
     *
     * @param userId         utente autenticato
     * @param idempotencyKey chiave del client
     * @param cmd            dati della prenotazione
     * @return la prenotazione, con l'URL di pagamento se serve
     * @throws PaymentUnavailableException se il provider non risponde
     * @throws PaymentExpiredException     se non c'è più tempo per pagare
     */
    public BookingResult book(UUID userId, UUID idempotencyKey, BookingCommand cmd) {
        BookingResult result = bookingService.book(userId, idempotencyKey, cmd);
        if (result.booking().status() != BookingStatus.PENDING_PAYMENT) {
            return result;
        }
        openCheckout(result.booking());
        return new BookingResult(bookingService.getBooking(userId, result.booking().id()), result.created());
    }

    /**
     * Allinea una prenotazione in attesa con il provider, al ritorno dell'app dalla pagina di pagamento. Se la
     * pagina non era ancora stata creata la crea, così si può pagare anche dopo un errore alla prenotazione.
     *
     * @param userId    utente autenticato
     * @param bookingId prenotazione, altrimenti 404 se non è dell'utente
     * @return la prenotazione aggiornata
     */
    public BookingView syncPayment(UUID userId, UUID bookingId) {
        BookingView booking = bookingService.getBooking(userId, bookingId);
        if (booking.status() != BookingStatus.PENDING_PAYMENT) {
            return booking;
        }
        try {
            openCheckout(booking);
            paymentService.sync(PaymentTarget.refugeBooking(bookingId));
        } catch (PaymentExpiredException e) {
            // La prenotazione riletta qui sotto risulta annullata: è la risposta che serve all'app.
        }
        return bookingService.getBooking(userId, bookingId);
    }

    /**
     * Annulla una prenotazione; se era pagata la rimborsa, se era in attesa chiude la pagina di pagamento. Se
     * il provider non risponde la prenotazione resta com'era e la chiusura, già registrata, la finisce il job
     * o un ritentativo.
     *
     * @param userId    utente autenticato
     * @param bookingId prenotazione
     * @throws PaymentUnavailableException se il provider non conferma
     */
    public void cancel(UUID userId, UUID bookingId) {
        bookingService.cancel(userId, bookingId);
        paymentService.settle(PaymentTarget.refugeBooking(bookingId));
        if (bookingService.getBooking(userId, bookingId).status() != BookingStatus.CANCELLED) {
            throw new PaymentUnavailableException("The payment provider has not closed the payment yet", null);
        }
    }

    private void openCheckout(BookingView booking) {
        // Il nome di un rifugio non si modifica: il testo resta identico a ogni ritentativo, come vuole Stripe.
        paymentService.openCheckout(PaymentTarget.refugeBooking(booking.id()),
                "Prenotazione " + bookingService.getRefuge(booking.refugeId()).name());
    }
}
