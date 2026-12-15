# Runbook

Configurazione, avvio e controlli del backend in locale. L'architettura è in
[architecture.md](architecture.md), l'avvio rapido nel [README](../README.md).

## Requisiti

| Componente | Versione |
|---|---|
| JDK | 21 (`JAVA_HOME`; Maven usa il wrapper `./mvnw`) |
| Docker + Compose | Docker 29, Compose v2+ |
| PostgreSQL + PostGIS | `postgis/postgis:16-3.4-alpine` |
| Redis | `redis:7.2-alpine` |
| MinIO | `pgsty/minio` (fork della community, tag `RELEASE` bloccato) |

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
| `MINIO_ROOT_USER`, `MINIO_ROOT_PASSWORD` | sì |  | Credenziali MinIO (le legge anche l'immagine) |
| `MINIO_BUCKET` | no | `geosentinel-media` | Bucket privato delle foto |
| `MINIO_ENDPOINT` | no | `http://localhost:9000` | Indirizzo di MinIO visto dal backend |
| `MINIO_PUBLIC_ENDPOINT` | no | `http://localhost:9000` | Indirizzo di MinIO visto dal telefono o dall'emulatore, entra nella firma degli URL |
| `PUSH_ENABLED` | no | `false` | Accende FCM; altrimenti le push vanno solo nel log |
| `GOOGLE_APPLICATION_CREDENTIALS` | se `PUSH_ENABLED` |  | Percorso del JSON dell'account di servizio Firebase |
| `WEATHER_SERVICE_TOKEN` | per il meteo |  | Token tra worker meteo e backend, almeno 32 caratteri (`openssl rand -hex 24`); vuoto = rotte interne spente (404) |
| `WEATHER_BACKEND_URL` | no | `http://host.docker.internal:8080` | Indirizzo del backend visto dal worker nel compose (`http://backend:8080` se anche il backend è nel compose) |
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
docker compose up -d                                        # PostGIS, Redis, MinIO + bucket
./mvnw spring-boot:run -Dspring-boot.run.profiles=local     # backend
docker compose --profile app up -d --build                  # oppure backend in container
docker compose down                                         # ferma (i volumi restano)
```

All'avvio Flyway applica le migrazioni mancanti e Hibernate valida lo schema: se qualcosa non torna,
l'applicazione non parte. L'arresto è graceful (20 s per finire le richieste in corso).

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
| `rl:login:<sha256(email)>` | Tentativi di login per account | gestito dallo script |
| `gs:cache:trails::<id>`, `gs:cache:maintenance-by-trail::<id>` | Cache dei DTO | 10 min (sentieri), 5 min (ticket) |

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
| `MediaCleanupJob` | ogni 15 min | Cancella riga e oggetto degli upload non confermati (TTL + 1 h) | Riprova al giro successivo |
| `RefreshTokenCleanupJob` | 03:30 UTC | Cancella le famiglie di refresh token scadute | Nessun effetto per l'utente |
| `SosDataRetentionJob` | 04:00 UTC | Anonimizza gli SOS chiusi da più di 90 giorni | Riprova la notte dopo |

## Problemi noti

| Sintomo | Causa | Rimedio |
|---|---|---|
| Postgres non parte o l'app si collega al database sbagliato | Porta 5432 già usata (es. PostgreSQL di Windows) | `DB_PORT=5433` nel `.env` (la leggono compose e app) |
| `Port 8080 was already in use` | Un'altra applicazione sulla 8080 | `--server.port=18080` |
| `package`/`verify` falliscono su Windows | Il jar è in uso da un'istanza accesa | Fermare l'istanza |
| Login e rate limit falliscono, `WRONGPASS` nei log | `REDIS_PASSWORD` diversa da quella del container | Allineare il `.env` e ricreare Redis |
| L'app non parte: `Validate failed: Migrations have failed validation` | Una migrazione già applicata è stata modificata | Le migrazioni da `V1` a `V9` non si toccano: ripristinare il file e scrivere una `V10` |
| Upload dal telefono → 403 `SignatureDoesNotMatch` | `MINIO_PUBLIC_ENDPOINT` diverso dall'indirizzo usato dal dispositivo | Impostarlo come nel [README](../README.md#collegare-lapp-in-sviluppo) e riavviare |
| Upload → 400 `EmptyRequestBody` | Il client manda il multipart chunked | Inviare con `Content-Length` |
| Con `PUSH_ENABLED=true` l'avvio fallisce | File delle credenziali assente o illeggibile | Controllare `GOOGLE_APPLICATION_CREDENTIALS` |
| Le notifiche SOS non arrivano | Nessun dispositivo di un operatore registrato | Warning `No rescue operator device registered` nel log; registrare l'app di un operatore |
