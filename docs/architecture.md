# Architettura di GeoSentinel Backend

Segue lo schema [arc42](https://arc42.org), in versione ridotta, con i diagrammi [C4](https://c4model.com)
in Mermaid. Il perché delle scelte sta negli [ADR](adr/README.md). Il contratto dell'API è
[`openapi.json`](openapi.json) e la [guida all'API](api-guide.md) lo spiega.

## 1. Introduzione e obiettivi

GeoSentinel è una piattaforma per la sicurezza dei sentieri di montagna. Il backend serve un solo client,
un'app mobile Kotlin Multiplatform (Android e iOS).

| Funzione | Cosa fa |
|---|---|
| Catalogo | Sentieri (percorso GeoJSON, stato, difficoltà) e punti di interesse, ricerca per raggio e per area; percorso a piedi A→B sui soli sentieri del parco |
| Segnalazioni | Gli escursionisti segnalano pericoli; i gestori del parco le verificano |
| Rifugi | Disponibilità notte per notte, prezzo per notte e prenotazioni senza overbooking |
| Impianti sciistici | Stato indicativo degli impianti e skipass giornalieri, con capienza giorno per giorno |
| Pagamenti | Carta o PayPal con Stripe Checkout in modalità di test, rimborso all'annullamento; spenti di default |
| Funghi | Catalogo delle specie con la fonte e stagione, posti privati o pubblici con foto, distribuzione del modello che riconosce i funghi sul telefono |
| Meteo | Meteo della zona e rischio meteo di oggi e domani su ogni sentiero |
| Manutenzione | Ticket su sentieri, rifugi o segnalazioni, con assegnazione e stati |
| Emergenze | SOS con posizione in tempo reale, invio di una squadra di soccorso, notifiche push agli operatori |
| Media | Foto caricate direttamente sullo storage, verificate e allegate a sentieri, segnalazioni, rifugi, posti dei funghi o al profilo |
| Account | Registrazione con età minima, login con Google, verifica in due passaggi, reset della password via email, profilo con foto, cancellazione con anonimizzazione |

### Obiettivi di qualità

| Priorità | Qualità | Scenario |
|---|---|---|
| 1 | Affidabilità | Un SOS non va mai perso né duplicato, anche con rete instabile e retry del client |
| 2 | Correttezza sotto concorrenza | 50 prenotazioni simultanee su 10 posti: esattamente 10 accettate |
| 3 | Sicurezza | Nessun accesso ai dati altrui, sessioni revocabili su tutti i dispositivi, dati personali minimizzati |
| 4 | Efficienza su rete mobile | Risposte compresse, GET condizionali, contratto di retry esplicito |
| 5 | Manutenibilità | Package per feature, regole di dipendenza esplicite, test di integrazione su infrastruttura reale |

### Stakeholder

| Ruolo | Interesse |
|---|---|
| Escursionista (`HIKER`) | Consultare sentieri e meteo, prenotare rifugi e skipass, segnalare pericoli e posti dei funghi, chiedere soccorso |
| Gestore del parco (`PARK_MANAGER`) | Mantenere catalogo, rifugi, impianti e ticket; nascondere posti dei funghi |
| Operatore di soccorso (`RESCUE_OPERATOR`) | Ricevere e gestire gli SOS, inviare squadre |
| Amministratore (`ADMIN`) | Squadre di soccorso, moderazione, account del personale, reset della 2FA, versioni del modello dei funghi |
| Sviluppatore dell'app | Un contratto API stabile da cui generare il client |

## 2. Vincoli

- Java 21, Spring Boot 4.1 (Spring Framework 7, Security 7, Hibernate 7, Jackson 3): [ADR-0001](adr/0001-spring-boot-4.md).
- PostgreSQL 16 + PostGIS, coordinate WGS 84 (SRID 4326).
- Nessun frontend web: niente CORS né cookie ([ADR-0013](adr/0013-client-unico-kmp.md)).
- GDPR: età minima per registrarsi (14 anni in Italia), minimizzazione, diritto alla cancellazione.
- App Store e Google Play: la cancellazione dell'account deve essere possibile dall'app.
- Progetto di tesi triennale: gira solo in locale, sul PC dello sviluppatore, con Docker Compose.

## 3. Contesto (C4 livello 1)

```mermaid
flowchart LR
    hiker([Escursionista])
    staff([Gestore del parco / Operatore / Admin])
    app[App GeoSentinel<br/>Kotlin Multiplatform]
    be[[GeoSentinel Backend]]
    fcm[Firebase Cloud Messaging<br/>+ APNs]
    google[Google<br/>chiavi degli ID token]
    stripe[Stripe Checkout<br/>modalità di test]
    smtp[Server SMTP]
    worker[Worker meteo<br/>Go]
    meteo[Open-Meteo]
    hiker --> app
    staff --> app
    app -- "REST/JSON, JWT" --> be
    app -- "upload/download firmati" --> be
    be -- "push (solo tipo + id)" --> fcm
    fcm -- notifiche --> app
    app -- "pagina di pagamento nel browser" --> stripe
    be -- "sessioni, esito, rimborsi" --> stripe
    be -- "chiavi pubbliche" --> google
    be -- "codici e avvisi" --> smtp
    worker -- "punti e snapshot, token di servizio" --> be
    worker -- "previsioni" --> meteo
```

L'app parla con il backend in REST/JSON. Le foto viaggiano direttamente tra l'app e l'object storage con
URL firmati dal backend. Le notifiche push passano da FCM, che le inoltra ad APNs per iOS.
Stripe non raggiunge il backend (niente webhook): l'esito di un pagamento lo chiede il backend. Il worker meteo è un
client del backend e non tocca il database. Il modello dei funghi lo addestra il repository `GeoSentinel-ML`: il backend
distribuisce il file, l'inferenza gira sul telefono.

## 4. Strategia della soluzione

| Problema | Soluzione | Dettagli |
|---|---|---|
| Struttura del codice | Esagonale pragmatico, package per feature | [ADR-0002](adr/0002-esagonale-pragmatico.md) |
| Autenticazione | JWT HS256 con resource server di Spring, refresh token opaco ruotato | [ADR-0003](adr/0003-jwt-resource-server.md), [ADR-0004](adr/0004-refresh-token-opaco.md) |
| Overbooking e doppio soccorso | Lock pessimistico sulla riga del rifugio / dell'allerta | [ADR-0014](adr/0014-lock-pessimistico.md) |
| Retry della rete mobile | `Idempotency-Key` con vincolo `UNIQUE` nel database | [ADR-0012](adr/0012-idempotency-key.md) |
| Query spaziali in metri | `geography` + indice GiST sull'espressione | [ADR-0006](adr/0006-geography-gist.md) |
| Foto pesanti | Upload diretto sullo storage con presigned POST policy | [ADR-0015](adr/0015-presigned-post-policy.md) |
| Notifiche affidabili | Evento dopo il commit + recupero con `notified_at` | [ADR-0016](adr/0016-push-fcm-diretto.md) |
| Login con Google | ID token nativo verificato dal backend | [ADR-0024](adr/0024-login-google.md) |
| Secondo fattore | TOTP con segreto cifrato e codici di recupero | [ADR-0025](adr/0025-verifica-in-due-passaggi.md), [ADR-0026](adr/0026-rafforzamento-2fa.md) |
| Percorso A→B | GraphHopper sull'estratto OSM, sentieri chiusi come aree vietate | [ADR-0028](adr/0028-percorso-con-graphhopper.md) |
| Pagamenti | Stripe Checkout, mai una chiamata dentro una transazione, stati con `UPDATE` condizionali | [ADR-0029](adr/0029-pagamenti-online.md) |
| Riconoscimento dei funghi | Modello ONNX sul telefono, versioni servite dal backend | [ADR-0030](adr/0030-riconoscimento-dei-funghi.md) |
| Meteo | Worker in Go che manda uno snapshot ogni ora | [ADR-0031](adr/0031-meteo-e-rischio-sui-sentieri.md) |
| Errori uniformi | RFC 7807 `ProblemDetail` con slug stabili | [guida all'API](api-guide.md#errori) |

## 5. Vista a blocchi (C4 livello 2: container)

```mermaid
flowchart TB
    app[App mobile KMP]
    subgraph server[PC dello sviluppatore, Docker Compose]
        be[Spring Boot<br/>API REST :8080]
        pg[(PostgreSQL 16 + PostGIS<br/>dati di dominio)]
        redis[(Redis 7<br/>blacklist JWT, rate limit, cache)]
        minio[(MinIO<br/>foto e modello dei funghi, bucket privato)]
        gh[GraphHopper<br/>percorsi a piedi]
        worker[Worker meteo<br/>Go, profilo weather]
    end
    fcm[FCM]
    stripe[Stripe]
    meteo[Open-Meteo]
    app -- "HTTP :8080" --> be
    app -- "HTTP :9000 (URL firmati)" --> minio
    be -- JDBC --> pg
    be -- RESP --> redis
    be -- "S3 API (stat, copy, delete, firme)" --> minio
    be -- "HTTP :8989" --> gh
    be -- HTTPS --> fcm
    be -- HTTPS --> stripe
    worker -- "HTTP, X-Service-Token" --> be
    worker -- HTTPS --> meteo
```

L'app raggiunge direttamente il backend sulla 8080 e MinIO sulla 9000 (indirizzi per emulatore e telefono nel
[runbook](operations.md#collegare-lapp-in-sviluppo)).

### Componenti del backend (C4 livello 3)

Ogni feature è un package con quattro strati: `domain` (entità JPA e regole), `application` (service
transazionali, porte), `infrastructure` (repository, adattatori verso Redis, MinIO, FCM, Stripe, GraphHopper, Google e SMTP), `web` (controller, DTO,
mapper).

| Feature | Responsabilità | Dipende da |
|---|---|---|
| `shared` | Entità auditabile, eccezioni, configurazioni, gestione errori, DTO geografici | nessuna |
| `identity` | Utenti, ruoli, JWT, refresh token, login con Google, 2FA, reset della password, rate limit, profilo, cancellazione account | `refuge`, `ski`, `mushroom`, `payment`, `emergency`, `media`, `notification` (pulizia alla cancellazione) |
| `trail` | Sentieri, POI, segnalazioni di pericolo, percorso A→B | nessuna |
| `refuge` | Rifugi, prezzi, disponibilità, prenotazioni | `payment` |
| `ski` | Impianti sciistici, skipass | `payment` |
| `mushroom` | Specie, stagione, posti segnalati, versioni del modello di riconoscimento | `media` |
| `weather` | Celle meteo, rischio sui sentieri, rotte interne del worker | `trail` |
| `payment` | Pagamenti online e rimborsi (Stripe) | nessuna |
| `maintenance` | Ticket di manutenzione | `trail`, `refuge`, `identity` |
| `emergency` | SOS, squadre, notifiche, conservazione dei dati | `identity`, `notification` |
| `media` | Metadati delle foto, storage, verifica del contenuto | `trail`, `refuge`, `mushroom` |
| `notification` | Token dei dispositivi, invio push | nessuna |

Quasi tutte usano anche `identity` per l'utente corrente (`CurrentUser`): nella tabella è indicata solo dove serve un suo
service.

Regole di dipendenza: `domain` non conosce gli altri strati; `web` non usa i repository; una feature usa i
service di un'altra, mai i suoi repository. Le porte esistono solo per i sistemi esterni sostituibili
(`ObjectStorage`, `PushNotifier`, `PaymentProvider`, `RoutingEngine`, `GoogleIdentityVerifier`, `TokenBlacklist`, i limiter su
Redis e i mailer).

### Modello dei dati

Le entità principali hanno chiave UUID e colonne di audit (`created_at/by`, `updated_at/by`); specie, modelli e meteo
usano una chiave naturale (codice, versione, cella o sentiero e giorno). Schema gestito da Flyway (da `V1` a `V26`, ormai
immutabili, più le ripetibili `R__mushroom_species.sql` e `R__mushroom_model_classes.sql`); Hibernate lo valida soltanto
(`ddl-auto=validate`). Le tabelle del meteo si leggono con `JdbcClient`, senza entità.

| Tabella | Contenuto | Note |
|---|---|---|
| `users`, `refresh_tokens` | Account e sessioni | refresh token salvati come hash SHA-256; `deleted_at` per gli account anonimizzati |
| `user_identities`, `password_reset_tokens` | Identità Google, codici di reset | codice salvato solo come hash |
| `user_mfa`, `mfa_recovery_codes` | Verifica in due passaggi | segreto cifrato con AES-256-GCM, codici di recupero come SHA-256 |
| `trails`, `pois` | Catalogo | `path geometry(LineString, 4326)`, `length_m` colonna generata, indici GiST su `::geography` |
| `refuges`, `refuge_amenities`, `bookings` | Rifugi, servizi e prenotazioni | `UNIQUE (user_id, idempotency_key)`; il totale si copia sulla prenotazione |
| `ski_resorts`, `ski_pass_bookings` | Impianti e skipass | lo stato dell'impianto si calcola, non si salva |
| `payments` | Pagamenti di prenotazioni e skipass | `checkout_attempt`; `user_id` a `NULL` alla cancellazione dell'account |
| `hazard_reports` | Segnalazioni | `reporter_id`, mai esposto dall'API |
| `maintenance_tickets` | Ticket | `version` per il lock ottimistico |
| `sos_alerts`, `rescue_teams` | Emergenze | al massimo un'allerta attiva per escursionista (indice unico); `notified_at`, `anonymized_at` |
| `media_files` | Metadati delle foto | l'oggetto sta in MinIO con chiave generata dal server |
| `media_object_deletions` | Oggetti da cancellare da MinIO | scritta nella transazione, svuotata dopo il commit |
| `mushroom_species` | Catalogo e schede ridotte delle classi del modello | la fonte su ogni riga; `in_catalogue` distingue le due |
| `mushroom_spots`, `mushroom_spot_daily_counts` | Posti segnalati e limite giornaliero | |
| `mushroom_models` | Versioni del modello | una sola attiva (indice unico parziale) |
| `weather_cells`, `trail_weather_risks` | Snapshot del meteo | upsert del worker; `computed_at` scritto dal backend |
| `device_tokens` | Token FCM | `UNIQUE (token)` |

## 6. Vista a runtime

### Prenotazione con retry

```mermaid
sequenceDiagram
    participant A as App
    participant S as RefugeBookingService
    participant DB as PostgreSQL
    A->>S: POST /bookings (Idempotency-Key K)
    S->>DB: SELECT ... FOR UPDATE sul rifugio
    S->>DB: prenotazione con chiave K?
    alt esiste già
        S-->>A: 200 + prenotazione esistente
    else nuova
        S->>DB: occupazione massima notte per notte
        S->>DB: INSERT booking
        S-->>A: 201 + Location
    end
```

La chiave si cerca dopo il lock: due retry simultanei si mettono in fila e il secondo trova la riga del primo.

### SOS e notifica agli operatori

```mermaid
sequenceDiagram
    participant A as App escursionista
    participant S as SosService
    participant L as SosNotificationListener
    participant R as SosNotificationRecovery
    participant F as FCM
    A->>S: POST /sos
    S->>S: advisory lock per escursionista, INSERT allerta
    S-->>A: 201
    Note over S,L: dopo il commit, su executor dedicato
    S--)L: SosAlertRaisedEvent (id, posizione, ora)
    L->>F: push agli operatori (solo tipo + alertId)
    alt almeno un dispositivo raggiunto
        L->>L: notified_at = now
    else errore
        R->>L: ogni 30 s riprova le allerte con notified_at NULL
    end
```

### Upload di una foto

1. L'app chiede una policy (`POST /media/upload-requests`): il backend valida tipo, dimensione, quota e
   destinazione, salva la riga `PENDING_UPLOAD` e firma una POST policy.
2. L'app carica il file direttamente su MinIO; MinIO rifiuta file più grandi o con un tipo diverso.
3. L'app chiama `confirm`: il backend legge dimensione e primi byte; se non sono l'immagine dichiarata,
   l'oggetto viene cancellato e il media va in `QUARANTINED`.
4. Un job cancella ogni 15 minuti gli upload mai confermati.

Il file caricato finisce su `staging/<key>`; il confirm lo copia sulla chiave finale e verifica la copia, così la policy
ancora valida non può sostituire un file già controllato.

### Pagamento di una prenotazione

```mermaid
sequenceDiagram
    participant A as App
    participant B as Backend
    participant S as Stripe
    A->>B: POST /bookings
    B-->>A: 201 PENDING_PAYMENT (posti già tenuti)
    A->>B: POST /bookings/{id}/payment/checkout (CARD o PAYPAL)
    B->>B: checkout_attempt + 1, commit
    B->>S: crea la sessione (chiave di idempotenza)
    B-->>A: checkoutUrl
    A->>S: pagamento nel browser di sistema
    S-->>A: ritorno a geosentinel://payments/return
    A->>B: POST /bookings/{id}/payment/sync
    B->>S: esito della sessione?
    B-->>A: CONFIRMED
    Note over B,S: se l'app non torna, il job ogni minuto chiede l'esito
```

Gli skipass seguono lo stesso flusso sotto `/ski-passes`.

### Aggiornamento del meteo

```mermaid
sequenceDiagram
    participant W as Worker Go
    participant B as Backend
    participant O as Open-Meteo
    loop all'avvio e ogni ora
        W->>B: GET /internal/weather/targets
        B-->>W: inizio, metà e fine di ogni sentiero
        W->>O: previsioni per celle di 0,1°, a gruppi di 50
        W->>W: calcolo del rischio (soglie dell'ADR-0031)
        W->>B: PUT /internal/weather/snapshot
    end
```

L'app legge `GET /weather` e `GET /weather/trails/{id}`; oltre 6 ore dall'ultimo snapshot riceve 404.

## 7. Ambienti di esecuzione

| Ambiente | Come | Note |
|---|---|---|
| Sviluppo | `docker compose up -d` (PostGIS, Redis, MinIO, GraphHopper) + app dall'IDE con profilo `local` | seed di prova, Swagger acceso |
| Test | Testcontainers (PostGIS, Redis, MinIO solo per `MediaUploadIT` e `MushroomModelIT`); Stripe e GraphHopper finti | profilo `test`, job programmati spenti |
| CI | GitHub Actions: `verify`, `docker`, `secrets` (gitleaks), `weather-worker` (`go vet`, `go test`) | Dependabot su Maven, Docker (backend e worker), Compose, Actions |

Dettagli operativi nel [runbook](operations.md).

## 8. Concetti trasversali

Ogni errore è `application/problem+json` (RFC 7807) con un `type` stabile, il `traceId` e, se è un errore
di validazione, `errors[]`. Lo stesso formato esce da `GlobalExceptionHandler` e dai filtri di sicurezza.
La sicurezza ha un documento a parte: [SECURITY.md](../SECURITY.md).

Per la concorrenza ci sono tre meccanismi. Rifugi, impianti e SOS usano il lock pessimistico con `lock_timeout = 3s`,
i ticket e le impostazioni degli impianti il lock ottimistico con `If-Match`, mentre l'unicità dell'SOS attivo per escursionista e la quota
dei media passano da un advisory lock. Quando servono due lock, l'ordine è sempre allerta → squadra. I pagamenti
non tengono lock mentre parlano con Stripe: ogni cambio di stato è un `UPDATE` condizionale, prima il pagamento e poi la
prenotazione.

Il tempo arriva da un `Clock` iniettato, e istanti e `timestamptz` sono in UTC. `LocalDate` si usa per
notti, giorni di skipass, ritrovamenti di funghi e giorni del meteo; per sci, funghi e meteo "oggi" è il giorno in
Europe/Rome.

La cache è su Redis e contiene solo DTO, con un serializer JSON tipizzato per ogni cache e `transactionAware`.
Se una cache non è registrata l'avvio fallisce, invece di ripiegare in silenzio sulla serializzazione Java.

Per l'osservabilità c'è Micrometer Tracing (OpenTelemetry): il `traceId` finisce nei log e nelle risposte
d'errore. `/actuator/health` è pubblico ma non dà dettagli.

Nei log e nelle push non compaiono posizioni, note mediche o nomi. Dopo 90 giorni le posizioni degli SOS
vengono arrotondate, e gli account cancellati restano solo in forma anonima.

I lavori programmati:

| Job | Quando | Cosa |
|---|---|---|
| `SosNotificationRecovery` | ogni 30 s | rinvia le notifiche SOS non consegnate |
| `PaymentReconciliationJob` | ogni minuto | chiede a Stripe l'esito dei pagamenti aperti, chiude gli scaduti, completa i rimborsi |
| `MediaCleanupJob` | ogni 15 min | cancella gli upload mai confermati e riprova gli oggetti rimasti da cancellare |
| `RefreshTokenCleanupJob` | 03:30 UTC | cancella le famiglie di refresh token scadute |
| `PasswordResetCleanupJob` | 03:35 UTC | cancella i codici di reset scaduti |
| `SosDataRetentionJob` | 04:00 UTC | anonimizza gli SOS chiusi da più di 90 giorni |

## 9. Decisioni architetturali

Elenco completo in [`adr/README.md`](adr/README.md).

## 10. Requisiti di qualità verificati

| Scenario | Verifica |
|---|---|
| Nessun overbooking | `RefugeBookingConcurrencyIT`: 50 richieste su 10 posti → 10 × 201, 40 × 409, ripetuto 5 volte |
| Una sola squadra per SOS | `SosAssignmentConcurrencyIT`: 10 dispatch → 1 × 200, 9 × 409 |
| Retry senza duplicati | `IdempotencyIT`: 10 retry con la stessa chiave → una riga |
| Lock ottimistico | `MaintenanceOptimisticLockIT`: `If-Match` concorrenti → 200 + 409 |
| Contratto API stabile | `OpenApiContractIT`: snapshot di `openapi.json` |
| Errori uniformi | `ProblemDetailContractIT` |
| Notifiche affidabili | `SosNotificationRecoveryIT`, `SosPushIT` |
| Upload sicuro | `MediaUploadIT` con MinIO reale |
| Capienza degli skipass | `SkiPassIT` |
| Pagamenti coerenti tra retry e concorrenza | `BookingPaymentIT`, `SkiPassPaymentIT` |
| Secondo fattore non aggirabile | `MfaIT` |
| Un solo modello attivo, catalogo invariato | `MushroomModelIT` |
| Rotte interne chiuse, snapshot ripetibile | `WeatherIT`, `ServiceTokenFilterTest`, `go test` |
| Coordinate lon/lat | `TrailSpatialQueryIT` (test di regressione) |

## 11. Rischi e debito tecnico

| Rischio | Impatto | Mitigazione |
|---|---|---|
| Un rifugio molto richiesto serializza tutte le sue prenotazioni (lock sulla riga) | Latenza in picchi | Accettato: volumi bassi |
| Notifiche SOS duplicate (crash tra invio e `notified_at`) | Doppia notifica | L'app tollera i duplicati |
| MinIO da un fork della community (`pgsty`) | Aggiornamenti incerti | Versione bloccata, Dependabot |
| Nessun tetto ai token push per utente | Crescita della tabella | Rate limit generale |
| Percorso A→B provato solo con un motore finto negli IT | Una versione nuova di GraphHopper può rompere l'adattatore | Tag bloccato, prova dal vivo |
| Estratto OSM aggiornato a mano | Percorsi vecchi rispetto ai sentieri | Rifarlo a ogni import ([runbook](operations.md#percorsi-e-dati-osm)) |
| Il riconoscimento di un fungo può sbagliare | Intossicazione | Mai "commestibile", soglia, avviso sulle specie mortali ([ADR-0030](adr/0030-riconoscimento-dei-funghi.md)) |
| Le celle meteo non considerano la quota | Rischio sottostimato in cima | `LOW` non vuol dire "sicuro" ([ADR-0031](adr/0031-meteo-e-rischio-sui-sentieri.md)) |

## 12. Glossario

| Termine | Significato |
|---|---|
| Allerta / SOS | Richiesta di soccorso di un escursionista, con posizione aggiornabile |
| Cella | Riquadro di 0,1° per cui si scarica una sola previsione meteo |
| Dispatch | Invio di una squadra di soccorso su un'allerta |
| Famiglia di refresh token | Catena di refresh token nata da un login; il riuso di un token vecchio revoca l'intera famiglia |
| Idempotency-Key | UUID generato dal client per un'azione; i retry con la stessa chiave non creano duplicati |
| POST policy | Documento firmato che permette al client un solo upload, con tipo e dimensione vincolati |
| Quarantena | Stato di una foto il cui contenuto non corrisponde al tipo dichiarato |
| Scheda ridotta | Riga di una specie riconosciuta dal modello ma fuori dal catalogo; senza `danger` la pericolosità non è valutata |
| Slug | Parte finale del `type` di un errore RFC 7807, stabile e usata dal client |
