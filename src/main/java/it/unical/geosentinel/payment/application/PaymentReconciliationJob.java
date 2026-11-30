// Job che allinea con il provider i pagamenti in attesa o in chiusura: conferma quelli pagati senza che l'app
// sia tornata, fa scadere quelli vecchi e porta a termine rimborsi e chiusure rimasti a metà.
package it.unical.geosentinel.payment.application;

import it.unical.geosentinel.shared.domain.exception.PaymentUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Riconciliazione periodica. Con più istanze il job gira su ognuna: i cambi di stato sono condizionali e le
 * operazioni verso il provider idempotenti, quindi non si ripetono.
 */
@Component
public class PaymentReconciliationJob {
    private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationJob.class);
    /** Pagamenti trattati a ogni giro. */
    // ponytail: 50 pagamenti che falliscono sempre bloccherebbero gli altri; servirebbe un contatore di tentativi.
    private static final int BATCH_SIZE = 50;

    private final PaymentService paymentService;

    public PaymentReconciliationJob(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    /**
     * Ogni minuto, anche con i pagamenti spenti: quelli già aperti vanno chiusi lo stesso, altrimenti i posti
     * resterebbero occupati e i rimborsi a metà. Un errore su un pagamento non ferma gli altri; se il provider è giù si riprova al giro
     * dopo.
     */
    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT30S")
    public void reconcileOpenPayments() {
        for (UUID id : paymentService.openPaymentIds(BATCH_SIZE)) {
            try {
                paymentService.reconcile(id);
            } catch (PaymentUnavailableException e) {
                log.warn("Payment provider unavailable, reconciliation postponed");
                return;
            } catch (RuntimeException e) {
                log.error("Payment {} cannot be reconciled", id, e);
            }
        }
    }
}
