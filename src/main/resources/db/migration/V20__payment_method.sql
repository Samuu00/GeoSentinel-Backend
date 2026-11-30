-- Scelta tra carta e PayPal (M11.1, ADR-0029): il metodo si sceglie dopo la prenotazione e si può cambiare.
ALTER TABLE payments
    -- NULL finché non si sceglie
    ADD COLUMN method           varchar(10),
    -- Aumenta a ogni scelta o chiusura della sessione: fa parte della chiave di idempotenza verso Stripe
    ADD COLUMN checkout_attempt integer NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_payments_method CHECK (method IN ('CARD', 'PAYPAL'));

-- Fino a V19 si pagava solo con carta.
UPDATE payments SET method = 'CARD' WHERE provider_ref IS NOT NULL;
