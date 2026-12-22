# Sicurezza

## Versioni supportate

Solo il ramo `main`. Il progetto non ha ancora versioni rilasciate.

## Modello di sicurezza

| Superficie | Esposizione |
|---|---|
| API REST (`/api/v1`) | Pubblica tramite il client mobile; senza login si leggono solo sentieri, POI, percorso A→B, impianti sciistici, catalogo dei funghi e meteo |
| Rotte interne (`/api/v1/internal`) | Solo il worker meteo, con `X-Service-Token`; senza token configurato rispondono 404 |
| Object storage | Solo URL firmati e a scadenza; bucket privato |
| Database, Redis, GraphHopper | Mai esposti: solo il backend (porte pubblicate solo su `127.0.0.1`) |
| FCM | In uscita; il payload contiene solo tipo evento e id |
| Stripe | In uscita, solo con chiavi di test; i dati della carta non passano né dall'app né dal backend |
| Google (chiavi pubbliche) e server SMTP | In uscita, per il login con Google e le email di sicurezza |
| Open-Meteo | In uscita dal worker: riceve celle di 0,1° intorno ai sentieri, mai la posizione di un utente |

Attori considerati: utente anonimo, utente autenticato malevolo (accesso ai dati altrui, abuso delle API),
attaccante con un token rubato, client che ritenta su rete instabile.

## Controlli

| Area | Controllo |
|---|---|
| Autenticazione | JWT HS256 di 15 minuti validati da Spring Security; refresh token opaco salvato come hash, ruotato, con revoca della famiglia al riuso ([ADR-0003](docs/adr/0003-jwt-resource-server.md), [ADR-0004](docs/adr/0004-refresh-token-opaco.md)) |
| Login con Google | ID token verificato con le chiavi di Google (firma, emittente, destinatario, scadenza), solo email verificate; mai collegato a un account del personale ([ADR-0024](docs/adr/0024-login-google.md)) |
| Verifica in due passaggi | TOTP facoltativo, segreto cifrato con AES-256-GCM, codici validi una volta, 5 errori all'ora, codice via email per attivarla; richiesta a ogni login e al cambio password ([ADR-0025](docs/adr/0025-verifica-in-due-passaggi.md), [ADR-0026](docs/adr/0026-rafforzamento-2fa.md)) |
| Reset della password | Codice via email valido 15 minuti e 5 tentativi, salvato solo come hash; stessa risposta per un'email sconosciuta; chiude tutte le sessioni |
| Revoca | Blacklist del `jti` al logout; revoca di tutti i token di un utente alla cancellazione dell'account e al cambio password ([ADR-0017](docs/adr/0017-revoca-per-utente.md)); se Redis non risponde, il token è rifiutato |
| Password | BCrypt, da 12 caratteri a 72 byte UTF-8; login a tempo costante anche per email inesistenti |
| Abusi | Rate limit per IP (IPv6 per rete /64) e per utente, anche sulle richieste con un token rifiutato; limite su login e password attuale per account e IP più uno largo per account, azzerato dopo un accesso riuscito ([ADR-0005](docs/adr/0005-rate-limit-lua.md)). Tetti per utente: 5 prenotazioni e 5 skipass attivi, 30 posti dei funghi al giorno, 50 foto per posto, 3 push SOS ogni 15 minuti ([ADR-0021](docs/adr/0021-limiti-per-utente-sos-e-prenotazioni.md)) |
| Autorizzazione | Ruoli con `@PreAuthorize`, controlli di proprietà nei service; 404 invece di 403 sulle risorse altrui |
| Input | Bean Validation su ogni DTO, query parametrizzate, whitelist dei campi ordinabili, chiavi degli oggetti generate dal server |
| Pagamenti | Importi calcolati solo dal server, chiavi di idempotenza, stato confermato chiedendolo a Stripe e mai dal ritorno nell'app; una chiave non di test ferma l'avvio ([ADR-0029](docs/adr/0029-pagamenti-online.md)) |
| Rotte interne | Catena di sicurezza separata, token di almeno 32 caratteri confrontato a tempo costante; un JWT non vale; il worker non segue i redirect ([ADR-0031](docs/adr/0031-meteo-e-rischio-sui-sentieri.md)) |
| Modello dei funghi | Registrazione e attivazione solo `ADMIN`; l'app verifica lo SHA-256 del file; la foto da riconoscere non lascia il telefono ([ADR-0030](docs/adr/0030-riconoscimento-dei-funghi.md)) |
| Upload | Tipo e dimensione imposti dallo storage, verifica dei magic bytes, quarantena, quota per utente, download come allegato ([ADR-0015](docs/adr/0015-presigned-post-policy.md)) |
| Dati personali | Minimizzazione (data di nascita mai salvata), nessun dato personale in JWT, push e log; cancellazione con anonimizzazione; posizioni degli SOS anonimizzate dopo 90 giorni; posti dei funghi privati se non li si condivide, con i link alle foto revocati quando tornano privati; la posizione mandata per meteo e percorso non si salva (risposte `no-store`) |
| Trasporto | HTTP in chiaro in locale (vedi i limiti noti); il rate limit usa l'indirizzo della connessione e ignora `X-Forwarded-For` |
| Errori | RFC 7807 senza stack trace né dettagli interni |
| Segreti | Solo da variabili d'ambiente; `.env*` ignorati da git; gitleaks su tutta la storia in CI |
| Dipendenze | Dependabot (Maven, Docker, Compose, Actions; il worker Go usa solo la libreria standard); versioni delle immagini bloccate |

## Verifiche fatte

- Audit del 05/10: 7 piste, tutte confermate e corrette con un test di regressione
  ([esito](docs/security-audit-2026-10.md)).
- Audit della 2FA del 10/11: 3 piste corrette, 2 respinte con motivo ([ADR-0026](docs/adr/0026-rafforzamento-2fa.md)).
- Review manuali su M7, login con Google, 2FA, foto profilo e worker meteo, con le correzioni nel
  [CHANGELOG](CHANGELOG.md) e nel [piano](docs/MASTER_PLAN.md). Quella del percorso A→B non è ancora stata fatta.
- Test di integrazione su accessi incrociati, revoca, rate limit, 2FA, pagamenti, rotte interne, contratto degli
  errori e upload.
- AgentShield sulla configurazione dell'assistente: nessun segreto, permesso o hook a rischio.

Non sono stati fatti penetration test né analisi statica automatica (es. CodeQL, OWASP ZAP).

## Limiti noti

- In sviluppo il traffico è HTTP in chiaro: usare solo dati di prova.
- La registrazione rivela se un'email è già usata (422).
- Sbagliando la password di una vittima da un solo IP si blocca solo quell'IP; per bloccare l'account da ogni
  IP servono più di 100 tentativi all'ora da indirizzi diversi. Con Redis spento il login risponde 429
  (fail-closed, scelta voluta).
- Nessun tetto al numero di token push per utente.
- Le notifiche SOS possono arrivare due volte.
- La verifica in due passaggi è facoltativa anche per il personale. Cambiare `MFA_ENCRYPTION_KEY` rende illeggibili
  quelle già attive (nessuna rotazione prevista).
- Il backend usa le credenziali root di MinIO, e il compose pubblica le porte 8080 e 9000 sulla rete locale perché
  servono al telefono.
