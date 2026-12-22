# Runbook

Configurazione, avvio e controlli del backend in locale. L'architettura è in
[architecture.md](architecture.md).

## Requisiti

| Componente | Versione |
|---|---|
| JDK | 21 (`JAVA_HOME`; Maven usa il wrapper `./mvnw`) |
| Docker + Compose | Docker 29, Compose v2+ |
| PostgreSQL + PostGIS | `postgis/postgis:16-3.4-alpine` |
| Redis | `redis:7.2-alpine` |
| MinIO | `pgsty/minio` (fork della community, tag `RELEASE` bloccato) |
| GraphHopper | `israelhikingmap/graphhopper:10.2`, con l'estratto OSM ([sotto](#percorsi-e-dati-osm)) |
| Go | 1.27, solo per lanciare il worker meteo fuori dal compose |

## Configurazione

Le variabili arrivano dal `.env` (importato da Spring con `spring.config.import` e letto anche da Docker
Compose) o dall'ambiente del container. Modello completo in [`.env.example`](../.env.example).

| Variabile | Obbligatoria | Default | Uso |
|---|---|---|---|
| `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | sì |  | Database (le legge anche l'immagine Postgres) |
| `DB_HOST`, `DB_PORT` | no | `localhost`, `5432` | Indirizzo del database |
| `REDIS_PASSWORD` | sì con il compose | vuota | Redis con `--requirepass` |
| `REDIS_HOST`, `REDIS_PORT` | no | `localhost`, `6379` | Indirizzo di Redis |
| `JWT_SECRET` | sì |  | Firma HS256, almeno 32 byte (l'avvio fallisce se più corto) |
| `MFA_ENCRYPTION_KEY` | sì |  | Cifra i segreti della 2FA: 32 byte in base64 (`openssl rand -base64 32`). Senza, l'avvio fallisce; cambiarla rende illeggibili le 2FA già attive |
| `GOOGLE_CLIENT_IDS` | per il login con Google | vuota | Client ID dell'app, separati da virgola; vuota = ogni token Google rifiutato |
| `MINIO_ROOT_USER`, `MINIO_ROOT_PASSWORD` | sì |  | Credenziali MinIO (le legge anche l'immagine) |
| `MINIO_BUCKET` | no | `geosentinel-media` | Bucket privato delle foto |
| `MINIO_ENDPOINT` | no | `http://localhost:9000` | Indirizzo di MinIO visto dal backend |
| `MINIO_PUBLIC_ENDPOINT` | no | `http://localhost:9000` | Indirizzo di MinIO visto dal telefono o dall'emulatore, entra nella firma degli URL |
| `PUSH_ENABLED` | no | `false` | Accende FCM; altrimenti le push vanno solo nel log |
| `GOOGLE_APPLICATION_CREDENTIALS` | se `PUSH_ENABLED` |  | Percorso del JSON dell'account di servizio Firebase |
| `ROUTING_URL` | no | `http://localhost:8989` | Indirizzo di GraphHopper |
| `PAYMENTS_ENABLED` | no | `false` | Accende i pagamenti online; spenti, si paga sul posto |
| `STRIPE_SECRET_KEY` | se `PAYMENTS_ENABLED` |  | Solo chiavi di test (`sk_test_` o `rk_test_`): con una vera l'avvio si ferma |
| `WEATHER_SERVICE_TOKEN` | per il meteo |  | Token tra worker meteo e backend, almeno 32 caratteri (`openssl rand -hex 24`); vuoto = rotte interne spente (404) |
| `WEATHER_BACKEND_URL` | no | `http://host.docker.internal:8080` | Indirizzo del backend visto dal worker nel compose (`http://backend:8080` se anche il backend è nel compose) |
| `MAIL_ENABLED` | no | `false` (`true` nel profilo `local`) | Invio delle email; spento, resta solo un log |
| `SERVER_PORT`, `MINIO_CONSOLE_PORT` | no | `8080`, `9001` | Porte pubblicate dal compose (backend in container, console MinIO) |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USER`, `MAIL_PASSWORD`, `MAIL_FROM`, `MAIL_SMTP_AUTH`, `MAIL_STARTTLS` | per inviare le email |  | Server SMTP delle email (reset della password, 2FA), ad esempio Gmail con una password per le app; il compose non ha un server di posta |

Parametri applicativi principali (`application.properties`):

| Proprietà | Valore | Significato |
|---|---|---|
| `geosentinel.jwt.access-ttl` | `15m` | Durata dell'access token |
| `geosentinel.jwt.refresh-ttl` | `7d` | Durata di un refresh token |
| `geosentinel.jwt.session-max-ttl` | `30d` | Durata massima di una sessione |
| `geosentinel.jwt.refresh-reuse-grace` | `60s` | Per quanto un refresh token appena ruotato resta accettato se il successore non è mai stato usato (ADR-0019) |
| `geosentinel.rate-limit.login-per-minute` | `30` | Per IP su login, registrazione, logout |
| `geosentinel.rate-limit.refresh-per-minute` | `120` | Per IP sul refresh |
| `geosentinel.rate-limit.general-per-minute` | `60` | Per utente (o IP) sul resto |
| `geosentinel.password-reset.ttl`, `.max-attempts` | `15m`, `5` | Validità e tentativi del codice di reset |
| `geosentinel.registration.min-age` | `14` | Età minima per registrarsi |
| `geosentinel.scheduling.enabled` | `true` | Job programmati (spenti solo nei test) |
| `spring.data.web.pageable.max-page-size` | `100` | Pagina massima |

### Profili

| Profilo | Uso | Differenze |
|---|---|---|
| (nessuno) | Base | Swagger spento |
| `local` | Sviluppo | Seed di prova (`db/seed`), Swagger acceso, log SQL |
| `test` | Test di integrazione | Segreti finti, job programmati spenti |

## Avvio e arresto

```bash
cp .env.example .env                                        # solo la prima volta, poi mettere valori propri
bash tools/routing/build_extract.sh                         # solo la prima volta: mappa per GraphHopper
docker compose up -d                                        # PostGIS, Redis, MinIO + bucket, GraphHopper
./mvnw spring-boot:run -Dspring-boot.run.profiles=local     # backend
docker compose --profile app up -d --build                  # oppure backend in container
docker compose down                                         # ferma (i volumi restano)
```

All'avvio Flyway applica le migrazioni mancanti e Hibernate valida lo schema: se qualcosa non torna,
l'applicazione non parte. L'arresto è graceful (20 s per finire le richieste in corso).

Il profilo `local` carica i dati di prova e accende Swagger su `/swagger-ui.html`. Utenti di prova (password
`Password123!`): `admin@`, `manager@`, `rescuer@`, `hiker@`, `hiker2@geosentinel.dev`.

### Collegare l'app in sviluppo

L'app deve raggiungere sia l'API sia MinIO. Gli URL dei file sono firmati con `MINIO_PUBLIC_ENDPOINT` e la firma include
l'host, quindi nel `.env` va l'indirizzo del PC così come lo vede il dispositivo:

| Dispositivo | URL dell'API | `MINIO_PUBLIC_ENDPOINT` |
|---|---|---|
| Emulatore Android | `http://10.0.2.2:8080` | `http://10.0.2.2:9000` |
| Simulatore iOS | `http://localhost:8080` | `http://localhost:9000` |
| Telefono vero (stessa Wi-Fi) | `http://<IP del PC>:8080` | `http://<IP del PC>:9000` |

Per un telefono vero aprire le porte 8080 e 9000 nel firewall di Windows. HTTP in chiaro solo in sviluppo.

## Salute e osservabilità

`GET /actuator/health` risponde `{"status":"UP"}`. È pubblico, non mostra dettagli e lo usano gli
healthcheck di Docker.

Ogni riga di log ha il `traceId` di Micrometer Tracing, e lo stesso `traceId` compare nelle risposte
d'errore: partendo dall'errore che vede l'utente si risale alla riga di log.

Quando qualcosa non torna conviene guardare queste chiavi su Redis:

| Prefisso | Contenuto | TTL |
|---|---|---|
| `bl:jti:<jti>` | Access token revocato (logout) | fino alla scadenza del token |
| `bl:user:<id>` | Token dell'utente revocati fino a quel secondo | 15 min |
| `rl:auth:`, `rl:refresh:`, `rl:` | Bucket del rate limit | gestito dallo script |
| `rl:login:<sha256(email)>`, `rl:login:<sha256(email)>:<ip>` | Tentativi di login per account e per account e IP | gestito dallo script |
| `rl:mfa:<id>`, `rl:mfa-session:<id>` | Codici della 2FA, al login e in sessione | gestito dallo script |
| `rl:pwreset:` | Richieste di reset della password per account | gestito dallo script |
| `rl:bad-token:ip:` | Richieste con un token rifiutato | gestito dallo script |
| `gs:cache:trails::<id>`, `gs:cache:maintenance-by-trail::<id>` | Cache dei DTO | 10 min (sentieri), 5 min (ticket) |

## Percorsi e dati OSM

GraphHopper calcola `GET /trails/route` su un estratto OpenStreetMap della Calabria, che non è in git. Si prepara con
Docker e Git Bash:

```bash
bash tools/routing/build_extract.sh          # scarica l'estratto di Geofabrik se manca e ritaglia la Calabria
docker compose up -d graphhopper             # al primo avvio costruisce il grafo (un paio di minuti)
```

Per aggiornare la mappa si rilancia lo script (cancellando prima `tools/osm-import/.cache/sud.osm.pbf`, altrimenti lo
riusa) e si ricostruisce il grafo:
`docker compose rm -sf graphhopper && docker volume rm geosentinel_graphhopper_data && docker compose up -d graphhopper`.

Sentieri, POI, rifugi e impianti veri del profilo `local` vengono dallo stesso estratto:
`bash tools/osm-import/import_calabria.sh` (stack acceso) riscrive `db/seed/R__calabria_osm.sql`, che Flyway applica al
prossimo avvio. Dopo un import conviene rifare anche l'estratto dei percorsi.

## Pagamenti di prova (M11, ADR-0029)

Nel `.env`: `PAYMENTS_ENABLED=true` e `STRIPE_SECRET_KEY` di una sandbox
(<https://dashboard.stripe.com/apikeys>). Non servono webhook: l'esito lo chiedono l'app e `PaymentReconciliationJob`.
Sulla pagina di Stripe si usano le carte di prova (es. `4242 4242 4242 4242`); PayPal è simulato. Un importo sotto 0,50 €
si paga sul posto. Spegnere i pagamenti non lascia sospesi: il job continua a chiudere quelli già aperti, purché la
chiave resti nel `.env`.

## Modello di riconoscimento dei funghi (M14.4)

Il modello lo addestra `../GeoSentinel-ML` (file in `models/`, fuori da git); il backend non lo esegue, lo
distribuisce all'app. Una versione nuova si pubblica in tre passi.

1. **Caricamento su MinIO** (con il container `minio-init`, che ha già le credenziali del `.env`; da Git Bash,
   provato il 09/12: `MSYS_NO_PATHCONV=1` e `pwd -W` evitano che i path diventino `C:/Program Files/Git/...`):
   ```bash
   V=2026-12-08.1
   MSYS_NO_PATHCONV=1 docker compose run --rm -v "$(pwd -W)/../GeoSentinel-ML/models:/models:ro" \
     --entrypoint /bin/sh minio-init -c "
     mc alias set local http://minio:9000 \"\$MINIO_ROOT_USER\" \"\$MINIO_ROOT_PASSWORD\" &&
     mc cp /models/mushrooms-$V.onnx /models/labels.json local/\$MINIO_BUCKET/mushroom-models/$V/"
   ```
   Il nome del file deve essere `mushrooms-<versione>.onnx` e `labels.json` deve avere la stessa `version`.
2. **Registrazione** (token di un ADMIN): `POST /api/v1/mushroom-models` con `{"version":"<versione>"}`. Il
   backend controlla `labels.json` (ogni classe deve avere una riga in `mushroom_species`: catalogo o scheda ridotta
   in `R__mushroom_model_classes.sql`), calcola lo SHA-256 e salva la versione non attiva. 422 con i codici mancanti,
   409 se la versione esiste già.
3. **Attivazione**: `PUT /api/v1/mushroom-models/<versione>/active`. L'app la scarica alla prossima
   `GET /api/v1/mushroom-models/current`. Per tornare indietro si riattiva la versione precedente.

Una classe nuova senza riga in `mushroom_species` blocca la registrazione: va aggiunta prima a
`R__mushroom_model_classes.sql`, con nome scientifico e fonte (pericolosità solo con una fonte, mai `EDIBLE`).
I file su MinIO non si cancellano mai: una versione registrata resta scaricabile per il rollback.

## Worker meteo (M15, ADR-0031)

Il worker in `weather-worker/` gira a parte, nel profilo `weather` del compose, e parla solo con il backend e con
Open-Meteo. Serve `WEATHER_SERVICE_TOKEN` nel `.env`, uguale per entrambi.

```bash
docker compose --profile weather up -d --build weather-worker   # nel compose
docker compose logs -f weather-worker                           # "Meteo aggiornato celle=... sentieri=..."
cd weather-worker && BACKEND_URL=http://localhost:18080 WEATHER_SERVICE_TOKEN=... go run .   # fuori dal compose
```

- Un ciclo all'avvio e poi ogni ora; dopo un errore riprova tra 30 s, poi raddoppia l'attesa a ogni errore di fila (fino a un'ora). Senza token il container esce e, con
  `restart: on-failure:3`, si ferma dopo tre tentativi.
- I dati valgono 6 ore: se il worker è fermo da più tempo, l'app non mostra il meteo (404) invece di uno vecchio.
- Il backend sulla 8080 del PC: il default `host.docker.internal:8080` va cambiato se il backend gira su un'altra
  porta, altrimenti il token arriva a chi occupa la 8080.
- Limiti di Open-Meteo (gratis, non commerciale): 600 chiamate al minuto, 5.000 l'ora, 10.000 al giorno. Il 15/12 le
  celle erano 103 (circa 2.500 chiamate al giorno nel caso peggiore).

## Lavori programmati

| Job | Frequenza | Effetto | Se fallisce |
|---|---|---|---|
| `SosNotificationRecovery` | ogni 30 s | Rinvia le notifiche SOS con `notified_at` NULL da oltre 60 s | Riprova al giro successivo |
| `PaymentReconciliationJob` | ogni minuto | Chiede a Stripe l'esito dei pagamenti aperti, chiude gli scaduti, completa i rimborsi | Riprova al giro successivo; intanto i posti restano occupati |
| `MediaCleanupJob` | ogni 15 min | Cancella gli upload non confermati (TTL + 1 h) e riprova gli oggetti in `media_object_deletions` | Riprova al giro successivo |
| `RefreshTokenCleanupJob` | 03:30 UTC | Cancella le famiglie di refresh token scadute | Nessun effetto per l'utente |
| `PasswordResetCleanupJob` | 03:35 UTC | Cancella i codici di reset scaduti | Nessun effetto per l'utente |
| `SosDataRetentionJob` | 04:00 UTC | Anonimizza gli SOS chiusi da più di 90 giorni | Riprova la notte dopo |

## Problemi noti

| Sintomo | Causa | Rimedio |
|---|---|---|
| Postgres non parte o l'app si collega al database sbagliato | Porta 5432 già usata (es. PostgreSQL di Windows) | `DB_PORT=5433` nel `.env` (la leggono compose e app) |
| `Port 8080 was already in use` | Un'altra applicazione sulla 8080 | `--server.port=18080` |
| `package`/`verify` falliscono su Windows | Il jar è in uso da un'istanza accesa | Fermare l'istanza |
| Login e rate limit falliscono, `WRONGPASS` nei log | `REDIS_PASSWORD` diversa da quella del container | Allineare il `.env` e ricreare Redis |
| L'app non parte: `Validate failed: Migrations have failed validation` | Una migrazione già applicata è stata modificata | Le migrazioni da `V1` a `V26` non si toccano: ripristinare il file e scrivere una `V27` (le `R__*` si possono modificare) |
| Upload dal telefono → 403 `SignatureDoesNotMatch` | `MINIO_PUBLIC_ENDPOINT` diverso dall'indirizzo usato dal dispositivo | Impostarlo come in [Collegare l'app](#collegare-lapp-in-sviluppo) e riavviare |
| Upload → 400 `EmptyRequestBody` | Il client manda il multipart chunked | Inviare con `Content-Length` |
| Con `PUSH_ENABLED=true` l'avvio fallisce | File delle credenziali assente o illeggibile | Controllare `GOOGLE_APPLICATION_CREDENTIALS` |
| L'app non parte per `MFA_ENCRYPTION_KEY`, `STRIPE_SECRET_KEY` o `WEATHER_SERVICE_TOKEN` | Chiave assente o non valida, chiave Stripe non di test, token più corto di 32 caratteri | Correggere il `.env` |
| Il percorso A→B risponde 503 `routing-unavailable` | GraphHopper spento, estratto mancante o grafo ancora in costruzione | `docker compose logs graphhopper`; preparare [l'estratto](#percorsi-e-dati-osm) |
| Nessun meteo nell'app (404) | Worker spento, token diverso o dati più vecchi di 6 ore | `docker compose logs weather-worker` |
| Il riconoscimento dei funghi non scarica il modello (404) | Nessuna versione attiva | [Registrarla e attivarla](#modello-di-riconoscimento-dei-funghi-m144) |
| Email non arrivate | `MAIL_*` assenti: l'invio va in timeout dopo 5 s | Configurare un SMTP nel `.env` |
| Il backend in container non ha le ultime rotte | Immagine vecchia | `docker compose --profile app up -d --build` |
| Le notifiche SOS non arrivano | Nessun dispositivo di un operatore registrato | Warning `No rescue operator device registered` nel log; registrare l'app di un operatore |
