// Coordina skipass e pagamenti: prima il commit nel database, poi la chiamata al provider, fuori da ogni transazione e
// senza lock sull'impianto.
package it.unical.geosentinel.ski.application;

import it.unical.geosentinel.payment.application.PaymentService;
import it.unical.geosentinel.payment.domain.PaymentMethod;
import it.unical.geosentinel.payment.domain.PaymentTarget;
import it.unical.geosentinel.shared.domain.exception.PaymentExpiredException;
import it.unical.geosentinel.shared.domain.exception.PaymentUnavailableException;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiPassView;
import it.unical.geosentinel.ski.domain.SkiPassStatus;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Pagamento e annullamento visti dal controller. Non è {@code @Transactional} di proposito, come
 * {@code BookingCheckoutService}.
 */
@Service
public class SkiPassCheckoutService {
    private final SkiPassService passService;
    private final PaymentService paymentService;

    public SkiPassCheckoutService(SkiPassService passService, PaymentService paymentService) {
        this.passService = passService;
        this.paymentService = paymentService;
    }

    /**
     * Apre la pagina di pagamento con il metodo scelto; su uno skipass non più in attesa restituisce lo stato attuale.
     *
     * @param userId utente autenticato
     * @param passId skipass, altrimenti 404 se non è dell'utente
     * @param method carta o PayPal
     * @return lo skipass, con l'URL di pagamento se è ancora in attesa
     * @throws PaymentUnavailableException se il provider non risponde
     * @throws PaymentExpiredException     se il tempo per pagare è finito
     */
    public SkiPassView startCheckout(UUID userId, UUID passId, PaymentMethod method) {
        SkiPassView pass = passService.get(userId, passId);
        if (pass.status() != SkiPassStatus.PENDING_PAYMENT) {
            return pass;
        }
        // Il nome di un impianto non si modifica: il testo resta identico a ogni ritentativo, come vuole Stripe.
        paymentService.startCheckout(PaymentTarget.skiPass(passId), method, "Skipass " + pass.resortName());
        return passService.get(userId, passId);
    }

    /**
     * Allinea uno skipass in attesa con il provider, al ritorno dell'app dalla pagina di pagamento.
     *
     * @param userId utente autenticato
     * @param passId skipass, altrimenti 404 se non è dell'utente
     * @return lo skipass aggiornato
     */
    public SkiPassView syncPayment(UUID userId, UUID passId) {
        SkiPassView pass = passService.get(userId, passId);
        if (pass.status() != SkiPassStatus.PENDING_PAYMENT) {
            return pass;
        }
        paymentService.sync(PaymentTarget.skiPass(passId));
        return passService.get(userId, passId);
    }

    /**
     * Annulla uno skipass; se era pagato lo rimborsa, se era in attesa chiude la pagina di pagamento. Se il provider non
     * risponde la chiusura, già registrata, la finisce il job o un ritentativo.
     *
     * @param userId utente autenticato
     * @param passId skipass
     * @throws PaymentUnavailableException se il provider non conferma
     */
    public void cancel(UUID userId, UUID passId) {
        passService.cancel(userId, passId);
        paymentService.settle(PaymentTarget.skiPass(passId));
        if (passService.get(userId, passId).status() != SkiPassStatus.CANCELLED) {
            throw new PaymentUnavailableException("The payment provider has not closed the payment yet", null);
        }
    }
}
