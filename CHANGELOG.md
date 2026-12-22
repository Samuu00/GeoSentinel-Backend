# Changelog

Formato [Keep a Changelog](https://keepachangelog.com/it-IT/1.1.0/), versioni [SemVer](https://semver.org/lang/it/).
Le versioni non sono ancora taggate in git: i numeri raggruppano le milestone del [piano](docs/MASTER_PLAN.md).

## [Non rilasciato]

### Modificato
- Documentazione allineata al codice (22/12): architettura, guida all'API, runbook, sicurezza e piano coprono anche
  percorso A→B, pagamenti, impianti sciistici, funghi, modello di riconoscimento e meteo. Il collegamento dell'app in
  sviluppo è nel runbook.
- Posti dei funghi: un posto privato o nascosto dal gestore è il diario del proprietario e mostra solo i suoi post
  (`/posts`, copertina, `/media/{id}`, `/media/attached`). I post degli altri non si cancellano: tornano nel feed se il
  posto torna pubblico. Nessuna modifica allo schema né al contratto OpenAPI.

### Aggiunto
- Meteo della zona e rischio sui sentieri (M15, migrazione V26, feature `weather/`, worker in Go in `weather-worker/`).
  Rotte pubbliche `no-store`: `getLocalWeather` (`GET /weather?lat&lon`, ora in corso della cella entro 50 km) e
  `getTrailWeatherRisk` (`GET /weather/trails/{trailId}`, oggi e domani, `LOW`/`MEDIUM`/`HIGH` con i motivi); 404 senza
  dati più recenti di 6 ore. Rotte interne del worker (`/internal/weather/targets` e `/snapshot`) protette da
  `X-Service-Token` (`WEATHER_SERVICE_TOKEN`, almeno 32 caratteri; senza, 404) e fuori dal contratto OpenAPI. Dati:
  Open-Meteo.com (CC BY 4.0). Soglie del rischio con una fonte in ADR-0031: vento medio (Beaufort 7 e 8), neve in
  24 ore (DGR Emilia-Romagna 1761/2020), gelo (minima sotto 0 °C, ETCCDI).
- Post dei posti dei funghi: `authorAvatarMediaId` e `authorAvatarUrl` in `SpotPostResponse` (foto profilo
  dell'autore, URL firmato; null se non ne ha una). Campi nullable nuovi, compatibili con i client esistenti; la foto
  profilo per id resta visibile solo al proprietario.
- Modello di riconoscimento dei funghi (M14.4, ADR-0030, migrazioni V25 e `R__mushroom_model_classes.sql`). Rotte
  sotto `/mushroom-models`: `registerMushroomModel` e `activateMushroomModel` (solo ADMIN; il file si carica a mano su
  MinIO, `docs/operations.md`), `getCurrentMushroomModel` (autenticata, `no-store`): URL firmato del file ONNX per 15
  minuti, SHA-256, preparazione della foto, soglia e una scheda per ogni classe con la pericolosità (`TOXIC`,
  `DEADLY` o assente), mai la commestibilità (`danger` assente su una scheda ridotta = non valutata). Le 103 classi fuori dal catalogo
  hanno una scheda ridotta in `mushroom_species` (`in_catalogue = false`), 18 con la pericolosità e la pagina della
  fonte (6 `DEADLY`, 12 `TOXIC`, anche se tossiche solo poco cotte): non compaiono in `/mushrooms/species` né `/season` e un posto non le
  accetta (422). Contratto OpenAPI solo esteso.
- Funghi (M13, migrazione V23 e catalogo ripetibile `R__mushroom_species.sql`, feature `mushroom/`). Rotte:
  - `GET /mushrooms/species` e `/mushrooms/season?date&altitude`: pubbliche, con ETag, catalogo di 11 specie con la
    fonte su ogni riga (ISPRA, L.R. Calabria 30/2001, Ministero della Salute);
  - `/mushroom-spots`: `createMushroomSpot`, `listNearbyMushroomSpots`, `listMyMushroomSpots`, `getMushroomSpot`,
    `changeMushroomSpotVisibility`, `hideMushroomSpot` (gestore del parco), `deleteMushroomSpot`.
  
  Un posto è privato o pubblico; il gestore può nasconderlo. Non si possono creare più di 30 posti al giorno (429,
  anche se nel frattempo se ne cancellano). Un posto che non puoi vedere risponde 404. La cancellazione dell'account
  cancella anche i posti.
- Foto e post dei posti dei funghi (M13.1, migrazione V24): `entityType=MUSHROOM_SPOT` in `/media`, pubblica chi vede
  il posto (diario se privato, feed se pubblico); `GET /mushroom-spots/{id}/posts` con autore e URL firmato;
  `SpotResponse.coverMediaId` e `coverUrl` (nullable). Le foto si cancellano con il posto; rendendolo privato o
  nascosto i link già rilasciati smettono di funzionare. Massimo 50 foto per utente per posto (422
  `media-limit-reached`).
- Impianti sciistici e skipass (M12, migrazione V22, feature `ski/`): `GET /ski-resorts/nearby`, `/{id}` (pubbliche, ETag)
  e `/{id}/availability` (pubblica, `no-store`); `PUT /ski-resorts/{id}/settings` e `/override` con `If-Match`, per il
  gestore dell'impianto o `ADMIN`; `/ski-passes` (`bookSkiPass`, `listMySkiPasses`, `getSkiPass`, `startSkiPassCheckout`,
  `syncSkiPassPayment`, `cancelSkiPass`) con capienza giorno per giorno, pagamento e rimborso come i rifugi. Errore
  `resort-closed` (422). Quattro località calabresi dall'import OSM.
- Scelta tra carta e PayPal (M11.1, migrazione V20): `POST /bookings/{id}/payment/checkout` (`startBookingCheckout`) e
  `paymentMethod` in `BookingResponse`. `createBooking` non chiama più Stripe (niente 503 né 409 `payment-expired` da
  quella rotta) e `syncBookingPayment` non crea più la pagina: `checkoutUrl` è `null` finché non si sceglie.
- Pagamenti online dei rifugi con Stripe in modalità di test (M11, migrazione V19, ADR-0029), spenti di default
  (`PAYMENTS_ENABLED`). Stato `PENDING_PAYMENT`, `POST /bookings/{id}/payment/sync` (`syncBookingPayment`),
  `checkoutUrl`, `paymentExpiresAt` e `paidOnline` in `BookingResponse`, `onlinePayment` in `RefugeResponse`, rimborso
  all'annullamento, errori `payment-unavailable` (503) e `payment-expired` (409).
- Prezzo dei rifugi (M10, migrazione V18): `PATCH /refuges/{id}/price` (`updateRefugePrice`, gestore del rifugio o
  `ADMIN`) imposta il prezzo a persona per notte in centesimi di euro (0–100000, `null` lo toglie). `RefugeResponse`
  ha `pricePerNightCents`, `BookingResponse` ha `totalPriceCents` (prezzo × notti × ospiti, copiato alla
  prenotazione e mai ricalcolato), `GET /refuges/{id}/availability` accetta `guests` (1–20, default 1) e restituisce
  `guests` e `totalPriceCents`. Tutti i campi di prezzo sono `null` per i rifugi senza prezzo.
- `GET /trails/route` (`findRoute`, ADR-0028, che sostituisce la 0027): percorso a piedi tra due punti sui soli sentieri
  del parco, calcolato da GraphHopper (servizio `graphhopper` nel compose, `ROUTING_URL`) sull'estratto OSM della
  Calabria (`tools/routing/build_extract.sh`), evitando i sentieri `CLOSED`. Risposta con `path`, `lengthM` e
  `trailIds`; 422 `no-route` se un punto è a più di 1 km da un sentiero o non c'è collegamento, 503
  `routing-unavailable` se il motore non risponde.

### Corretto
- Profilo `local` su un database vuoto: l'avvio falliva perché i seed si eseguono in ordine di nome e i rifugi avevano un
  gestore non ancora inserito. Gli utenti stanno ora in `R__base_users.sql`, che viene prima.
- Possibile perdita di file (migrazione V21): foto, foto profilo e file di un account si cancellavano da MinIO prima del
  commit, e con un rollback restavano righe senza file. Ora l'oggetto si cancella dopo il commit; se MinIO non risponde
  la cancellazione riesce comunque e `MediaCleanupJob` riprova (tabella `media_object_deletions`).

### Modificato
- `SecurityConfig.java` aveva solo terminatori di riga CR: normalizzato (git mostra tutto il file come cambiato).
- Un numero con decimali in un campo intero del JSON (prezzo, ospiti, posti letto, quota) dà 400 invece di essere
  troncato in silenzio (`spring.jackson.deserialization.accept-float-as-int=false`).
- Mailpit tolto dal compose (23/11/2026): le email (reset della password, 2FA) partono dal server SMTP configurato
  nel `.env`, ad esempio Gmail con `MAIL_SMTP_AUTH` e `MAIL_STARTTLS`.
- Commenti del codice riscritti in italiano e in forma esplicativa: intestazione di ogni file e Javadoc su classi e
  metodi.
- `User.passwordHash` mappato come colonna nullable, coerente con la migrazione V14 (account Google senza password).

### Rimosso
- `CONTRIBUTING.md`, con i suoi riferimenti.
- Lo stack per un server pubblico: il secondo file di compose con il reverse proxy TLS e i backup giornalieri, la sua
  configurazione, il profilo Spring dedicato e il suo test di integrazione. GeoSentinel è un progetto di tesi
  triennale e gira solo in locale; `Dockerfile`, `docker-compose.yml` e CI restano.

### Sicurezza
- Audit della 2FA del 10/11 (ADR-0026, V17). Tre piste confermate e corrette, due respinte (motivi nell'ADR):
  - `POST /users/me/mfa/setup` manda un codice all'email dell'account; `POST /users/me/mfa/enable` richiede
    `emailCode` oltre al TOTP (**cambio incompatibile**: l'app deve chiederlo). Chi ha registrato l'email di un
    altro non può più attivare la 2FA e chiuderlo fuori;
  - `POST /users/me/password` accetta `mfaCode`, obbligatorio con la 2FA attiva (422 `invalid-mfa-code`);
  - il limite dei codici 2FA ha due bucket (login e operazioni in sessione), azzerati anche dal reset della password
    e da quello da ADMIN: chi conosce la password non blocca più il titolare;
  - il collegamento a Google cancella anche i token push dell'account.

### Aggiunto
- Foto profilo (M9, V16): un media con `entityType = USER` ed `entityId` = id dell'utente, caricato con il flusso
  di upload esistente (ogni ruolo, solo per sé stessi: l'id di un altro → 404). Al confirm la nuova sostituisce la
  precedente (riga e oggetto); `UserProfileResponse.avatarMediaId` (nullable) ne dà l'id. La vede solo il
  proprietario; si toglie con `DELETE /media/{id}` e sparisce con la cancellazione dell'account. Valore nuovo `USER`
  negli enum `entityType`: il client va rigenerato. Test in `MediaUploadIT`.
- Verifica in due passaggi con TOTP (M8, ADR-0025, V15), facoltativa per ogni ruolo:
  - rotte `POST /users/me/mfa/setup` (`startMfaSetup`), `/enable` (`enableMfa`, restituisce 10 codici di recupero una
    volta sola), `/disable` (`disableMfa`) e `/recovery-codes` (`regenerateRecoveryCodes`);
  - `mfaCode` facoltativo in `POST /auth/login` e `POST /auth/google`. Con la 2FA attiva e il codice assente la
    risposta è 401 `mfa-required`; con un codice sbagliato o già usato, 401 `invalid-mfa-code` (422 sulle rotte `/mfa`);
  - `UserProfileResponse.mfaEnabled`, slug nuovo `mfa-already-enabled` (409);
  - reset da `ADMIN` (`POST /admin/mfa-resets`, `resetUserMfa`) dopo una verifica d'identità fuori dall'app: chiude
    tutte le sessioni dell'utente e non vale sulla propria 2FA;
  - protezioni:
    - segreto cifrato con AES-256-GCM (`MFA_ENCRYPTION_KEY` obbligatoria, controllata all'avvio);
    - anti-replay sotto lock sull'utente;
    - codici di recupero salvati come SHA-256 e validi una volta;
    - 5 codici sbagliati all'ora per account → 429;
    - email al terzo codice sbagliato del login, all'attivazione, alla disattivazione e al reset da ADMIN.

  Il client va rigenerato. Test: `TotpTest` (vettori dell'RFC 6238), `MfaSecretCipherTest`, `MfaIT` (16 test).
- Email del reset da un SMTP vero (es. Gmail): `MAIL_SMTP_AUTH` e `MAIL_STARTTLS`, spenti di default; con STARTTLS
  acceso è anche obbligatorio (niente credenziali in chiaro se il TLS non parte). Istruzioni in `.env.example`.
- 422 `birth-date-required` su `POST /auth/google` quando manca `birthDate` per un account nuovo (prima era
  `business-rule`, indistinguibile da email non verificata e identità già collegata): l'app chiede la data e ripete.
- Login con Google (ADR-0024, V14): `POST /auth/google` (`loginWithGoogle`) con l'ID token nativo dell'app; 201 per
  un account nuovo (serve `birthDate`), 200 per uno esistente. Solo email verificate da Google; un `HIKER` con la
  stessa email viene collegato (password azzerata, sessioni chiuse), il personale no (409 `account-managed`); 503
  `identity-provider-unavailable` se le chiavi di Google non si scaricano. `UserProfileResponse.hasPassword`. Il client
  va rigenerato. `GoogleIdTokenVerifierTest`, `GoogleLoginIT`.
- Reset della password con codice via email (V13): `POST /auth/password-reset/request` (`requestPasswordReset`,
  sempre 204, anche per un'email sconosciuta; 3 richieste all'ora per email → 429) e `/confirm`
  (`confirmPasswordReset`, 204; 422 `invalid-reset-code` per codice sbagliato, scaduto, già usato o dopo 5 errori).
  Codice di 16 caratteri (Crockford, `XXXXXXXX-XXXXXXXX`), valido 15 minuti, salvato solo come hash BCrypt; la
  conferma chiude tutte le sessioni e non ne apre una nuova. Email spenta di default (`MAIL_ENABLED`), Mailpit nel
  compose per lo sviluppo. Il client va rigenerato. `PasswordResetIT`.
- Rifugi descritti (V11): `RefugeResponse` con `description`, `altitudeM`, `season`, `phone` (facoltativi) e `amenities`
  (sempre presente, elenco fisso `RefugeAmenity` nell'ordine dell'enum, tabella `refuge_amenities`); gli stessi campi,
  facoltativi, in `CreateRefugeRequest`. Il client va rigenerato. Seed: i due rifugi descritti (nuovo Rifugio Cupone).
  `RefugeDetailsIT`.
- Foto dei rifugi: `MediaTargetType.REFUGE`; le carica solo il gestore del rifugio, le vede ogni utente loggato.
  `MediaUploadIT`.
- `GET /hazards/pending` (`findPendingHazards`, solo `PARK_MANAGER`): le segnalazioni `SUBMITTED` di tutti, ovunque
  siano, paginate, dalla più recente (sort solo su `createdAt`). `/hazards/trail/{id}` vede solo quelle entro 100 m da
  un sentiero: una segnalazione dalla mappa lontana dai sentieri non arrivava mai a un gestore. Serve alla scheda
  Gestione dell'app (M8.1). `PendingHazardsIT`.
- `GET /hazards/mine` (`findMyHazards`): le segnalazioni dell'utente corrente in ogni stato, paginate, dalla più
  recente (sort solo su `createdAt`). Serve alla lista "Le mie segnalazioni" dell'app (M4.3).
- `HazardResponse.createdAt` (obbligatorio): data della segnalazione. Il client va rigenerato.
- `GET /hazards/nearby` (`findHazardsNearby`): i pericoli attivi (`VERIFIED`) di tutti gli utenti intorno a un punto,
  dal più vicino (`radius` in metri, default 5000, massimo 50000; `limit` default 30, massimo 50), solo da loggati.
  Usa l'indice GiST su `location::geography` già in V4. Serve a "Pericoli vicino a me" dell'app (M4.4).

### Modificato
- `GET /hazards/trail/{trailId}`: le segnalazioni `SUBMITTED` le vedono solo chi le ha fatte e i `PARK_MANAGER`
  (prima tutti); al massimo 50 risultati, dalla più recente.
- Prenotazioni: check-in al massimo a 365 giorni e al massimo 5 prenotazioni attive per utente, altrimenti 422 (ADR-0021).
- Upload dei media: il POST presigned scrive su `staging/<key>`; il confirm copia l'oggetto sulla chiave finale e lo
  verifica lì. Il contratto per l'app non cambia (si usano i `formFields` restituiti). `minio-init` aggiunge una regola
  di lifecycle che cancella lo staging dopo un giorno: va rilanciato (`docker compose up -d`).

### Sicurezza
- Audit del 05/10, tutte e 7 le piste confermate da un IT e corrette:
  - una refresh concorrente al cambio password o alla cancellazione dell'account sopravviveva alla revoca: ora lock
    sulla riga dell'utente in `changePassword`, `deleteAccount` e `refresh`;
  - la policy POST di MinIO, valida 10 minuti, sostituiva un file già verificato: ora upload su staging;
  - un ciclo SOS raise → cancel mandava una push agli operatori a ogni giro: al massimo 3 ogni 15 minuti (ADR-0021);
  - un account occupava tutti i posti di un rifugio, e un check-in lontanissimo bloccava il rifugio con un
    `generate_series` enorme: tetto per utente, orizzonte di 365 giorni, `statement_timeout = 30s`;
  - un access token revocato tornava valido per 60 s dopo `exp` (tolleranza di `JwtTimestampValidator`): tolleranza a 0;
  - `GET /hazards/trail/{id}` senza `LIMIT` e con le `SUBMITTED` di tutti: vedi sopra.
- Periodo di grazia di 60 secondi sul refresh token appena ruotato, se il successore non è mai stato usato
  (ADR-0019): una risposta di refresh persa per la rete non chiude più la sessione. Migration V10.

## [0.2.0] - 2026-10-01

Backend per l'app mobile Kotlin Multiplatform (milestone M7).

### Aggiunto
- Contratto OpenAPI stabile in `docs/openapi.json`: `operationId` espliciti, campi `required`, snapshot test.
- Profilo utente (`/users/me`), cambio password con nuovi token, cancellazione dell'account con anonimizzazione.
- Età minima di 14 anni in registrazione, senza salvare la data di nascita.
- Notifiche push FCM: registrazione dei dispositivi, SOS agli operatori, aggiornamenti all'escursionista.
- Compressione gzip, ETag e `304` sul catalogo, `GET /bookings/my` paginato.
- Contratti di retry, refresh e upload nella descrizione OpenAPI; `MediaUploadIT` con MinIO reale.
- Documentazione: architettura arc42, ADR, guida all'API, runbook, contribuzione, sicurezza.

### Modificato
- Rate limit configurabile e adatto al CGNAT: 30/min per IP su login, 120 sul refresh, 60 per utente.
- `GET /bookings/my` restituisce una pagina invece di una lista (**incompatibile**: rigenerare il client).
- Ridurre la capacità di un rifugio sotto gli ospiti già confermati risponde 409.
- I job programmati non girano durante i test.

### Sicurezza
- Cancellazione dell'account e cambio password revocano gli access token di tutti i dispositivi.
- Limite per account sui tentativi della password attuale.

## [0.1.0] - 2026-09-28

Prima versione completa del backend (milestone da M0 a M6).

### Aggiunto
- Identità: registrazione, login a tempo costante, JWT con blacklist, refresh token ruotati con reuse
  detection, rate limit su Redis, limite di login per account.
- Sentieri, POI e segnalazioni di pericolo con query PostGIS.
- Rifugi e prenotazioni con lock pessimistico e `Idempotency-Key`.
- Ticket di manutenzione con lock ottimistico (`If-Match`) e cache.
- SOS con squadre di soccorso, notifiche asincrone con recupero, conservazione GDPR a 90 giorni.
- Foto via MinIO con presigned POST policy, verifica del contenuto, quarantena e quota.
- Errori RFC 7807 con slug stabili e `traceId`.
- Migrazioni Flyway da V1 a V7 e seed di sviluppo.
- Docker Compose, Dockerfile multi-stage, CI GitHub Actions con gitleaks, Dependabot.
- Suite di integrazione con Testcontainers, test di concorrenza ripetuti.

[Non rilasciato]: https://github.com/Samuu00/GeoSpatial-Backend/compare/98e781c...HEAD
