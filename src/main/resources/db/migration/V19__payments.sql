-- Pagamenti online (M11, ADR-0029). Una riga per prenotazione pagabile; i dati della carta non passano mai di qui.
-- target_id non ha una FK perché il pagamento può riguardare tabelle diverse (rifugi e, da M12, skipass).
CREATE TABLE payments (
    id           uuid PRIMARY KEY,
    -- NULL dopo la cancellazione dell'account: la riga resta per la contabilità
    user_id      uuid,
    target_type  varchar(20) NOT NULL,
    target_id    uuid        NOT NULL,
    provider     varchar(20) NOT NULL,
    -- id della sessione di Stripe; NULL finché la sessione non è stata creata
    provider_ref varchar(255),
    -- un ritentativo restituisce lo stesso URL
    checkout_url text,
    amount_cents integer     NOT NULL,
    status       varchar(20) NOT NULL,
    expires_at   timestamptz NOT NULL,
    paid_at      timestamptz,
    refunded_at  timestamptz,
    created_at   timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT fk_payments_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT uk_payments_provider_ref UNIQUE (provider_ref),
    CONSTRAINT uk_payments_target UNIQUE (target_type, target_id),
    CONSTRAINT chk_payments_target_type CHECK (target_type IN ('REFUGE_BOOKING', 'SKI_PASS_BOOKING')),
    CONSTRAINT chk_payments_provider CHECK (provider IN ('STRIPE', 'PAYPAL')),
    CONSTRAINT chk_payments_amount CHECK (amount_cents > 0),
    -- CLOSING: annullamento chiesto, sessione da chiudere o pagamento da rimborsare presso il provider
    CONSTRAINT chk_payments_status CHECK (status IN ('PENDING', 'PAID', 'CLOSING', 'EXPIRED', 'REFUNDED')),
    CONSTRAINT chk_payments_checkout CHECK ((provider_ref IS NULL) = (checkout_url IS NULL))
);

CREATE INDEX idx_payments_user ON payments (user_id);
-- PaymentReconciliationJob
CREATE INDEX idx_payments_open ON payments (expires_at) WHERE status IN ('PENDING', 'CLOSING');

ALTER TABLE bookings DROP CONSTRAINT chk_bookings_status;
ALTER TABLE bookings
    ADD CONSTRAINT chk_bookings_status CHECK (status IN ('PENDING_PAYMENT', 'CONFIRMED', 'CANCELLED'));
