# ADR-0029: Pagamenti online con Stripe Checkout

- **Stato:** Accettato
- **Data:** 2026-11-30 (scelta tra carta e PayPal aggiunta lo stesso giorno, M11.1)

## Contesto

Chi prenota un rifugio con un prezzo (e da M12 uno skipass) paga con carta dall'app. Il progetto è una tesi e gira in
locale: solo modalità di test e nessun webhook, perché Stripe non raggiunge il backend.

## Decisione

- **Stripe Checkout** aperto nel browser di sistema: i dati della carta non passano né dall'app né dal backend. Porta
  `PaymentProvider`, adattatore `StripePaymentProvider` con `RestClient` (poche chiamate, niente SDK), versione
  dell'API fissata. Una chiave non di test ferma l'avvio, anche a pagamenti spenti.
- **Nessuna chiamata a Stripe dentro una transazione.** Uno Stripe lento terrebbe il lock sul rifugio e le connessioni
  del pool, che servono anche agli SOS. `book` salva e fa commit, poi si crea la sessione, poi un `UPDATE`
  condizionale la registra. `PaymentService` rifiuta di chiamare il provider dentro una transazione. Non si usa
  `@Transactional(NEVER)`: apre un ambito di sincronizzazione e le riletture darebbero l'entità vecchia in cache (bug
  trovato con `concurrentRetriesShareOneCheckout`: un ritentativo chiudeva la sessione buona).
- **Cambi di stato solo con `UPDATE` condizionali** (`PENDING`, `PAID`, `CLOSING`, `EXPIRED`, `REFUNDED`); chi vince
  pubblica l'evento nella stessa transazione. Ordine fisso: prima il pagamento, poi la prenotazione.
- **Annullamento:** il pagamento passa a `CLOSING`, poi si chiude la sessione o si rimborsa, poi la prenotazione si
  annulla. Con Stripe giù: 503, prenotazione com'era, e il job (ogni minuto) completa. La cancellazione dell'account
  non aspetta Stripe: prenotazioni annullate subito, rimborsi dal job, `payments.user_id` a `NULL`.
- **Conferma senza webhook:** `POST /bookings/{id}/payment/sync` al ritorno nell'app, più il job. Il ritorno
  (`geosentinel://payments/return`, schema accettato da Stripe) non conferma niente, quindi non serve una rotta
  pubblica di ritorno.
- **Posti tenuti:** `PENDING_PAYMENT` conta nella capacità e nel limite per utente. Scadenza a 35 minuti, fatta
  rispettare da noi; la sessione di Stripe scade 31 minuti dopo, perché Stripe ne vuole almeno 30 dalla creazione (il
  minuto in più copre la differenza tra gli orologi): il metodo si può scegliere fino all'ultimo.
- **Carta o PayPal (M11.1):** PayPal è un metodo di Stripe Checkout, non un secondo adattatore. La prenotazione non chiama
  Stripe: la sessione nasce quando si sceglie il metodo (`startBookingCheckout`), con un solo metodo dentro. Cambiando
  metodo si chiude prima la sessione vecchia; se risulta pagata si conferma e non se ne apre un'altra.
- **Tentativi:** ogni scelta aumenta `checkout_attempt`, registrato **prima** di chiamare Stripe, e la chiave di
  idempotenza lo contiene: la stessa chiave non porta mai due metodi diversi (Stripe risponderebbe 400). La sessione si
  salva solo se il tentativo è ancora quello; chi perde chiude la propria, che nessuno ha visto. Una sessione chiusa si
  toglie subito (tentativo + 1), così né un errore di Stripe né un ritardo fanno riavere un URL morto.
- **Sessione scaduta prima della nostra scadenza:** è stata chiusa per cambiare metodo; sync e job la tolgono senza
  annullare la prenotazione.
- **Chiavi di idempotenza** diverse: `checkout-<id>-<tentativo>` e `refund-<id>`.
- **Sotto 0,50 €** (minimo di Stripe) si paga in rifugio.

## Alternative scartate

- **Rimborso nella transazione dell'annullamento:** un rollback successivo lascerebbe i soldi resi e la prenotazione
  valida, e terrebbe una connessione per tutta la chiamata.
- **SDK di Stripe nell'app:** i dati della carta passerebbero dall'app.
- **Webhook:** si aggiunge se il backend diventerà raggiungibile.

## Conseguenze

- La pagina di PayPal nella sandbox è simulata da Stripe; per PayPal vero bisogna attivare l'account.
- Una sessione completata ma non incassata blocca il cambio di metodo (503) finché Stripe non decide.
- Un pagamento di cui l'app non chiede l'esito si conferma entro circa un minuto.
- Un `500` di Stripe salvato con una chiave di idempotenza si ripete: la prenotazione scade e se ne fa un'altra.
- Rimborso sempre totale. Un rimborso che fallisce più tardi su Stripe non si rileva.
