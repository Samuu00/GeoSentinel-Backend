# GeoSentinel — Master Implementation Plan (Backend)

> Ruolo di Claude: mentore/architetto/reviewer. **Il codice lo scrivi tu.** Qui trovi solo struttura, contratti (firme), vincoli e checkpoint.
> Regola di avanzamento: un task si chiude solo quando **tutti** i suoi checkpoint passano. Poi chiedi la review (vedi §5).
>
> **Stato (22/12): M0–M15 completate e integrate nell'app** (`../GeoSentinel-Mobile`, sue M0–M17), migrazioni fino a V26. M8 (verifica in due passaggi) e M9 (foto profilo) sono integrate e provate anche nell'app (sue M10 e M11, emulatore e iPhone). M7 è il backend per l'app mobile Kotlin Multiplatform (unico client, nessun frontend web), i checkpoint di M7 che richiedevano l'app sono stati provati da lì (l'ultimo il 22/12); restano le push su iOS (APNs, serve un account Apple).
> Dopo M7, su richiesta dell'app (dettagli in `CHANGELOG.md` e negli ADR):
> - ADR-0019: periodo di grazia di 60 s sul refresh token appena ruotato (`V10__refresh_token_successor`);
> - ADR-0020: percorso semplificato nei sentieri della bbox, bbox per `ST_Intersects`;
> - ADR-0021 + audit di sicurezza del 05/10 (7 piste corrette, `docs/security-audit-2026-10.md`): limiti per utente su push SOS e prenotazioni, upload su `staging/`, lock sull'utente nelle operazioni sulle sessioni;
> - rotte `GET /hazards/mine`, `/hazards/nearby`, `/hazards/pending`; rifugi descritti e foto `REFUGE` (`V11__refuge_details`); crediti delle foto esterne (`V12__media_credit`); capacità del rifugio al massimo 1000;
> - dati veri della Calabria da OpenStreetMap e Wikimedia Commons (`tools/osm-import`).
>
> - reset della password con codice via email (M7.2.2, `V13__password_reset_tokens`), verificato il 17/10; dal 18/10 anche con email vere da Gmail;
> - login con Google tramite ID token nativo (M7.2.3, ADR-0024, `V14__google_identity`), revisionato e corretto il 18/10; slug `birth-date-required` per l'app; client OAuth Web, Android e iOS creati, integrato nell'app (Android e iOS).
> - **M8, verifica in due passaggi** (TOTP, ADR-0025, `V15__mfa`): scritta dall'utente, revisionata e corretta il 19/10; `./mvnw verify` verde (76 unit + 179 IT).
> - **Audit della 2FA del 10/11** (ADR-0026, `V17__mfa_setup_email_code`): 3 piste su 5 confermate e corrette da Claude su richiesta (codice email allo setup, 2FA nel cambio password, due bucket dei tentativi, dispositivi cancellati al collegamento Google); `./mvnw verify` verde (76 unit + 189 IT); app adattata e provata sull'emulatore lo stesso giorno. Dettagli in fondo a M8.
> - **Percorso A→B (21–22/11):** prima una rete in memoria (ADR-0027), poi GraphHopper sull'estratto OSM della Calabria (ADR-0028), sentieri `CLOSED` evitati, 503 `routing-unavailable`. Sezione "Dopo M9 — Percorso A→B".
> - **Pianificate il 26/11:** M10 prezzo per notte dei rifugi (V18), M11 pagamenti con Stripe e poi PayPal (V19, ADR-0029), M12 impianti sciistici della Calabria con skipass giornaliero (V22), M13 stagione dei funghi e posti segnalati (V23), M14 riconoscimento dei funghi da foto con l'AI (ADR-0030). Sezione "Nuove feature" prima di §4.
> - **Fatte:** M10 prezzo dei rifugi (27–28/11, V18), M11 pagamenti con Stripe (30/11, V19, ADR-0029), M11.1 scelta tra carta e PayPal (30/11, V20).
> - **30/11, file cancellati dopo il commit** (V21, `media_object_deletions`): §7.4, punto 1. `./mvnw verify` verde, due IT nuovi in `MediaUploadIT`, CI verde, V21 applicata nel compose.
> - **01/12, M12** impianti sciistici e skipass (V22, feature `ski/`): `./mvnw clean verify` verde (130 unit + 395 IT), integrata nell'app (sua M14) e provata sull'emulatore con Stripe.
> - **07/12, M13 e M13.1** funghi, posti segnalati, foto e post (V23, V24, feature `mushroom/`).
> - **08–10/12, M14** riconoscimento dei funghi sul telefono (ADR-0030, V25; modello in `../GeoSentinel-ML`), provato su emulatore e iPhone; poi la foto profilo dell'autore nei post.
> - **14–21/12, M15** meteo e rischio sui sentieri con un worker in Go (ADR-0031, V26, feature `weather/`, `weather-worker/`), integrato nell'app il 21/12.
> - Il simulatore delle frane (vecchia M10, ADR-0022/0023) è diventato un progetto a parte (26/11).
> **Cosa manca, in ordine: §7.**
> M3 e M4 verificate anche dal vivo contro MinIO e Redis del compose, M5.3 nel browser. Limiti noti accettati: vedi le note "Limite noto" in M4.2 e M2.3/M2.7.

---

## 0. Premesse e decisioni architetturali (leggere prima di iniziare)

| # | Decisione | Motivo |
|---|---|---|
| D1 | **Spring Boot 4.1.x** (quello già nel `pom.xml`), non 3.x | Il supporto OSS di Boot 3.5 è terminato a metà 2026. Boot 4 porta: Spring Framework 7, Security 7, Hibernate 7, **Jackson 3** (`tools.jackson.*`), Testcontainers 2.x, starter modulari (`spring-boot-starter-webmvc`, `-flyway`, `-*-test`). Se vuoi davvero 3.5.x, dillo prima di M0: cambiano nomi di starter e package Jackson. |
| D2 | **Hexagonal pragmatico, package-by-feature** | Ogni feature (`trail`, `refuge`, …) ha `domain / application / infrastructure / web`. Le entità JPA **sono** il modello di dominio (niente doppio modello + mapper entity↔domain). Le **porte** esistono solo dove c'è un vero sistema esterno sostituibile: object storage, token blacklist. Niente interfaccia con una sola implementazione per i service. |
| D3 | **JWT via `oauth2-resource-server` (Nimbus), HS256** | Nessun filtro JWT scritto a mano: `BearerTokenAuthenticationFilter` è già nel framework. Tu scrivi: emissione token (`JwtEncoder`), validatore blacklist, converter dei ruoli. Meno codice di sicurezza custom = meno bug di sicurezza. HS256 va bene finché chi firma e chi verifica è lo stesso servizio; se un altro servizio dovrà verificare i token, si passa a RS256/EdDSA con JWKS. |
| D4 | **Refresh token opaco** (random 256 bit), salvato come **hash SHA-256** in Postgres, rotazione con *family* e reuse-detection | Un refresh token rubato e riusato invalida l'intera famiglia. |
| D5 | **Rate limiting: Token Bucket in Redis con script Lua** (atomico, zero dipendenze) | Alternativa: Bucket4j-lettuce se preferisci una libreria. |
| D6 | **Geometrie `geometry(…,4326)` + indice GiST sull'espressione `(col::geography)`** per le query di distanza | `ST_DWithin` su `geometry` 4326 lavora in **gradi**, non metri. Il cast a `geography` dà metri; l'indice sull'espressione evita il seq-scan. |
| D7 | **GeoJSON prodotto da record DTO + MapStruct**, nessuna libreria Jackson-JTS | Le librerie JTS↔Jackson sono per Jackson 2; Boot 4 usa Jackson 3. Due record (`GeoPointDto`, `GeoJsonLineString`) bastano. |
| D8 | **Niente Lombok** | Record per i DTO, getter espliciti nelle entità. Evita i problemi di ordering tra annotation processor con MapStruct. |
| D9 | **UUID come PK** (`GenerationType.UUID`) | ID esposti in API non enumerabili. |
| D10 | **Coordinate: JTS `x = longitude`, `y = latitude`**. Sempre. | È la causa n.1 di bug spaziali. Ci sarà un test di regressione dedicato (M6). |
| D11 | **Password: BCrypt (encoder delegante), lunghezza massima 72 byte UTF-8** | BCrypt usa solo i primi 72 byte e, dalla fix della CVE-2025-22228, Spring Security lancia un'eccezione oltre quella soglia: senza un limite in validazione una password lunga diventa un 500. Il limite è in **byte**, non in caratteri (le lettere accentate valgono 2 byte). Alternativa: Argon2 (`Argon2PasswordEncoder`, richiede Bouncy Castle), che non ha il limite. |
| D12 | **Idempotenza delle POST critiche (`Idempotency-Key`)** | In montagna la rete è instabile e i client ritentano: senza chiave, un retry crea un secondo SOS o una seconda prenotazione. La chiave (UUID generato dal client) è salvata sulla riga con vincolo `UNIQUE (user_id, idempotency_key)`: un retry restituisce la risorsa già creata. Niente Redis: il vincolo del DB è atomico e transazionale. |
| D13 | **Unico client: app mobile Kotlin Multiplatform (Android + iOS)**, nessun frontend web | Niente CORS né cookie: il refresh token resta nel body e l'app lo salva cifrato (Keystore / Keychain). Il contratto dell'API è il documento OpenAPI, da cui si genera il client Kotlin. Cosa serve al backend: M7. |

**Da sistemare subito (stato attuale del repo):**
- ~~`application.properties` → rimuovi `hibernate.dialect=...PostgresSpatialDialect`~~ (fatto).
- ~~Password DB hardcoded~~ → fatto: credenziali da `.env` con le chiavi `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, le stesse lette dall'immagine Postgres. `POSTGRES_DB` contiene il **nome** del database, non l'URL JDBC: l'URL si costruisce in `application.properties`. ~~Aggiungi `.env.example`~~ (fatto in M0.2).
- ~~Base package reale~~ → fatto: `it.unical.geosentinel`.

---

## 1. Struttura del progetto

```
GeoSentinel-Backend/
├── .github/
│   ├── workflows/ci.yml   # verify (unit + IT), docker build, gitleaks, weather-worker (go vet, go test)
│   └── dependabot.yml
├── docker-compose.yml     # postgres, redis, minio (pgsty), minio-init, graphhopper; backend col profilo "app", weather-worker col profilo "weather"
├── Dockerfile
├── .dockerignore
├── .env.example
├── pom.xml
├── SECURITY.md, CHANGELOG.md
├── weather-worker/        # worker meteo in Go (M15): main, backend, openMeteo, risk + test, Dockerfile
├── tools/                 # osm-import (dati della Calabria), routing (estratto OSM per GraphHopper)
├── docs/
│   ├── README.md          # indice della documentazione
│   ├── MASTER_PLAN.md
│   ├── architecture.md    # arc42 + C4
│   ├── adr/               # Architecture Decision Records (0001–0031 + template; 0022 e 0023 ritirati)
│   ├── api-guide.md       # guida per chi sviluppa il client
│   ├── operations.md      # runbook
│   ├── security-audit-2026-10.md
│   ├── superpowers/specs/ # disegno del worker meteo
│   └── openapi.json       # contratto (OpenApiContractIT)
└── src/
    ├── main/
    │   ├── java/it/unical/geosentinel/
    │   │   ├── GeoSentinelApplication.java
    │   │   │
    │   │   ├── shared/                               # cross-cutting, nessuna logica di feature
    │   │   │   ├── domain/
    │   │   │   │   ├── AuditableEntity.java          # @MappedSuperclass: id, createdAt/By, updatedAt/By
    │   │   │   │   └── exception/
    │   │   │   │       ├── DomainException.java      # abstract, unchecked
    │   │   │   │       ├── ResourceNotFoundException.java
    │   │   │   │       ├── BusinessRuleViolationException.java
    │   │   │   │       ├── OptimisticConflictException.java
    │   │   │   │       ├── CapacityExceededException.java      # 409 (refuge); qui perché l'handler è in shared
    │   │   │   │       ├── IdempotencyKeyReusedException.java  # 422 (D12)
    │   │   │   │       ├── AlertAlreadyTakenException.java     # 409 (emergency)
    │   │   │   │       ├── MediaRejectedException.java         # 415 / 413 / 422 per motivo (media)
    │   │   │   │       ├── StorageUnavailableException.java    # 503 (MinIO irraggiungibile)
    │   │   │   │       └── RateLimitExceededException.java     # 429 + Retry-After (limite di login per account)
    │   │   │   ├── config/
    │   │   │   │   ├── JpaAuditingConfig.java        # @EnableJpaAuditing + AuditorAware
    │   │   │   │   ├── GeometryConfig.java           # GeometryFactory(SRID 4326) + Clock
    │   │   │   │   ├── AsyncConfig.java              # ThreadPoolTaskExecutor dedicato
    │   │   │   │   ├── CacheConfig.java              # RedisCacheManager tipizzato
    │   │   │   │   ├── SchedulingConfig.java         # @EnableScheduling (pulizia refresh token)
    │   │   │   │   └── OpenApiConfig.java
    │   │   │   └── web/
    │   │   │       ├── GlobalExceptionHandler.java   # @RestControllerAdvice, RFC 7807
    │   │   │       ├── ProblemTypes.java             # costanti URI dei "type"
    │   │   │       ├── ProblemDetailWriter.java      # scrive problem+json dai filtri
    │   │   │       ├── validation/
    │   │   │       │   └── MaxUtf8Bytes.java         # vincolo in byte UTF-8 (D11)
    │   │   │       └── geo/
    │   │   │           ├── GeoPointDto.java
    │   │   │           ├── GeoJsonLineString.java
    │   │   │           └── GeometryMapper.java       # MapStruct: JTS <-> DTO
    │   │   │
    │   │   ├── identity/                             # utenti, auth, sicurezza
    │   │   │   ├── domain/        User, Role, RefreshToken, UserIdentity + IdentityProvider (M7.2.3)
    │   │   │   ├── application/   AuthService (anche changePassword), UserQueryService (letture per le altre feature),
    │   │   │   │                  UserAccountService + UserProfile (M7.2), RefreshTokenCleanupJob,
    │   │   │   │                  PasswordResetService, PasswordResetMailListener, PasswordResetRequested,
    │   │   │   │                  PasswordResetCleanupJob (M7.2.2), GoogleSignIn (M7.2.3),
    │   │   │   │                  port/TokenBlacklist, port/LoginAttemptLimiter, port/PasswordResetLimiter,
    │   │   │   │                  port/PasswordResetMailer, port/GoogleIdentityVerifier + GoogleIdentity (M7.2.3)
    │   │   │   ├── infrastructure/
    │   │   │   │   ├── persistence/  UserRepository, RefreshTokenRepository, PasswordResetTokenRepository,
    │   │   │   │   │                 UserIdentityRepository (M7.2.3)
    │   │   │   │   ├── redis/        RedisTokenBlacklist, RedisRateLimiter, RedisLoginAttemptLimiter,
    │   │   │   │   │                 RedisPasswordResetLimiter, RateLimitPolicy, RateLimitDecision
    │   │   │   │   ├── mail/         SmtpPasswordResetMailer, LoggingPasswordResetMailer (M7.2.2)
    │   │   │   │   ├── google/       GoogleConfig, GoogleIdTokenVerifier, GoogleProperties (M7.2.3)
    │   │   │   │   └── security/     SecurityConfig, JwtTokenService, JtiBlacklistValidator,
    │   │   │   │                     RateLimitFilter, ProblemAuthenticationEntryPoint,
    │   │   │   │                     ProblemAccessDeniedHandler, JwtProperties, CurrentUser
    │   │   │   └── web/           AuthController, UserController (/users/me, M7.2),
    │   │   │                      PasswordResetController (M7.2.2), dto/* (UserDtos, PasswordReset*Request, GoogleLoginRequest)
    │   │   │
    │   │   ├── trail/                                # sentieri, POI, segnalazioni pericoli
    │   │   │   ├── domain/        Trail, TrailStatus, Difficulty, Poi, PoiType,
    │   │   │   │                  HazardReport, HazardType, HazardStatus, Severity
    │   │   │   ├── application/   TrailService, PoiService, HazardReportService,
    │   │   │   │                  dto/ TrailCommands, PoiCommands, HazardCommands (command + view record)
    │   │   │   ├── infrastructure/
    │   │   │   │   ├── persistence/  TrailRepository, PoiRepository, HazardReportRepository
    │   │   │   │   └── cache/        TrailCacheConfig (registra la cache "trails" con CacheConfig.typed)
    │   │   │   └── web/           TrailController, PoiController, HazardReportController, dto/* (request + response), dto/TrailMapper
    │   │   │
    │   │   ├── refuge/                               # rifugi e prenotazioni
    │   │   │   ├── domain/        Refuge, Booking, BookingStatus
    │   │   │   ├── application/   RefugeBookingService, dto/RefugeBookingCommands (command + view record + BookingResult, RefugeView con GeoPointDto)
    │   │   │   ├── infrastructure/persistence/  RefugeRepository, BookingRepository
    │   │   │   └── web/           RefugeController (/api/v1/refuges), BookingController (/api/v1/bookings),
    │   │   │                      dto/ RefugeDtos, BookingDtos (request + response), dto/RefugeMapper
    │   │   │
    │   │   ├── maintenance/                          # ticket manutenzione
    │   │   │   ├── domain/        MaintenanceTicket, TicketStatus, TicketPriority
    │   │   │   ├── application/   MaintenanceService, dto/MaintenanceTicketCommands (command + TicketView)
    │   │   │   ├── infrastructure/
    │   │   │   │   ├── persistence/  MaintenanceTicketRepository
    │   │   │   │   └── cache/        MaintenanceCacheConfig (registra "maintenance-by-trail" con CacheConfig.typed)
    │   │   │   └── web/           MaintenanceController (/api/v1/maintenance-tickets), dto/ MaintenanceDtos, MaintenanceMapper
    │   │   │
    │   │   ├── emergency/                            # SOS e squadre di soccorso
    │   │   │   ├── domain/        SosAlert, SosStatus, RescueTeam, TeamStatus, SosAlertRaisedEvent, SosAlertStatusChangedEvent (M7.4)
    │   │   │   ├── application/   SosService, SosDataRetentionJob (GDPR, 90 giorni), dto/SosCommands (command + view + SosRaiseResult)
    │   │   │   ├── infrastructure/
    │   │   │   │   ├── persistence/  SosAlertRepository, RescueTeamRepository
    │   │   │   │   └── notification/ SosNotificationListener (@Async + AFTER_COMMIT, push via DeviceService), SosNotificationRecovery (notified_at)
    │   │   │   └── web/           SosController (/api/v1/sos), RescueTeamController (/api/v1/rescue-teams), dto/ SosDtos, RescueTeamDtos, SosMapper
    │   │   │
    │   │   ├── media/                                # metadati file + MinIO
    │   │   │   ├── domain/        MediaFile, MediaStatus, MediaTargetType, MediaPolicy
    │   │   │   ├── application/   MediaService, MediaCleanupJob, port/ObjectStorage, dto/MediaCommands
    │   │   │   ├── infrastructure/
    │   │   │   │   ├── persistence/  MediaFileRepository
    │   │   │   │   └── storage/      MinioObjectStorage, MinioConfig, MinioProperties
    │   │   │   └── web/           MediaController (/api/v1/media), dto/ MediaDtos, MediaMapper
    │   │   │
    │   │   ├── payment/      # (M11) PaymentService, PaymentReconciliationJob, port/PaymentProvider, StripePaymentProvider
    │   │   ├── ski/          # (M12) SkiResort, SkiPassBooking, SkiResortService, SkiPassService, SkiPassCheckoutService
    │   │   ├── mushroom/     # (M13–M14) MushroomSeasonService, MushroomSpotService, MushroomModelService
    │   │   ├── weather/      # (M15) WeatherService (JdbcClient), InternalWeatherController, InternalApiSecurityConfig
    │   │   │
    │   │   └── notification/                         # dispositivi e push (M7.4)
    │   │       ├── domain/        DeviceToken, DevicePlatform
    │   │       ├── application/   DeviceService, port/PushNotifier (+ record Result, PushMessage)
    │   │       ├── infrastructure/
    │   │       │   ├── persistence/  DeviceTokenRepository (upsert ON CONFLICT)
    │   │       │   └── push/         FcmPushNotifier (push.enabled=true), LoggingPushNotifier (default)
    │   │       └── web/           DeviceController (/api/v1/devices), dto/ DeviceDtos
    │   │
    │   └── resources/
    │       ├── application.properties
    │       ├── application-local.properties
    │       ├── scripts/token_bucket.lua
    │       └── db/
    │           ├── migration/   V1__extensions.sql … V26__weather.sql, R__mushroom_species.sql, R__mushroom_model_classes.sql
    │           └── seed/        R__base_users.sql (per primo), R__calabria_*.sql, R__local_seed.sql   (solo profilo local)
    └── test/
        ├── java/it/unical/geosentinel/
        │   ├── support/AbstractIntegrationTest.java
        │   ├── identity/  AuthServiceLogoutTest, AuthServiceLoginLimitTest, RateLimitFilterTest, AuthFlowIT, RateLimitIT,
        │   │              UserAccountIT, RegistrationAgeIT (M7.2)
        │   ├── trail/     TrailDetailCacheSerializationTest, TrailSpatialQueryIT
        │   ├── refuge/    BookingTest, RefugeBookingServiceTest, BookingControllerTest, RefugeBookingConcurrencyIT
        │   ├── maintenance/ MaintenanceTicketTest, MaintenanceControllerTest, MaintenanceOptimisticLockIT
        │   ├── emergency/ SosAlertTest, SosAssignmentConcurrencyIT, SosNotificationRecoveryIT
        │   ├── notification/ SosPushIT (M7.4)
        │   ├── media/     MediaPolicyTest, MediaServiceTest (+ MediaUploadIT in M7.5)
        │   ├── payment/, ski/, mushroom/, weather/   test delle milestone M11–M15
        │   └── shared/    ProblemDetailWriterTest, GeoJsonLineStringTest, MaxUtf8BytesTest,
        │                  MigrationIT, IdempotencyIT, ProblemDetailContractIT, OpenApiContractIT (M7.1), MobileNetworkIT (M7.3)
        └── resources/application-test.properties   (springdoc acceso solo per OpenApiContractIT)

docs/openapi.json   contratto per il client KMP (M7.1): lo scrive OpenApiContractIT con -Dopenapi.update=true
```

**Regole di dipendenza (hexagonal):**
- `domain` → non importa nulla da `application`, `infrastructure`, `web`, né Spring MVC/Redis/MinIO. (JPA/Jakarta annotations tollerate: decisione D2.)
- `application` → dipende da `domain` e dalle sue `port`. Mai da `web`.
- `infrastructure` → implementa le port, dipende da `domain`/`application`.
- `web` → dipende da `application` e dai DTO. Mai dai repository direttamente.
- Una feature non accede ai repository di un'altra feature: usa il suo service (es. `maintenance` chiama `TrailService.getTrailOrThrow`).

---

## 2. Vincoli trasversali (valgono per ogni task)

- **Stateless singletons:** `@Service`/`@Component` con soli campi `private final` iniettati via costruttore. Zero stato mutabile d'istanza. `GeometryFactory` e `Clock` come bean (immutabili/thread-safe).
- **Transazioni:** `@Transactional` sui metodi dei service applicativi; `readOnly = true` sulle letture. Mai `@Transactional` sui controller.
- **`spring.jpa.open-in-view=false`**: le lazy load fuori transazione devono esplodere in sviluppo, non nascondersi.
- **Relazioni:** `@ManyToOne(fetch = LAZY)` ovunque; niente collezioni bidirezionali se non servono.
- **Enum:** `@Enumerated(EnumType.STRING)` + `CHECK` constraint nel DDL.
- **Tempo:** `Instant` + `timestamptz`; `hibernate.jdbc.time_zone=UTC`; `LocalDate` solo per le date di prenotazione.
- **DTO:** solo `record`, immutabili, con annotazioni JSR-380. Mai esporre entità dai controller.
- **Segreti:** mai nel repo. Solo env var.

---

## 3. Milestone e task

### Milestone 0 — Infrastruttura locale & ambiente

#### M0.1 — `pom.xml`
**Obiettivo:** completare le dipendenze per Boot 4.1; build verde.
**Pattern:** BOM di Spring Boot per le versioni; esplicitare la versione solo dove il BOM non la gestisce.

Aggiungi (quelle già presenti non le ripeto):
- [x] `spring-boot-starter-validation`
- [x] `spring-boot-starter-actuator` (healthcheck per Docker)
- [x] `spring-boot-starter-security-oauth2-resource-server` (nome Boot 4; verifica sul BOM)
- [x] `org.flywaydb:flyway-database-postgresql` (**obbligatorio** da Flyway 10 in poi, altrimenti "Unsupported Database")
- [x] `io.minio:minio` **9.0.3** + `com.squareup.okhttp3:okhttp-jvm` 5.3.2 esplicito: da okhttp 5 l'artefatto `okhttp` è multipiattaforma e con Maven arriva un jar vuoto (le classi sono in `okhttp-jvm`), quindi senza questa riga `NoClassDefFoundError` alla prima chiamata a MinIO. Versione di okhttp allineata a quella dichiarata da minio. La 8.5.x portava `bcprov` 1.78.1 (CVE-2025-8916)
- [x] `org.mapstruct:mapstruct` + `mapstruct-processor` in `maven-compiler-plugin > annotationProcessorPaths`, con `-Amapstruct.defaultComponentModel=spring` e `-Amapstruct.unmappedTargetPolicy=ERROR`
- [x] `org.springdoc:springdoc-openapi-starter-webmvc-ui` (linea 3.x, per Boot 4)
- [x] Test: `spring-boot-testcontainers`, Testcontainers `postgresql` + `junit-jupiter` (Testcontainers 2: artefatti `testcontainers-postgresql`, `testcontainers-junit-jupiter`; verifica sul BOM)
- [x] Plugin `maven-failsafe-plugin` per i test `*IT` separati dagli unit test (`*Test` con surefire)
- [x] Tracing: `spring-boot-micrometer-tracing-opentelemetry` **e** `io.micrometer:micrometer-tracing-bridge-otel` (in Boot 4 il bridge da solo non viene autoconfigurato, e nel modulo di Boot è opzionale: servono entrambi). Mette `traceId`/`spanId` nell'MDC per ogni richiesta, senza filtri scritti a mano; nessun exporter OTLP. Il `traceId` finisce nei ProblemDetail sia da `GlobalExceptionHandler` sia da `ProblemDetailWriter` (401/403/429 dei filtri)

**Checkpoint:**
- [x] `./mvnw -q dependency:tree` senza conflitti evidenti (Jackson 2 solo per springdoc accanto a Jackson 3, `okhttp-jvm` 5.3.2 allineato, `bcprov` 1.84)
- [x] `./mvnw -q compile` verde
- [x] `unmappedTargetPolicy=ERROR` attivo (verificato in M5.2: `RefugeMapper` non si generava con `checkOut` mancante)

#### M0.2 — `docker-compose.yml` + `.env.example`
**Obiettivo:** `docker compose up -d` porta su tutto, healthy, bucket già creato.

Servizi:
- [x] `postgres`: `postgis/postgis:16-3.4-alpine`, credenziali `${POSTGRES_*:?}` (obbligatorie, nessun default debole), volume nominato, porta su `127.0.0.1:${DB_PORT:-5432}` (la stessa `DB_PORT` che usa l'app), healthcheck `pg_isready -U $$POSTGRES_USER -d $$POSTGRES_DB`
- [x] `redis`: `redis:7.2-alpine`, `--requirepass ${REDIS_PASSWORD:?}`, healthcheck `redis-cli ping | grep -q PONG` con `REDISCLI_AUTH` (redis-cli esce con 0 anche su `NOAUTH`: il solo exit code non basta)
- [x] `minio`: **`pgsty/minio:RELEASE.2026-08-04T00-00-00Z`**. Le immagini ufficiali `minio/minio` e `quay.io/minio/minio` non sono più scaricabili (repository rimosso / 401): si usa il fork della community pgsty, con tag `RELEASE.*` pinnato. `server /data --console-address :9001`, healthcheck `mc ready local`. La 9000 è esposta su tutte le interfacce (gli URL firmati li usa il telefono), la console solo su localhost
- [x] `minio-init`: `pgsty/mc:RELEASE.2026-09-16T00-00-00Z`, `depends_on: minio: condition: service_healthy`, `set -e`, alias, `mb --ignore-existing` del bucket `${MINIO_BUCKET:-geosentinel-media}` e `anonymous set none` (bucket privato: GET anonimo → 403)
- [x] `backend` facoltativo sotto `profiles: ["app"]` (`docker compose --profile app up -d --build`): `env_file: .env` + `DB_HOST=postgres`, `REDIS_HOST=redis`, `MINIO_ENDPOINT=http://minio:9000`
- [x] `.env.example` con tutte le chiavi, valori finti: `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `REDIS_PASSWORD`, `MINIO_ROOT_USER/PASSWORD` (le sceglie chi installa: le legge l'immagine MinIO e l'app le usa come access/secret key), facoltative `MINIO_BUCKET`, `MINIO_ENDPOINT` (nel compose `http://minio:9000`), `MINIO_PUBLIC_ENDPOINT` (IP del PC, o `10.0.2.2` per l'emulatore Android), `JWT_SECRET` (≥ 32 byte, base64). Le chiavi si aggiungono quando nasce il servizio che le usa.

**Vincoli:** nessun servizio `app` obbligatorio nel compose di sviluppo (l'app gira dall'IDE); se lo aggiungi, `depends_on` con `condition: service_healthy`.

**Checkpoint:**
- [x] `docker compose ps` → tutti `healthy`, `minio-init` `exited (0)`
- [x] `docker compose exec postgres psql ... "SELECT postgis_lib_version()"` risponde (3.4.3)
- [x] Bucket `geosentinel-media` privato (`mc anonymous get` → `private`, GET anonimo → 403)

#### M0.3 — Configurazione applicativa
Formato scelto: **solo `.properties`** (un unico file base + un file per profilo; mai `.yml` e `.properties` insieme, sulle chiavi duplicate vincerebbe il `.properties` in silenzio).

File:
- [x] `application.properties`: datasource da env (`url=jdbc:postgresql://${DB_HOST:localhost}:${DB_PORT:5432}/${POSTGRES_DB}`), `ddl-auto=validate`, `open-in-view=false`, `hibernate.jdbc.time_zone=UTC`, Hikari `connection-init-sql=SET lock_timeout = '3s'` (serve in M4: un lock pessimistico non attende all'infinito), `spring.mvc.problemdetails.enabled=true`
- [x] Aggiunti al file base:
  - `spring.data.web.pageable.max-page-size=100`
  - `server.shutdown=graceful` (le richieste in corso finiscono prima dello stop del container)
  - `management.endpoints.web.exposure.include=health` + `management.endpoint.health.show-details=never` (l'actuator non espone altro al pubblico)
  - `springdoc.api-docs.enabled=false` + `springdoc.swagger-ui.enabled=false` (le docs si accendono solo in `local`)
  - `geosentinel.jwt.secret=${JWT_SECRET}`, `access-ttl=15m`, `refresh-ttl=7d`, `session-max-ttl=30d`, `issuer` (M2.2)
- [x] `application-local.properties`: `spring.flyway.locations=classpath:db/migration,classpath:db/seed`, springdoc attivo, logging SQL solo qui
- [x] Record di configurazione `@ConfigurationProperties`: `JwtProperties(secret, accessTtl, issuer)` (usato solo in `infrastructure/security`)
- [x] `MinioProperties(endpoint, publicEndpoint, accessKey, secretKey, bucket)` (`geosentinel.storage.minio.*`), `@Validated`: senza `MINIO_ROOT_USER`/`MINIO_ROOT_PASSWORD` l'avvio fallisce. Endpoint e bucket hanno un default in `application.properties`. I TTL sono costanti in `MediaService` (upload 10 min, download 5 min)
- `refresh-ttl` e `session-max-ttl` **non** stanno in `JwtProperties`: li usa `AuthService`, che sta in `application` e non può dipendere da `infrastructure`, quindi li legge con `@Value`.

**Checkpoint:**
- [x] L'app parte col profilo `local` (con V1–V7 e seed applicati)
- [x] `grep -ri password src/main/resources` → solo placeholder `${...}` (e l'hash BCrypt pubblico del seed)

#### M0.4 — `Dockerfile` multi-stage
- [x] Stage `build`: `eclipse-temurin:21-jdk-alpine`, copia prima `pom.xml` + `.mvn` e fai `dependency:go-offline` (layer cache), poi `src` e `package -DskipTests`
- [x] Estrazione nello stesso stage: `java -Djarmode=tools -jar target/*.jar extract --layers --launcher --destination extracted` (Boot 4 ha rimosso `layertools`)
- [x] Stage `runtime`: `eclipse-temurin:21-jre-alpine`, utente non-root, copia i layer in ordine (dependencies → spring-boot-loader → snapshot-dependencies → application) **senza `--chown`** (codice di root, in sola lettura per l'app), `-XX:MaxRAMPercentage=75`
- [x] `.dockerignore`: `.git`, `target/`, `.env*`, `docs/`, `graphify-out/`, IDE

**Checkpoint:**
- [x] `docker build .` verde
- [x] una modifica solo a `src` non invalida il layer delle dipendenze

#### M0.5 — CI e supply chain
**Obiettivo:** ogni push verifica build, test e dipendenze senza intervento manuale.
- [x] `.github/workflows/ci.yml`: job `verify` (JDK 21 Temurin, cache Maven, `chmod +x mvnw` perché è versionato 100644, `./mvnw -B verify`: i runner GitHub hanno Docker, quindi girano anche gli IT con Testcontainers) e job `docker` (`docker build`, niente push). `permissions: contents: read`, `concurrency` che annulla le run superate
- [x] `.github/dependabot.yml`: ecosistemi `maven` (minor/patch raggruppate), `docker`, `docker-compose`, `github-actions`, cadenza settimanale
- [x] Secret scanning: GitHub non lo offre sui repo privati di un account personale (Advanced Security → Secret Protection è a pagamento). Sostituito dal job `secrets` della CI: gitleaks 8.30.1 (binario con checksum verificato) su tutta la storia a ogni push/PR. Storia attuale: 15 commit, nessun segreto. Push protection: non disponibile, il `.env` resta nel `.gitignore`

**Checkpoint:** una PR con un test rotto diventa rossa; Dependabot apre la prima PR.

---

### Milestone 1 — Migrazioni Flyway & entità di persistenza

#### M1.1 — DDL (`src/main/resources/db/migration`)
**Prerequisito:** M0.2 (serve un Postgres/PostGIS acceso per i checkpoint), oppure `MigrationIT` con Testcontainers (M6.2, da anticipare).

**Vincoli:** migrazioni **immutabili** una volta committate (errore = nuova `V` successiva). Ogni FK ha il suo indice. Enum = `varchar` + `CHECK`. Geometrie sempre con tipo e SRID espliciti.
- **V1–V7 tutte prima del primo avvio:** `ddl-auto=validate` controlla **tutte** le entità del persistence unit, non solo quelle della feature: con solo V1+V2 l'app non parte (manca `trails`). Per provarle una alla volta: `MigrationIT`.
- **`validate` controlla solo esistenza e tipo delle colonne**, non `NOT NULL` né lunghezze. Ogni `nullable = false` delle entità va scritto nel DDL, altrimenti il DB accetta `null` senza errori. Colonne `NOT NULL` (oltre a `id`, `created_at`, `version`):
  - `users`: email, password_hash, display_name, role, enabled
  - `refresh_tokens`: user_id, token_hash, family_id, expires_at, family_expires_at
  - `trails`: name, difficulty, status, path · `pois`: name, type, location · `hazard_reports`: reporter_id, type, severity, location, status
  - `refuges`: name, location, capacity, manager_id · `bookings`: refuge_id, user_id, check_in, check_out, guests, idempotency_key, status
  - `maintenance_tickets`: title, priority, status
  - `rescue_teams`: name, call_sign, status, base_location, contact_number · `sos_alerts`: hiker_id, location, location_updated_at, status
  - `media_files`: owner_id, object_key, original_filename, content_type, size_bytes, status

| File | Contenuto |
|---|---|
| `V1__extensions.sql` | `CREATE EXTENSION IF NOT EXISTS postgis;` |
| `V2__users_and_auth.sql` | `users` (id uuid PK, email `varchar(254)`, password_hash, display_name `varchar(100)` (lunghezze allineate a `RegisterRequest` e alle `@Column(length)` di `User`: `validate` non controlla le lunghezze), role CHECK in 4 ruoli, enabled, audit cols, version). **`UNIQUE (email)` + `CHECK (email = lower(email))`**: il service salva e cerca l'email già normalizzata, quindi `WHERE email = ?` usa l'indice unico; il CHECK impedisce righe non normalizzate (es. dal seed). `refresh_tokens` (id, user_id FK, token_hash `varchar(64)` UNIQUE (non `char`: con `ddl-auto=validate` Hibernate si aspetta `varchar` per un `String` e rifiuta `bpchar`), family_id uuid, expires_at, **`family_expires_at`** (scadenza assoluta della sessione, copiata a ogni rotazione), revoked_at NULL, created_at); indici su `user_id`, `family_id`, `family_expires_at` (per la pulizia) |
| `V3__trails_and_refuges.sql` | `trails` (id, name `varchar(150)`, description, difficulty CHECK, status CHECK `OPEN/CLOSED/WARNING`, `path geometry(LineString,4326) NOT NULL`, **`length_m double precision GENERATED ALWAYS AS (ST_Length(path::geography)) STORED`**, audit, version). `pois` (id, trail_id FK NULL, name `varchar(100)`, type CHECK, `location geometry(Point,4326) NOT NULL`, **audit cols**: `Poi` estende `AuditableEntity`, senza `created_at/by` e `updated_at/by` la validazione fallisce all'avvio). `trails.description` è `text`. Le lunghezze di `name` sono allineate ai DTO e alle `@Column(length)` di `Trail`/`Poi` (`validate` non le controlla). `refuges` (id, name `varchar(120)`, `location geometry(Point,4326)`, capacity int `CHECK (capacity > 0)`, manager_id FK, audit). `bookings` (id, refuge_id FK, user_id FK, check_in date, check_out date, guests int `CHECK (guests > 0)`, status CHECK `CONFIRMED/CANCELLED`, `CHECK (check_out > check_in)`, `idempotency_key uuid NOT NULL`, audit); indice `(refuge_id, check_in, check_out)`; **`UNIQUE (user_id, idempotency_key)`** (D12) |
| `V4__hazard_reports.sql` | `hazard_reports` (id, `reporter_id uuid NOT NULL` FK `users(id)`, trail_id FK NULL, type, severity, description `text`, `location geometry(Point,4326) NOT NULL`, status, audit); indici su `reporter_id` e `trail_id`, **GiST su `location` e su `(location::geography)`** (li usa `findActiveNearTrail`) |
| `V5__maintenance.sql` | `maintenance_tickets` (id, title `varchar(150)`, description `text`, priority CHECK `LOW/MEDIUM/HIGH/CRITICAL`, status CHECK `OPEN/ASSIGNED/IN_PROGRESS/RESOLVED/CANCELLED`, trail_id FK NULL, refuge_id FK NULL, hazard_report_id FK NULL, `CHECK (num_nonnulls(trail_id, refuge_id, hazard_report_id) >= 1)` (un ticket da segnalazione ha anche il sentiero della segnalazione), assigned_to FK `users(id)` NULL, resolved_at NULL, **`version bigint NOT NULL DEFAULT 0`**, audit cols (`MaintenanceTicket` estende `AuditableEntity`)); indici su `(trail_id, created_at)`, `refuge_id`, `hazard_report_id`, `assigned_to`, `(status, priority)` |
| `V6__emergency.sql` | `rescue_teams` (id, name `varchar(100)` UNIQUE, call_sign `varchar(32)`, contact_number `varchar(30)`, status CHECK `AVAILABLE/ON_MISSION/OFF_DUTY`, `base_location geometry(Point,4326)`, audit cols). `sos_alerts` (id, hiker_id FK `users(id)`, `idempotency_key uuid NULL`, `location geometry(Point,4326) NOT NULL`, `location_updated_at NOT NULL`, medical_notes `text`, status CHECK `ACTIVE/DISPATCHED/RESOLVED/CANCELLED`, assigned_team_id FK `rescue_teams(id)` NULL, operator_id FK `users(id)` NULL, closed_at NULL, `notified_at timestamptz NULL`, `anonymized_at timestamptz NULL`, audit cols; **niente `version`**: le scritture passano da lock pessimistici). **Indice parziale** su `(created_at) WHERE status IN ('ACTIVE','DISPATCHED')` per la dashboard; **`UNIQUE (hiker_id, idempotency_key)`** (D12; i `NULL` non collidono); **`UNIQUE (hiker_id) WHERE status IN ('ACTIVE','DISPATCHED')`** (al più un'allerta attiva per escursionista, rete di sicurezza dell'advisory lock); indice parziale `(created_at) WHERE notified_at IS NULL` (recupero notifiche); indice parziale `(closed_at) WHERE anonymized_at IS NULL` (conservazione); indici su `assigned_team_id`, `operator_id` |
| `V7__media.sql` | `media_files` (id, owner_id FK `users(id)`, object_key `varchar(64)` UNIQUE, original_filename `varchar(255)`, content_type `varchar(50)`, size_bytes bigint (dichiarata, poi reale dopo il confirm), status `varchar(20)` CHECK `PENDING_UPLOAD/READY/QUARANTINED`, entity_type `varchar(20)` CHECK `TRAIL/HAZARD_REPORT` NULL, entity_id uuid NULL (polimorfico: niente FK, l'esistenza la verifica `MediaService`), `CHECK ((entity_type IS NULL) = (entity_id IS NULL))`, checksum `varchar(64)`, `version bigint NOT NULL DEFAULT 0`, audit cols (`MediaFile` estende `AuditableEntity`)); indici `(owner_id, status, created_at)` (quota e `/my`), `(entity_type, entity_id) WHERE status = 'READY'`, `(created_at) WHERE status = 'PENDING_UPLOAD'` (`MediaCleanupJob`) |
| `V8__users_account.sql` (M7.2) | `users.deleted_at timestamptz NULL` + indice parziale `WHERE deleted_at IS NOT NULL`, `users.age_confirmed_at timestamptz NULL` (la data di nascita non si salva) |
| `V9__device_tokens.sql` (M7.4) | `device_tokens` (id, user_id FK `users(id)`, `token varchar(1024)` UNIQUE, platform CHECK `ANDROID/IOS`, `last_seen_at`, audit cols); indice su `user_id`. 1024 e non 4096: un indice B-tree rifiuta righe oltre ~2700 byte |

**Indici spaziali (in ciascuna migrazione, accanto alla tabella):**
- `USING GIST (path)` / `USING GIST (location)`: per `ST_Contains`, `ST_Intersects`, bbox `&&`
- `USING GIST ((path::geography))` / `USING GIST ((location::geography))`: per `ST_DWithin` in metri (decisione D6)

- [x] `db/seed/R__local_seed.sql` (repeatable, **solo profilo local**, `ON CONFLICT DO NOTHING`): un utente per ruolo + un secondo HIKER (password `Password123!`, hash **`{bcrypt}…`**: il `DelegatingPasswordEncoder` senza prefisso non riconosce l'hash), 2 sentieri e 2 POI in Sila, 1 rifugio con capacity 4 + una prenotazione, 2 squadre, una segnalazione con il suo ticket, un SOS attivo non notificato (sul secondo HIKER). Niente media: senza l'oggetto nel bucket il download risponderebbe 404
- Gli `id` non hanno `DEFAULT`: li genera Hibernate (il seed usa UUID fissi). Nessuna estensione oltre a PostGIS

**Checkpoint:**
- [x] App avviata: `flyway_schema_history` contiene V1–V7 con `success = true` (+ il seed)
- [x] `EXPLAIN` di una query `ST_DWithin(path::geography, …)` su `trails` mostra `Index Scan using idx_trails_path_geog`
- [x] `SELECT length_m FROM trails` restituisce metri plausibili per il seed (3193 m e 4525 m)

#### M1.2 — Base di persistenza e auditing
File + contratti:
- [x] `AuditableEntity` (`@MappedSuperclass`, `@EntityListeners(AuditingEntityListener.class)`): `UUID id` (`@Id @GeneratedValue(strategy = UUID)`), `@CreatedDate Instant createdAt`, `@LastModifiedDate Instant updatedAt`, `@CreatedBy UUID createdBy`, `@LastModifiedBy UUID updatedBy`
- [x] `JpaAuditingConfig`: `@EnableJpaAuditing(auditorAwareRef = …, dateTimeProviderRef = …)`
  - `AuditorAware<UUID> auditorAware()`: legge il `sub` del `Jwt` dal `SecurityContext`; `Optional.empty()` se anonimo
  - `DateTimeProvider dateTimeProvider(Clock clock)`: così i test controllano il tempo
- [x] `GeometryConfig`: `GeometryFactory geometryFactory()` → `new PrecisionModel()`, SRID 4326; `Clock clock()` → UTC
- [x] `equals/hashCode` delle entità: basati su `id`, con `id != null` e confronto per classe effettiva (proxy Hibernate). `hashCode` costante per classe.

#### M1.3 — Entità di dominio
**Pattern:** *rich domain model*: le transizioni di stato vivono nell'entità e lanciano `BusinessRuleViolationException` se illegali. Setter pubblici solo dove non esiste una regola. Costruttore `protected` no-arg per JPA + factory/costruttore pubblico con gli invarianti.

Firme chiave (solo contratti):
- [x] `Trail`: `LineString path`; `void changeStatus(TrailStatus newStatus)`; `void updateDetails(String name, String description, Difficulty difficulty, LineString path)`; `@Version`
  - `length_m` mappato `@Generated(event = {INSERT, UPDATE})` + `@Column(insertable = false, updatable = false)`: senza `@Generated` Hibernate non rilegge la colonna generata, e il valore resta `null` dopo la creazione e vecchio dopo un cambio di path (finendo così nella cache `trails`)
  - Regola di dominio: `CLOSED → WARNING` vietato (`BusinessRuleViolationException`), un sentiero chiuso si riapre prima (`OPEN`). Stesso stato → no-op
  - Invarianti: SRID 4326, almeno 2 punti
- [x] `Poi`: `static create(name, type, location)` (POI indipendente) / `createForTrail(trail, name, type, location)`; `update(...)`; `assignToTrail(Trail)`; `detachFromTrail()`. SRID 4326 verificato. Nessuna transizione di stato: `verify/reject/resolve` valgono solo per `HazardReport`
- [x] `HazardReport`: `void verify()` / `void reject()` (solo da `SUBMITTED`), `void resolve()` (solo da `VERIFIED`); `assignToTrail(Trail)`
  - Il segnalatore è `UUID reporterId`, **non** `@ManyToOne User`: `trail` non dipende dal dominio di `identity` e non usa `UserRepository`. L'id arriva dal `sub` del JWT; la FK `reporter_id → users(id)` resta nel DDL. Stesso schema di `Booking.userId`
- [x] `Refuge`: `int getCapacity()`; `void changeCapacity(int newCapacity)`; `boolean isManagedBy(UUID userId)`
- [x] `Booking`: `static Booking create(Refuge refuge, UUID userId, UUID idempotencyKey, LocalDate checkIn, LocalDate checkOut, int guests)`; `boolean isSameRequest(...)`; `void cancel(Instant now)` (la data si ricava da `now`, mai `LocalDate.now()`). `checkOut > checkIn` come il CHECK del DDL
- [x] `MaintenanceTicket` (estende `AuditableEntity`, `@Version Long version`): factory `forTrail` / `forRefuge` / `forHazard` (eredita il sentiero della segnalazione); `updateDetails(title, description, priority)`; `assign(UUID)` (da `OPEN` → `ASSIGNED`, una riassegnazione di un `IN_PROGRESS` non cambia stato); `startWork()`, `resolve(Instant now)` (da `ASSIGNED`/`IN_PROGRESS`), `cancel()` (non da `RESOLVED`). Test: `MaintenanceTicketTest`
- [x] `SosAlert` (stati `ACTIVE → DISPATCHED → RESOLVED`, `CANCELLED` da attivo): `static raise(hikerId, idempotencyKey, location, medicalNotes, now)`; `dispatch(RescueTeam, UUID operatorId)` (solo da `ACTIVE`; già `DISPATCHED` → `AlertAlreadyTakenException` 409); `resolve(Instant now)` e `cancel(Instant now)` (impostano `closedAt` e liberano la squadra); `updateLocation(Point, Instant now)` (solo se attiva, aggiorna `locationUpdatedAt`). Niente passo `IN_CHARGE` separato: l'esclusività è sul dispatch e `operatorId` registra chi l'ha fatto. `notified_at`/`anonymized_at` non sono mappati (li scrivono solo query dedicate, un flush dell'entità non li sovrascrive). Test: `SosAlertTest`
- [x] `RescueTeam`: `deploy()` (`AVAILABLE → ON_MISSION`), `release()` (da `ON_MISSION`), `setOffDuty()` (non in missione), `setAvailable()` (non da `ON_MISSION`: la squadra si libera solo chiudendo l'allerta)
- [x] `User`, `RefreshToken`, `MediaFile`: vedi M2/M3

**Vincoli JTS:** ogni `Point`/`LineString` creato **solo** dal `GeometryFactory` bean (SRID corretto). Mai `new Coordinate(lat, lon)`: è `new Coordinate(lon, lat)`.

**Checkpoint M1:**
- [x] L'app parte con `ddl-auto=validate` → nessun mismatch colonna/tipo
- [x] Unit test `SosAlertTest`: transizioni legali OK, illegali lanciano (nessun Spring, JUnit puro)

---

### Milestone 2 — Sicurezza & autenticazione

#### M2.1 — Utente e password
- [x] `Role` enum: `HIKER, PARK_MANAGER, RESCUE_OPERATOR, ADMIN`
- [x] `User` entity (email normalizzata lowercase nel costruttore)
- [x] `UserRepository`: `Optional<User> findByEmail(String email)`; `boolean existsByEmail(String email)` (email già normalizzata da `User.normalizeEmail`; `IgnoreCase` genera `upper(email)` e non userebbe l'indice)
- [x] Bean `PasswordEncoder` = `PasswordEncoderFactories.createDelegatingPasswordEncoder()` (BCrypt, prefisso `{bcrypt}`)
- [x] Validatore custom `@MaxUtf8Bytes(72)` in `shared/web/validation/MaxUtf8Bytes.java` (annotazione + `ConstraintValidator` annidato in un solo file, `value.getBytes(UTF_8).length <= max`, `null` valido) sulla password di register e login (D11). Test: `MaxUtf8BytesTest`. `@Size` conta i caratteri, non i byte: da solo non basta.

#### M2.2 — Emissione e validazione JWT
**Pattern:** resource server nativo (D3). Claims dell'access token: **solo** `iss`, `sub` (userId), `roles` (lista), `jti` (UUID random), `iat`, `exp` (**15 min**). Niente dati personali (email, displayName): il JWT è leggibile da chiunque lo intercetti.

- [x] `JwtTokenService implements AuthService.JwtIssuer`:
  - `IssuedAccessToken issueAccessToken(User user)` → record `(String tokenValue, String jti, Instant expiresAt)`
  - `AuthService` sta in `application` e non può dipendere da `infrastructure`: dichiara l'interfaccia `JwtIssuer` (un solo metodo) che `JwtTokenService` implementa
- [x] `SecurityConfig` (bean):
  - `JwtEncoder jwtEncoder()`: `NimbusJwtEncoder` con `ImmutableSecret`, header `HS256` esplicito
  - `JwtDecoder jwtDecoder(JtiBlacklistValidator v)`: `NimbusJwtDecoder.withSecretKey(...).macAlgorithm(HS256)` + `DelegatingOAuth2TokenValidator(JwtValidators.createDefaultWithIssuer(iss), v)`
  - `JwtAuthenticationConverter`: authorities dal claim `roles`, prefisso `ROLE_`
  - `RoleHierarchy`: `ADMIN > RESCUE_OPERATOR`, `ADMIN > PARK_MANAGER`, `PARK_MANAGER > HIKER`, `RESCUE_OPERATOR > HIKER`
  - `SecurityFilterChain`: `csrf` off, `sessionManagement STATELESS`, `oauth2ResourceServer(jwt)`, entry point e access-denied handler custom (M2.5), regole rotta (tabella sotto)
  - CORS: **nessuna** configurazione finché non esiste un frontend web (il default nega le richieste cross-origin). Quando arriva: `CorsConfigurationSource` con origini esplicite da property, mai `*` insieme alle credenziali
  - `@EnableMethodSecurity`
- [x] `CurrentUser`: helper per estrarre `UUID userId` dal `Jwt` (evita di ripetere il parsing in ogni controller); `boolean isAdmin()` (authority `ROLE_ADMIN` dal claim `roles`: la `RoleHierarchy` vale solo nelle espressioni di sicurezza, non in un controllo scritto a mano). Il controller passa il booleano al service, che resta testabile senza `SecurityContext`

| Rotta | Accesso |
|---|---|
| `POST /api/v1/auth/register`, `/login`, `/refresh` | permitAll |
| `POST /api/v1/auth/logout` | `authenticated()`: senza access token non si può mettere il `jti` in blacklist |
| `POST /api/v1/auth/password-reset/request`, `/confirm` (M7.2.2) | permitAll, `Authorization` ignorato come su login (`TOKENLESS_AUTH_PATHS`) |
| `POST /api/v1/auth/google` (M7.2.3) | permitAll, in `TOKENLESS_AUTH_PATHS`, bucket `rl:auth:` del login |
| `/api/v1/users/me/**` (M7.2) | `authenticated()`; `DELETE` solo HIKER, il personale riceve 409 `account-managed` (controllo nel service) |
| `GET /api/v1/trails/**`, `GET /api/v1/pois/**` | permitAll (informazioni di sicurezza pubbliche) |
| `/v3/api-docs/**`, `/swagger-ui/**`, `/actuator/health` | permitAll (docs solo in `local`) |
| tutto il resto | `authenticated()` + `@PreAuthorize` sui service |

**Vincolo:** il segreto HMAC deve essere ≥ 256 bit; all'avvio fallisci (fail-fast) se è più corto. Il controllo va fatto sui **byte** (`secret.getBytes(UTF_8).length >= 32`) nel costruttore compatto di `JwtProperties`: `@Size` conta i caratteri.

**Trappola:** dentro `filterChain(...)` non richiamare i metodi `@Bean` (`jwtDecoder(...)`, `jwtAuthenticationConverter()`): si otterrebbero istanze nuove, diverse da quelle registrate. I bean si ricevono come **parametri del metodo**.

#### M2.3 — Refresh token con rotazione
**Pattern:** token opaco + famiglia + reuse detection (D4).
- [x] `RefreshToken` entity: `tokenHash`, `familyId`, `expiresAt`, `familyExpiresAt`, `revokedAt`
- [x] `RefreshTokenRepository`:
  - `Optional<RefreshToken> findByTokenHash(String hash)`
  - `@Modifying int revokeIfActive(String hash, Instant now)` → `UPDATE … SET revoked_at = :now WHERE token_hash = :hash AND revoked_at IS NULL` (**atomico**: rowcount 1 = hai vinto la rotazione; 0 = token già usato → reuse)
  - `@Modifying int revokeFamily(UUID familyId, Instant now)`
  - `@Modifying int deleteExpired(Instant cutoff)` → cancella i token con **`family_expires_at < :cutoff`** (sessione scaduta), non `expires_at`: finché la sessione vive un token vecchio deve restare, altrimenti il suo riuso (es. il client legittimo che torna dopo 8 giorni con un token rubato e già ruotato) non viene riconosciuto e la famiglia dell'attaccante resta attiva. Tutti i token di una famiglia scaduta sono scaduti (`expiresAt ≤ familyExpiresAt`)
- [x] `AuthService`:
  - `AuthTokens register(RegisterCommand cmd)` → ruolo sempre `HIKER` (i ruoli elevati solo via seed/admin). Email già registrata → 422 `business-rule` (il 409 resta per la race tra due registrazioni simultanee, dal vincolo UNIQUE): **rivela che l'account esiste**. Scelta accettata (UX più semplice, il rate limit su `/auth/**` limita la raccolta massiva); scrivila in un commento. L'alternativa senza fuga richiede la verifica via email.
  - `AuthTokens login(String email, String rawPassword)` → stesso errore generico per email inesistente e password errata, **e stesso tempo di risposta**: se l'utente non esiste, esegui comunque `passwordEncoder.matches(rawPassword, DUMMY_HASH)` (hash BCrypt costante calcolato una volta). Senza, la risposta più veloce rivela che l'email non è registrata.
  - `AuthTokens refresh(String rawRefreshToken)` → hash; `revokeIfActive`; se 0 e il token esiste → `revokeFamily` + 401; se `familyExpiresAt` è passato → 401 (serve un nuovo login); altrimenti nuovo refresh con **stesso** `familyId` e **stesso** `familyExpiresAt`. **`@Transactional(noRollbackFor = BadCredentialsException.class)`**: il 401 è una `RuntimeException` e annullerebbe la revoca della famiglia appena fatta, vanificando la reuse detection
  - `void logout(Jwt accessToken, String rawRefreshToken)` → blacklist del `jti` + revoca della famiglia **solo se il refresh token appartiene al `sub` del JWT** (un token altrui si ignora in silenzio: 204 comunque, nessuna rivelazione; test `AuthServiceLogoutTest`). **`noRollbackFor = IllegalStateException.class`**: se Redis è giù la blacklist fallisce, ma la revoca della famiglia nel DB deve restare
  - Il token nuovo scade al più tardi con la sessione: `refreshExpiresAt = min(now + refreshTtl, familyExpiresAt)`
- [x] Durate: access 15 min (`JwtProperties.accessTtl`), refresh 7 giorni scorrevole (`geosentinel.jwt.refresh-ttl`), sessione massima 30 giorni (`geosentinel.jwt.session-max-ttl` → `familyExpiresAt`, assoluta). Le ultime due entrano in `AuthService` con `@Value` (vedi M0.3)
- [x] Pulizia: `RefreshTokenCleanupJob` (`identity/application`), `@Scheduled(cron = "0 30 3 * * *", zone = "UTC")` che chiama `deleteExpired(now)`; `@EnableScheduling` in `shared/config/SchedulingConfig`. Nessun margine: dopo `familyExpiresAt` il riuso non ha più nulla da revocare. Con più istanze gira su ognuna (DELETE idempotente).
- [x] Generazione token: `SecureRandom` 32 byte → Base64URL; hash `SHA-256` hex (`MessageDigest`, stdlib)

#### M2.4 — Blacklist Redis (porta + adapter)
- [x] Porta `identity.application.port.TokenBlacklist`:
  - `void revoke(String jti, Duration ttl)`
  - `boolean isRevoked(String jti)`
- [x] `RedisTokenBlacklist implements TokenBlacklist`: chiave `bl:jti:{jti}`, TTL = `exp - now` (la chiave scade con il token, nessuna pulizia manuale)
- [x] `JtiBlacklistValidator implements OAuth2TokenValidator<Jwt>` → `OAuth2TokenValidatorResult.failure(...)` se revocato

**Decisione da prendere (fail-open vs fail-closed):** se Redis è giù, `isRevoked` fallisce. Raccomandato **fail-closed** (401) per le rotte SOS/admin; documenta la scelta nel codice.

#### M2.5 — Errori di sicurezza in RFC 7807
I 401/403 generati nei filtri **non passano** da `@RestControllerAdvice`.
- [x] `ProblemDetailWriter`: `void write(HttpServletResponse res, ProblemDetail pd)` → `application/problem+json`, usa l'`ObjectMapper`/`JsonMapper` del contesto
- [x] `ProblemAuthenticationEntryPoint implements AuthenticationEntryPoint` → 401 + header `WWW-Authenticate: Bearer`
- [x] `ProblemAccessDeniedHandler implements AccessDeniedHandler` → 403
- **Vincoli:** messaggio **generico**, mai `authException.getMessage()` (direbbe a chi attacca se è la firma, la scadenza o il `jti` revocato); `timestamp` dal bean `Clock`, non da `Instant.now()`.
- [x] `GlobalExceptionHandler`: handler per `AuthenticationException` → 401. Le eccezioni lanciate dai **service** (`login`/`refresh`) non passano dai filtri: senza questo handler finivano nel fallback `Exception` → 500.

#### M2.6 — Rate limiting distribuito
**Pattern:** Token Bucket atomico in Redis via script Lua (D5).
- [x] `resources/scripts/token_bucket.lua`: input `KEYS[1]`, `ARGV = capacity, refillPerSecond, requested`; l'orario lo legge lo script con `redis.call("TIME")` (un solo orologio per tutte le istanze); salva `tokens` + `ts` in un hash; ritorna `{allowed(0/1), remaining, retryAfterMillis}`; imposta `PEXPIRE` sulla chiave
- [x] `RedisRateLimiter`: `RateLimitDecision tryConsume(String key, RateLimitPolicy policy)`; `DefaultRedisScript` caricato **una volta** (bean/field final); rifiuta `requestedTokens` fuori da `1..capacity` (oltre la capacità il bucket non si riempie mai → `Retry-After` infinito)
- [x] `RateLimitPolicy(capacity, refillPerSecond, failClosed)`: valida `capacity > 0` e `refillPerSecond > 0` (refill a zero = divisione per zero nello script). Con Redis irraggiungibile: **fail-open** di default, **fail-closed** per le policy create con `.withFailClosed()` (solo `/auth/**`, altrimenti un guasto di Redis toglie la protezione dal brute force)
- [x] `RateLimitFilter extends OncePerRequestFilter`, registrato **dopo** `BearerTokenAuthenticationFilter`:
  - chiave = `{prefisso}user:{sub}` se autenticato, altrimenti `{prefisso}ip:{remoteAddr}`, con prefisso `rl:auth:` per `/api/v1/auth/**` e `rl:` per il resto. **Un bucket per policy:** con una chiave condivisa le GET pubbliche (policy larga) ricaricherebbero il bucket del login, aggirando il limite di 5 al minuto
  - policy più stretta per `/api/v1/auth/**` (anti brute-force), es. 5 req/min per IP, **fail-closed** (`RateLimitPolicy.perMinute(5).withFailClosed()`): con Redis giù → 429. Le altre policy sono fail-open
- [x] Limite **per account** sul login, dentro `AuthService.login` (il filtro non legge il body): chiave `rl:login:{sha256(email normalizzata)}`, 10 tentativi / 15 min, fail-closed. Porta `identity.application.port.LoginAttemptLimiter` + adapter `RedisLoginAttemptLimiter` (riusa `RedisRateLimiter`); controllo **prima** di `findByEmail` e BCrypt; `RateLimitExceededException` (`shared/domain/exception`) → 429 in `GlobalExceptionHandler`. Test: `AuthServiceLoginLimitTest`. Limite accettato: chi attacca può rallentare il login di una vittima (il bucket ricarica un tentativo ogni 90 s). Il limite per IP non ferma il credential stuffing, che arriva da molti IP; questo sì. Chiave hashata: niente email in chiaro su Redis. Stesso 429 sia che l'account esista sia che no (niente enumerazione).
  - se negato: 429 + `Retry-After` + problem+json con `type` da `ProblemTypes.RATE_LIMIT_EXCEEDED` (mai un URI scritto a mano)
  - headers `X-RateLimit-Remaining`
  - `timestamp` dal bean `Clock`; il filtro si istanzia a mano in `SecurityConfig` (niente `@Component`, che lo registrerebbe anche come filtro servlet fuori dalla catena di sicurezza)
- **Vincolo:** usa `request.getRemoteAddr()`; `X-Forwarded-For` solo con `server.forward-headers-strategy=native` dietro un proxy fidato.

#### M2.7 — `AuthController`
- [x] `POST /api/v1/auth/register` → 201 `TokenResponse`
- [x] `POST /api/v1/auth/login` → 200 `TokenResponse(accessToken, accessExpiresAt, refreshToken, tokenType="Bearer")`
- [x] `POST /api/v1/auth/refresh` → 200 `TokenResponse`
- [x] `POST /api/v1/auth/logout` → 204 (autenticato). Body `RefreshRequest` **facoltativo** (`@RequestBody(required = false)`): senza refresh token si mette comunque in blacklist il `jti`
- [x] DTO: `RegisterRequest(@Email @NotBlank @Size(max=254) email, @Size(min=12) @MaxUtf8Bytes(72) password, @NotBlank @Size(2..100) displayName)`, `LoginRequest` (sulla password del login **solo** `@NotBlank` + `@MaxUtf8Bytes(72)`, niente `min`: le regole di composizione valgono alla registrazione), `RefreshRequest(@NotBlank refreshToken)`
- **Trasporto del refresh token:** nel body JSON, adatto a un client mobile. Se arriverà una SPA nel browser, va spostato in un cookie `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth` (fuori dalla portata di JavaScript/XSS), riattivando la protezione CSRF su quelle rotte.

**Checkpoint M2:**
- [x] register → chiamata protetta 200 → logout → stessa chiamata 401 problem+json (`AuthFlowIT`)
- [x] refresh due volte con lo **stesso** token: la seconda → 401 e **anche** il token nuovo della prima rotazione è revocato (`AuthFlowIT`)
- [x] refresh oltre `familyExpiresAt` → 401 anche con un token mai usato (`AuthFlowIT`)
- [x] registrazione con password di 80 caratteri ASCII → 400 (non 500) (`AuthFlowIT`)
- [x] access token scaduto → 401 (`AuthFlowIT`: token firmato con `exp` nel passato, oltre i 60 s di tolleranza)
- [x] 6 login rapidi dallo stesso IP → il 6° riceve 429 con `Retry-After` (`RateLimitIT`)
- [x] HIKER su una rotta `PARK_MANAGER` → 403 problem+json; ADMIN passa grazie alla `RoleHierarchy` (`AuthFlowIT`)

---

### Milestone 3 — Object storage (MinIO, presigned POST policy)

**Flusso (nessun byte passa dal backend):**
`POST /media/upload-requests` → validazione (tipo, dimensione, target, quota) → riga `PENDING_UPLOAD` + **presigned POST policy** → il client fa un POST multipart su MinIO → `POST /media/{id}/confirm` → il backend fa `statObject` + lettura dei primi byte → `READY` (oppure `QUARANTINED` + delete dell'oggetto) → `GET /media/{id}/download-url` → URL GET firmato.

**Perché POST policy e non PUT pre-firmato:** un PUT pre-firmato firma solo l'host, quindi il client può caricare un file di qualunque dimensione e tipo; se poi non chiama mai il confirm, l'oggetto resta nel bucket fuori da ogni quota. La policy (`content-length-range` 1..dimensione dichiarata, `eq $Content-Type`, `eq $key`) la fa rispettare MinIO.

#### M3.1 — Porta ObjectStorage + adapter MinIO
- [x] Porta `media.application.port.ObjectStorage` (il bucket è un dettaglio dell'adapter):
  - `PresignedUpload presignUpload(String objectKey, String contentType, long maxBytes, Duration ttl)` → record `(String url, Map<String,String> formFields)`: il client invia tutti i campi e per ultimo `file`
  - `String generatePresignedDownloadUrl(String objectKey, String contentType, Duration ttl)`
  - `Optional<StoredObject> stat(String objectKey)` → record `(long sizeBytes, String etag)`, vuoto se l'oggetto non esiste
  - `byte[] readHead(String objectKey, int length)` (GET con range, per i magic bytes)
  - `void deleteObject(String objectKey)`
- [x] `MinioObjectStorage implements ObjectStorage`: **due** `MinioClient` costruiti nell'adapter, uno per le operazioni server-side (`endpoint`) e uno **solo per firmare** con `publicEndpoint` (la firma include l'host: un URL firmato con l'host interno Docker non funziona dal client). Region fissa `us-east-1` (senza, il client la chiede al server prima di firmare), timeout brevi (connect 5 s, read/write 30 s; il default MinIO è 5 minuti, dentro una transazione che tiene una connessione del pool). Traduce `MinioException` in `StorageUnavailableException` (→ 503 + `Retry-After`, detail generico). API di MinIO 9: `io.minio.Http.Method`, non più `io.minio.http.Method`
- [x] `MinioConfig`: solo `@EnableConfigurationProperties(MinioProperties.class)`. Il bucket lo crea `minio-init` nel compose (privato): niente chiamate di rete all'avvio del contesto

#### M3.2 — Policy e metadati
- [x] `MediaPolicy` (valore di dominio, puro, unico punto delle regole: il DTO controlla solo la presenza dei campi): whitelist `image/jpeg, image/png, image/webp`, max **10 MB**, quota utente **1 GB**; `matchesSignature(contentType, head)` (JPEG `FF D8 FF`, PNG `89 50 4E 47 0D 0A 1A 0A`, WebP `RIFF….WEBP`, 12 byte letti). Violazioni → `MediaRejectedException(reason)` → 415 `media-unsupported-type` / 413 `media-payload-too-large` / 422 `media-quota-exceeded`. Il nome evita lo scontro con `org.springframework.web.server.PayloadTooLargeException` negli auto-import. Video (`video/mp4`) rimandati
- [x] `MediaFile` (estende `AuditableEntity`, `@Version`): `initUpload(ownerId, objectKey, originalFilename, contentType, sizeBytes, entityType, entityId)` (policy + `entityType`/`entityId` entrambi o nessuno); `markReady(actualSize, checksum)` e `quarantine()` solo da `PENDING_UPLOAD`; `isOwnedBy(UUID)`. `size_bytes` è quella dichiarata finché il file è `PENDING_UPLOAD`, poi quella reale
- [x] `MediaStatus`: `PENDING_UPLOAD`, `READY`, `QUARANTINED` (oggetto cancellato, riga tenuta per traccia)
- [x] `MediaTargetType`: `TRAIL`, `HAZARD_REPORT` (enum, non stringa libera). `entity_id` è polimorfico: niente FK, l'esistenza la verifica il service
- [x] `MediaFileRepository`: `sumQuotaBytes(ownerId, pendingSince, READY, PENDING_UPLOAD)` (JPQL con gli enum come parametri); `lockOwner(namespace, key)` (`pg_advisory_xact_lock(int, int)`: la forma a due chiavi int è un keyspace separato dal lock bigint degli SOS); `findByStatusAndCreatedAtBefore(…, Pageable)` e `deleteIfPending(id, PENDING_UPLOAD)` per la pulizia

#### M3.3 — `MediaService` e `MediaCleanupJob`
- [x] `UploadSessionView initiateUpload(UUID ownerId, InitUploadCommand cmd)` → `(mediaId, uploadUrl, formFields, expiresAt)`:
  1. `MediaFile.initUpload` (policy) → verifica del target: `TRAIL` deve esistere (`TrailService.getTrailOrThrow`), `HAZARD_REPORT` deve esistere ed essere del segnalatore (`HazardReportService.getHazardOrThrow`, 404 altrimenti)
  2. `lockOwner` → `sumQuotaBytes` → `checkQuota` (il lock viene prima della lettura: due richieste simultanee non superano la quota)
  3. save → `presignUpload` con `maxBytes` = dimensione dichiarata
  - `@PreAuthorize`: le foto di un **sentiero** sono contenuto ufficiale visibile a tutti → solo `PARK_MANAGER`; un escursionista allega foto alle **proprie** segnalazioni
- [x] `MediaFileView confirmUpload(UUID ownerId, UUID mediaId)`: 404 se non tuo; già `READY`/`QUARANTINED` → restituisce l'esito (retry); oggetto assente → 422; size ≤ dichiarata (controllo ripetuto per sicurezza) **e** magic bytes coerenti con il tipo → `markReady`; altrimenti `quarantine` + delete dell'oggetto. Il `Content-Type` salvato da MinIO è quello dichiarato dal client, non una prova del contenuto
- [x] Visibilità (`getMedia`, `getPresignedDownloadUrl`): il proprietario vede tutti i suoi file; gli altri solo i `READY` allegati a un'entità **che possono vedere**. I sentieri sono pubblici; per le segnalazioni si riusa il `@PostAuthorize` di `HazardReportService.getHazard` (una `REJECTED` la vedono solo `PARK_MANAGER` e il segnalatore): unica fonte della regola. 404, mai 403. `getAttachedMedia` applica lo stesso controllo sul target
- [x] Download: solo `READY`; l'URL firmato forza `response-content-type` (MIME validato) e `response-content-disposition=attachment`
- [x] `deleteMedia(requesterId, requesterIsAdmin, mediaId)`: proprietario o ADMIN (moderazione); prima la riga, poi l'oggetto (se lo storage fallisce la transazione torna indietro)
- [x] `MediaCleanupJob` (`@Scheduled` ogni 15 min): cancella gli upload `PENDING_UPLOAD` più vecchi di TTL + 1 h di margine, 100 per giro. Prima `deleteIfPending` (il DELETE blocca la riga: un confirm concorrente attende e poi fallisce sulla `@Version`), poi l'oggetto; se MinIO fallisce la transazione torna indietro e si riprova al giro dopo. Con più istanze il DELETE condizionale evita doppioni
- **Vincoli:**
  - object key generata dal server: `{yyyy}/{MM}/{uuid}.{ext da MIME}`. **Mai** il filename del client (path traversal / sovrascrittura) né l'`ownerId` (finirebbe negli URL)
  - TTL: upload 10 min, download 5 min
  - la quota conta i `READY` e i `PENDING_UPLOAD` il cui URL non è scaduto (i più vecchi non sono più caricabili e li cancella il job)
  - le risposte non espongono `ownerId` né l'object key (come `reporterId` in `HazardResponse`)
- Test: `MediaPolicyTest` (magic bytes, HTML dichiarato JPEG, file troncato, quota, motivi 415/413/422), `MediaServiceTest` (media di una segnalazione `REJECTED` nascosti agli altri, proprietario sempre ammesso, lock prima della quota)

**Checkpoint M3** (verificati il 28/09 dal vivo: app `local` + MinIO `pgsty` del compose, script con le API reali; `MediaUploadIT` resta facoltativo):
- [x] `upload-requests` → POST multipart con tutti i `formFields` e `file` sull'`uploadUrl` → 204 → confirm → `READY`; download dall'URL firmato: byte identici, `image/jpeg` + `Content-Disposition: attachment`
- [x] Upload di un file più grande del dichiarato → MinIO risponde 400 (`EntityTooLarge`); `Content-Type` diverso da quello firmato → 403
- [x] File di testo caricato come `image/jpeg` → confirm → `QUARANTINED` e oggetto sparito dal bucket
- [x] `application/x-msdownload` → 415 problem+json; 11 MB → 413
- [x] Media non allegato di un altro utente → 404 (anche `download-url`); media di una segnalazione `REJECTED` altrui → 404 (anche `/attached`), visibile al segnalatore e al PARK_MANAGER; HIKER su un sentiero → 403, su una segnalazione altrui → 404
- [x] Upload non confermato (retrodatato di 2 h) → al primo giro di `MediaCleanupJob` riga e oggetto spariti

---

### Milestone 4 — Service di dominio & controllo della concorrenza

#### M4.1 — Sentieri, POI, segnalazioni (query PostGIS)
Query native (servono il cast `::geography` e le funzioni PostGIS):
- [x] `TrailRepository`:
  - `List<Trail> findWithinDistance(double lon, double lat, double radiusMeters, int limit)` → predicato `ST_DWithin(path::geography, ST_SetSRID(ST_MakePoint(:lon,:lat),4326)::geography, :radius)`, ordinato per `ST_Distance` (stesse espressioni geography)
  - `List<Trail> findIntersecting(double minLon, double minLat, double maxLon, double maxLat)` → `ST_Intersects(ST_MakeEnvelope(…, 4326), path)` (sentieri che attraversano il viewport della mappa; fino al 04/10 era `findContainedIn` con `ST_Contains`, ADR-0020)
- [x] `PoiRepository`: `List<Poi> findNearby(double lon, double lat, double radiusMeters, @Nullable String type, int limit)`
  - **Trappola:** `:type IS NULL` con un `null` non tipizzato fa fallire PostgreSQL ("could not determine data type of parameter"): serve `CAST(:type AS varchar)`. Vale per ogni parametro facoltativo nelle query native
- [x] `HazardReportRepository`: `List<HazardReport> findActiveNearTrail(UUID trailId, double bufferMeters)` → `ST_DWithin(h.location::geography, t.path::geography, :buffer)` con join su `trails`
- [x] `TrailRepository.findIntersecting(…, int limit)`: anche la bbox ha un `LIMIT` (max 200), altrimenti un viewport grande quanto il mondo restituisce tutto
- [x] (04/10, ADR-0020) `TrailSummary` ha il `path` semplificato con Douglas-Peucker a 0,00005° (circa 5 m): l'app disegna i sentieri della bbox senza un `GET /trails/{id}` per ognuno
- [x] View in `application/dto` (`TrailDetail`, `TrailSummary`, `PoiView`, `HazardView`): record con `GeoJsonLineString`/`GeoPointDto`, **mai** geometrie JTS (non serializzabili in JSON né cachabili). Si costruiscono con `from(entity, GeometryMapper)`: il service inietta il `GeometryMapper`. La dipendenza `application → shared/web/geo` è accettata (record puri, condivisi)
- [x] **Flush prima del DTO** in `create` (`saveAndFlush`), `update`, `changeStatus`: `length_m` (colonna generata) e `version` si aggiornano solo con l'SQL; senza flush la risposta ha `lengthM` null/vecchio e la version precedente (ETag sbagliato)
- [x] `TrailService` (il web è in M5.2):
  - `TrailDetail getTrail(UUID id)` → `@Cacheable("trails")`
  - `List<TrailSummary> findNearby(GeoQuery q)` → **non** in cache (parametri arbitrari, hit-rate ~0)
  - `List<TrailSummary> findInBoundingBox(BoundingBox box)`
  - `TrailDetail create(CreateTrailCommand c)` / `update(UUID, UpdateTrailCommand)` / `changeStatus(UUID, TrailStatus)` → `@PreAuthorize("hasRole('PARK_MANAGER')")` + `@CacheEvict("trails", key = "#id")`
  - `Trail getTrailOrThrow(UUID id)` (per le altre feature)
- [x] `HazardReportService`: `create(UUID reporterId, CreateHazardCommand)` (HIKER); `changeStatus(UUID, HazardStatus)` (PARK_MANAGER; `SUBMITTED` come destinazione → `BusinessRuleViolationException` 422, non `IllegalArgumentException` che diventerebbe 500); `findNearTrail` → 404 se il sentiero non esiste
- [x] `PoiService`: `findNearby(lon, lat, radius, @Nullable PoiType, limit)` con lo stesso tetto di raggio (50 km) e di `limit` (50) dei sentieri; `create` (PARK_MANAGER); `findByTrail` → 404 se il sentiero non esiste (come `HazardReportService.findNearTrail`)
- [x] `HazardReportService.getHazard`: `@PostAuthorize`, una segnalazione `REJECTED` la leggono solo `PARK_MANAGER` e chi l'ha fatta (`authentication.name` = `sub` del JWT)
- [x] Nel web: `BoundingBox` e `parseDouble` lanciano `IllegalArgumentException` (nessun handler → 500): `TrailController` fa il parsing di `?bbox=` e la traduce in `ResponseStatusException(400)`, che `ResponseEntityExceptionHandler` rende problem+json
- **Vincoli:** raggio massimo validato (es. ≤ 50 km) per evitare query-bomba; `limit` sempre presente; `BoundingBox` valida `min < max` e range lat/lon.

#### M4.2 — Prenotazioni rifugi (Pessimistic Lock)
**Problema:** due richieste concorrenti leggono "2 posti liberi" e prenotano entrambe → overbooking.
**Pattern:** serializzazione per rifugio con `SELECT … FOR UPDATE` sulla riga `refuges`, poi check di capacità **per notte**, nella stessa transazione.

- [x] `RefugeRepository`:
  - `@Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select r from Refuge r where r.id = :id") Optional<Refuge> findByIdForUpdate(UUID id)`
- [x] `BookingRepository`:
  - `int maxNightlyOccupancy(UUID refugeId, LocalDate checkIn, LocalDate checkOut)` → nativa: per ogni notte di `generate_series(checkIn, checkOut - 1 day)` somma `guests` delle prenotazioni `CONFIRMED` che la coprono; ritorna il **massimo** (`COALESCE(…, 0)`)
  - `Optional<Booking> findByIdAndUserId(UUID id, UUID userId)`
  - `Optional<Booking> findByUserIdAndIdempotencyKey(UUID userId, UUID key)`
- [x] `RefugeBookingService` (web in M5.2: `RefugeController`, `BookingController`; il 428 per `Idempotency-Key`/`If-Match` mancanti è in `GlobalExceptionHandler.handleServletRequestBindingException`):
  - `@Transactional @PreAuthorize("hasRole('HIKER')") BookingResult book(UUID userId, UUID idempotencyKey, BookingCommand cmd)` → `BookingResult(BookingView booking, boolean created)`: `created = false` per un retry, il controller risponde 200 invece di 201:
    1. `findByIdForUpdate` sul rifugio (il lock viene **prima** della ricerca della chiave)
    2. `findByUserIdAndIdempotencyKey` → se esiste: stessa richiesta (`Booking.isSameRequest`: rifugio, date, ospiti) → restituisci quella prenotazione (retry del client, D12); body diverso → `IdempotencyKeyReusedException` (422)
    3. validazione delle date → `maxNightlyOccupancy + guests > capacity` ⇒ `CapacityExceededException` (409) → save
    - **Perché il lock prima della chiave:** due retry simultanei sullo stesso rifugio si mettono in fila sul lock, e il secondo trova la riga del primo (in READ COMMITTED ogni statement vede i commit precedenti). Cercando la chiave prima del lock, entrambi la vedrebbero assente e il secondo finirebbe sul vincolo `UNIQUE` (409 invece della prenotazione). Il vincolo resta come rete di sicurezza per la stessa chiave su rifugi diversi.
    - La chiave si cerca **prima** della validazione delle date: un retry arrivato quando il check-in è già passato restituisce comunque la prenotazione.
    - `CapacityExceededException` e `IdempotencyKeyReusedException` stanno in `shared/domain/exception`, con handler in `GlobalExceptionHandler` (lo shared non dipende dalle feature).
  - `void cancel(UUID userId, UUID bookingId)`: `findByIdAndUserId` (404 se non tuo, non 403: non riveli l'esistenza)
  - `AvailabilityView availability(UUID refugeId, LocalDate from, LocalDate to)` (read-only, senza lock; stesse regole di date della prenotazione: `from` non nel passato, `to > from`, max 14 notti → 422)
  - Letture e gestione: `getRefuge`, `findNearby(lon, lat, radius, limit)` (raggio ≤ 50 km e `limit` ≤ 50, come sentieri e POI), `getUserBookings`, `getBooking(userId, bookingId)` (404 se non tua, come `cancel`); `createRefuge` (PARK_MANAGER; il `managerId` è l'utente corrente, **non** arriva dal body) e `updateCapacity(actorId, actorIsAdmin, refugeId, capacity)` (PARK_MANAGER; dopo il lock, solo il gestore del rifugio o un ADMIN, altrimenti `AccessDeniedException` → 403; `findByIdForUpdate`: non si sovrappone a una prenotazione in corso)
  - Le view (`RefugeView`, `BookingView`, `AvailabilityView`) non contengono geometrie JTS: `RefugeView.from(refuge, GeometryMapper)` con `GeoPointDto`
  - ~~Limite noto~~ chiuso in M7.7: `updateCapacity` sotto gli ospiti già confermati → 409 `capacity-exceeded`
  - ~~Limite noto: `GET /bookings/my` senza paginazione~~ → paginato in M7.3 (`PagedModel`, sort in whitelist)
- **Perché per notte:** sommare tutte le prenotazioni che si sovrappongono al range sovrastima (due prenotazioni in notti diverse non si sommano).
- **Timeout:** `lock_timeout = 3s` (M0.3) → `PessimisticLockingFailureException` → 409 `resource-busy` + `Retry-After` (fatto in `GlobalExceptionHandler`).
- Limite noto: il lock sulla riga del rifugio serializza tutte le prenotazioni di quel rifugio. Va bene per decine di prenotazioni al secondo per rifugio; oltre quella soglia servirebbe una tabella `refuge_night_availability` con lock per notte.

#### M4.3 — Allerte SOS (Pessimistic Lock + evento asincrono)
- [x] `SosAlertRepository`: `findByIdForUpdate` e `findByIdAndHikerIdForUpdate` (`PESSIMISTIC_WRITE`; il secondo dà 404 per l'allerta di un altro); `findByStatusIn(…, Pageable)` con `@EntityGraph` sulla squadra; `lockHiker(long)` (`pg_advisory_xact_lock`); `findNearbyActive`; `findUnnotifiedCreatedBefore`, `markNotified`, `anonymizeClosedBefore` (native)
- [x] `RescueTeamRepository`: `findByIdForUpdate` (`PESSIMISTIC_WRITE`), `findAvailableNearby`
- [x] `SosService`:
  - `SosRaiseResult raiseSos(UUID hikerId, @Nullable UUID idempotencyKey, RaiseSosCommand)` (HIKER). **Un SOS non si rifiuta mai:** advisory lock per escursionista → stessa chiave (D12) o allerta già attiva → restituisce quella (`created = false`, 200); altrimenti crea e pubblica `SosAlertRaisedEvent(alertId, lon, lat, raisedAt)`. L'advisory lock serve perché non c'è una riga da bloccare: senza, due richieste simultanee creerebbero due allerte
  - `updateLiveLocation` / `cancelSos`: solo il proprietario (404 altrimenti), con lock
  - `dispatchTeam(operatorId, alertId, cmd)` → **ordine dei lock fisso: prima alert, poi team**; `resolveAlert` e `cancelSos` bloccano anche la squadra assegnata, sempre dopo l'allerta
  - `getAlert` con `@PostAuthorize` (operatori o proprietario: la `Location` del POST punta lì); `findActiveAlerts(Pageable)`; `findActiveNearby` (raggio ≤ 100 km)
  - squadre: `createTeam` (**solo ADMIN**), `getTeam`, `findAvailableTeamsNearby` (RESCUE_OPERATOR)
- [x] `AsyncConfig`: bean `sosNotificationExecutor` → core 4, max 8, queue 100, `CallerRunsPolicy` (un SOS non si scarta mai), prefix `sos-notify-`, attesa dei task allo shutdown, `TaskDecorator` che propaga l'MDC. Nessun executor dichiarato nelle feature
- [x] `SosNotificationListener`: `@Async("sosNotificationExecutor") @TransactionalEventListener(AFTER_COMMIT)` → `deliver(event)`: notifica (per ora mock; log **senza** coordinate né note mediche), poi `markNotified` (`UPDATE … WHERE id = ? AND notified_at IS NULL`)
- [x] **Recupero delle notifiche perse** (`SosNotificationRecovery`): `@Scheduled(fixedDelay = 30s)` rilancia `deliver` per le allerte attive con `notified_at IS NULL` e `created_at < now - 60s` (max 100 per giro). La notifica può partire due volte: chi la riceve deve tollerare i duplicati. Versione minima del *transactional outbox*
- [x] **Conservazione (GDPR)** (`SosDataRetentionJob`, 04:00 UTC): 90 giorni dopo `closed_at` la posizione si arrotonda a 0.01° (~1 km, `ST_SnapToGrid`) e le note mediche si cancellano; `anonymized_at` evita di ripassare sulle stesse righe
- [x] Rate limit: `POST /api/v1/sos` è escluso da `RateLimitFilter` (un SOS non riceve mai 429; l'abuso resta limitato perché il raise restituisce l'allerta attiva)
- **Vincoli:** `@Async` funziona solo se la chiamata passa dal proxy (non da `this.metodo()`); l'evento trasporta **dati**, non entità JPA né geometrie JTS.
- In alternativa al lock pessimistico basterebbe un `UPDATE … WHERE id=? AND status='ACTIVE'` condizionale. Il lock resta perché lo richiedi nelle specifiche e perché `dispatchTeam` tocca due righe.

#### M4.4 — Ticket di manutenzione (Optimistic Lock + cache)
- [x] `MaintenanceTicketRepository`: `findByTrailIdOrderByCreatedAtDesc(UUID trailId)`; `findByIdWithDetails` (fetch di trail e refuge); `searchTickets(status, priority, assignedTo, Pageable)` con `@EntityGraph` su trail e refuge (niente N+1 sui nomi)
- [x] `MaintenanceService` (`@PreAuthorize("hasRole('PARK_MANAGER')")` a livello di classe):
  - `TicketView createTicket(CreateMaintenanceTicketCommand)`: **esattamente uno** tra `trailId`, `refugeId`, `hazardReportId` (422 altrimenti); le entità arrivano da `TrailService.getTrailOrThrow`, `RefugeBookingService.getRefugeOrThrow`, `HazardReportService.getHazardOrThrow` (mai dai repository di altre feature); `saveAndFlush` prima del DTO
  - `List<TicketView> byTrail(UUID trailId)` → `@Cacheable("maintenance-by-trail")`, 404 se il sentiero non esiste
  - `getTicket`, `findTickets(TicketQuery, Pageable)`
  - `updateDetails` / `assignTicket` / `changeStatus(UUID id, long expectedVersion, …)`:
    1. carica il ticket
    2. **`if (expectedVersion != ticket.getVersion()) throw new OptimisticConflictException(...)`**: JPA usa la versione dell'entità caricata, non quella del client; senza questo check il lost update tra GET e PATCH del client non viene rilevato
    3. transizione sull'entità: `@Version` protegge la finestra load→commit
    4. `flush` prima del DTO (la version nuova va nell'`ETag`)
  - evict: `@CacheEvict(key = "#result.trailId()", condition = "#result.trailId() != null")` su ogni modifica (il sentiero di un ticket non cambia; i ticket di un solo rifugio non sono in cache)
  - l'assegnatario deve essere un utente attivo: `UserQueryService.isActiveUser` (identity), altrimenti 404
- `CacheConfig`:
  - [x] `RedisCacheManager` con **`.transactionAware()`**: put/evict avvengono dopo il commit (altrimenti un evict prima del commit + una lettura concorrente rimette in cache il dato vecchio)
  - [x] helper `CacheConfig.typed(...)` per un serializer JSON **tipizzato per cache**, senza *default typing* globale (rischio deserialization gadget); `disableCreateOnMissingCache()`: una cache non registrata fallisce invece di usare il serializer JDK
  - registrare le cache con `typed(...)` quando nascono i DTO, con un `RedisCacheManagerBuilderCustomizer` **nella feature** (`<feature>/infrastructure/cache`); prefisso chiavi `gs:cache:`:
    - [x] `trails` → `TrailDetail` (10 min), in `TrailCacheConfig`. Test: `TrailDetailCacheSerializationTest` (round-trip con lo stesso serializer)
    - [x] `maintenance-by-trail` → `List<TicketView>` (5 min), in `MaintenanceCacheConfig` (tipo costruito con `constructCollectionType`). Test di round-trip in `MaintenanceTicketTest`
- **Si cachano solo DTO record**, mai entità (proxy lazy + `@Version` non serializzabili in modo sensato).

**Checkpoint M4 (manuale, i test automatici arrivano in M6):**
- [x] `findNearby` con un punto a 100 m dal sentiero → lo trova con r=200, non con r=50 (`TrailSpatialQueryIT`)
- [x] Dopo un GET trail `gs:cache:trails::<id>` presente (TTL 600 s, valore JSON); dopo `PATCH /status` sparita; il GET successivo rilegge dal DB e rimette in cache (verificato dal vivo il 28/09)
- [x] Il log mostra `sos-notify-1` che gestisce l'evento dopo il commit, fuori dal thread della richiesta (`http-nio-*`), con lo **stesso `traceId`** (MDC propagato dal `TaskDecorator`); `notified_at` scritto 8 ms dopo `created_at` (verificato dal vivo il 28/09)
- [x] Due `POST /sos` con la stessa `Idempotency-Key` → una sola allerta, stessa risposta (`IdempotencyIT`)
- [x] Due `POST /bookings` con la stessa `Idempotency-Key` → 201 poi 200 con la stessa prenotazione, una sola riga; stessa chiave con body diverso → 422 (`IdempotencyIT`)
- [x] Allerta con `notified_at` NULL più vecchia di 60 s → il job la notifica una sola volta (`SosNotificationRecoveryIT`)

---

### Milestone 5 — API layer & gestione errori

#### M5.1 — `GlobalExceptionHandler` (RFC 7807)
**Pattern:** `@RestControllerAdvice` che estende `ResponseEntityExceptionHandler` (gestisce già 400/405/415 di Spring MVC in formato `ProblemDetail`).
- [x] `ProblemTypes`: costanti `URI` (`https://geosentinel.dev/problems/<slug>`), una per categoria
- [x] Ogni risposta: `type`, `title`, `status`, `detail`, `instance` (path) + properties `timestamp`, `traceId` (letto dall'MDC, popolato da Micrometer Tracing: vedi M0.1). Verificato: 404 dall'handler e 401 dal filtro hanno entrambi `traceId`

Stato: in `GlobalExceptionHandler` sono gestite tutte le righe, comprese le eccezioni dei media.

| Eccezione | Status | type slug |
|---|---|---|
| `MethodArgumentNotValidException` (override di `handleMethodArgumentNotValid`) | 400 | `validation-error` + property `errors: [{field, message}]` |
| `ConstraintViolationException` | 400 | `validation-error` |
| `ResourceNotFoundException` | 404 | `not-found` |
| `BusinessRuleViolationException` | 422 | `business-rule` |
| `CapacityExceededException`, `AlertAlreadyTakenException` | 409 | `capacity-exceeded` / `alert-already-taken` |
| `OptimisticConflictException`, `OptimisticLockingFailureException` | 409 | `concurrent-modification` |
| `PessimisticLockingFailureException` | 409 + `Retry-After` | `resource-busy` |
| `DataIntegrityViolationException` | 409 | `conflict` (**senza** nome del constraint nel detail) |
| `IdempotencyKeyReusedException` (stessa chiave, body diverso) | 422 | `idempotency-key-reused` |
| Header obbligatorio mancante (`If-Match`, `Idempotency-Key` sulle prenotazioni) (fatto: override di `handleServletRequestBindingException` per `MissingRequestHeaderException` sugli header in `PRECONDITION_HEADERS`; gli altri header mancanti restano 400) | 428 | `precondition-required` |
| `MediaRejectedException` (motivo `UNSUPPORTED_TYPE` / `TOO_LARGE` / `QUOTA_EXCEEDED`) | 415 / 413 / 422 | `media-unsupported-type` / `media-payload-too-large` / `media-quota-exceeded` |
| `StorageUnavailableException` | 503 + `Retry-After` | `storage-unavailable` (detail generico: il messaggio di MinIO può contenere host e bucket interni) |
| `AccessDeniedException` / `AuthorizationDeniedException` (da `@PreAuthorize`) | 403 | `forbidden` |
| `AuthenticationException` (credenziali o refresh token non validi, lanciati dai service) | 401 | `unauthorized` |
| `RateLimitExceededException` (limite per account sul login) | 429 + `Retry-After` | `rate-limit-exceeded` |
| `AccountManagedException` (`DELETE /users/me` del personale, M7.2) | 409 | `account-managed` |
| `AgeRequirementNotMetException` (registrazione sotto `geosentinel.registration.min-age`, M7.2.1) | 422 | `age-requirement-not-met` (detail generico, senza la soglia) |
| `InvalidResetCodeException` (codice sbagliato, scaduto, già usato o tentativi finiti, M7.2.2) | 422 | `invalid-reset-code` (un solo detail per tutti i motivi) |
| `IdentityProviderUnavailableException` (chiavi pubbliche di Google non scaricabili, M7.2.3) | 503 + `Retry-After: 5` | `identity-provider-unavailable` |
| `BirthDateRequiredException` (primo accesso Google senza `birthDate`, M7.2.3) | 422 | `birth-date-required` |
| `Exception` (fallback) | 500 | `internal-error`, detail generico, log con `traceId`, **mai** stack trace |

**Trappola:** le eccezioni di `@PreAuthorize` sono lanciate dentro l'invocazione del controller e quindi **arrivano** all'advice. Senza un handler dedicato le prende il fallback `Exception` → 500 invece di 403.

#### M5.2 — Controller e DTO
**Pattern:** controller *thin*: `@Valid` → service → mapper → `ResponseEntity`. `201 Created` con header `Location`. Paginazione con `Pageable` + wrapper `PagedModel`, e **whitelist dei campi di `?sort=`** nel controller (400 altrimenti): il sort del client finisce nell'`ORDER BY` e un campo sconosciuto diventerebbe un 500 (vedi `MaintenanceController.checkSortable`). Niente enum salvati come stringa tra i campi ordinabili: si ordinerebbero in ordine alfabetico (per questo `priority` è escluso).

DTO comuni:
- [x] `GeoPointDto(@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat, @NotNull @DecimalMin("-180") @DecimalMax("180") Double lon)`
- [x] `GeoJsonLineString(String type /* "LineString" */, List<List<Double>> coordinates /* [lon, lat] */)`: validato nel costruttore (≥ 2 punti, coppie di 2, range lon/lat). `List<List<Double>>` e non `List<double[]>`: gli array non hanno `equals` per valore e si validano male con JSR-380.
- [x] `GeometryMapper` (MapStruct `@Mapper` con metodi `default`): `Point toPoint(GeoPointDto)`, `GeoPointDto toDto(Point)`, `LineString toLineString(GeoJsonLineString)`, `GeoJsonLineString toDto(LineString)`; usa il bean `GeometryFactory`
- [x] Validazione cross-field: **non** con `@AssertTrue` nel DTO per le prenotazioni. Le date (`checkIn` non nel passato, `checkOut > checkIn`, max 14 notti) le valida il service (422) **dopo** la ricerca della `Idempotency-Key`: un controllo nel DTO (es. `@FutureOrPresent`) farebbe fallire con 400 il retry di una prenotazione già creata, e userebbe il fuso della JVM invece del `Clock` UTC. `@AssertTrue` resta utile per regole cross-field che non dipendono dal tempo

Endpoint:

| Metodo & path | Ruolo | Note |
|---|---|---|
| `GET /api/v1/trails/{id}` | public | GeoJSON del path |
| `GET /api/v1/trails/nearby?lat&lon&radius&limit` | public | `radius ≤ 50000` |
| `GET /api/v1/trails?bbox=minLon,minLat,maxLon,maxLat` | public | |
| `POST /api/v1/trails` · `PUT /{id}` · `PATCH /{id}/status` | PARK_MANAGER | |
| `GET /api/v1/pois/{id}` · `/nearby` · `/trail/{trailId}` | public | `limit ≤ 50`; `/trail/{id}` → 404 se il sentiero non esiste |
| `POST /api/v1/hazards` | HIKER | |
| `GET /api/v1/hazards/{id}` | auth | `REJECTED` solo per PARK_MANAGER o per chi l'ha segnalata |
| `GET /api/v1/hazards/trail/{trailId}` | auth | buffer 100 m. **Non** sotto `/trails/**`: lì le GET sono `permitAll` e le segnalazioni diventerebbero pubbliche |
| `PATCH /api/v1/hazards/{id}/status` | PARK_MANAGER | |
| `GET /api/v1/refuges/{id}/availability?from&to` | auth | |
| `GET /api/v1/refuges/{id}` · `/nearby?lon&lat&radius&limit` | auth | `radius ≤ 50000`, `limit ≤ 50` |
| `POST /api/v1/refuges` | PARK_MANAGER | 201 + `Location`; il gestore (`managerId`) è chi lo crea, non arriva dal body |
| `POST /api/v1/bookings` (`refugeId` nel body) | HIKER | 201 + `Location`; 409 se pieno; **`Idempotency-Key` (UUID) obbligatorio** → 428 se manca, 400 se non è un UUID; retry con la stessa chiave → 200 con la prenotazione esistente (`BookingResult.created`) |
| `GET /api/v1/bookings/my` (`PagedModel`, M7.3) · `GET /api/v1/bookings/{id}` | owner | 404 per una prenotazione altrui; sort solo `checkIn`/`checkOut`/`createdAt` |
| `DELETE /api/v1/bookings/{id}` | owner | 204 |
| `GET /api/v1/users/me` · `PATCH /api/v1/users/me` (M7.2) | authenticated | profilo (`UserProfileResponse`); il PATCH cambia `displayName` e restituisce il profilo |
| `POST /api/v1/users/me/password` (M7.2) | authenticated | 200 + nuovi token, tutte le altre sessioni revocate; password attuale sbagliata → 422 |
| `DELETE /api/v1/users/me` (M7.2) | HIKER | 204, anonimizzazione; personale → 409 `account-managed` |
| `POST /api/v1/auth/register` (M7.2.1) | public | `birthDate` obbligatoria; sotto i 14 anni → 422 `age-requirement-not-met` |
| `POST /api/v1/auth/password-reset/request` (M7.2.2) | public | sempre 204, anche per un'email sconosciuta; 3 richieste all'ora per email → 429 |
| `POST /api/v1/auth/password-reset/confirm` (M7.2.2) | public | 204, tutte le sessioni chiuse; codice non valido → 422 `invalid-reset-code` |
| `POST /api/v1/auth/google` (M7.2.3) | public | `{idToken, birthDate?}`; 201 account nuovo, 200 esistente; 401 token non valido; 422 email non verificata, età, account già collegato a un altro Google; 409 personale; 503 Google irraggiungibile |
| `PATCH /api/v1/refuges/{id}/capacity` | PARK_MANAGER **gestore del rifugio**, o ADMIN | capacità; un altro PARK_MANAGER → 403 |
| `POST /api/v1/maintenance-tickets` (`trailId` / `refugeId` / `hazardReportId` nel body, esattamente uno) | PARK_MANAGER | 201 + `Location` + `ETag` |
| `GET /api/v1/maintenance-tickets/{id}` · `?status&priority&assignedTo` (paginato, `PagedModel`) | PARK_MANAGER | `ETag` sul singolo |
| `GET /api/v1/maintenance-tickets/trail/{trailId}` | PARK_MANAGER | cached; **non** sotto `/trails/**` (GET `permitAll`: un anonimo avrebbe 403 invece di 401) |
| `PUT /api/v1/maintenance-tickets/{id}` · `PATCH /{id}/assign` · `PATCH /{id}/status` | PARK_MANAGER | **`If-Match: "<version>"` obbligatorio** → 428 se manca, 400 se non è un numero, 409 se vecchia; risposta con `ETag`, `version` non nel body |
| `POST /api/v1/sos` | HIKER | 201 + `Location`; `Idempotency-Key` facoltativo (mai rifiutare un SOS); retry o allerta già attiva → 200 con l'allerta esistente; nessun rate limit |
| `PUT /api/v1/sos/{id}/location` | owner | 404 per un'allerta altrui |
| `DELETE /api/v1/sos/{id}` | owner | 204 |
| `GET /api/v1/sos/active` | owner | 404 se nessuna allerta attiva |
| `GET /api/v1/sos/{id}` | owner / RESCUE_OPERATOR | |
| `GET /api/v1/sos` (attive, `PagedModel`) · `/nearby?lon&lat&radius&limit` | RESCUE_OPERATOR | sort solo `createdAt`/`updatedAt`; `radius ≤ 100000` |
| `PATCH /api/v1/sos/{id}/dispatch` `{teamId}` | RESCUE_OPERATOR | 409 `alert-already-taken` se una squadra è già stata inviata |
| `PATCH /api/v1/sos/{id}/resolve` | RESCUE_OPERATOR | libera la squadra |
| `POST /api/v1/rescue-teams` | ADMIN | 201 + `Location` |
| `GET /api/v1/rescue-teams/{id}` · `/available-nearby?lon&lat&radius&limit` | RESCUE_OPERATOR | |
| `POST /api/v1/media/upload-requests` | auth (target `TRAIL` solo PARK_MANAGER; `HAZARD_REPORT` solo il segnalatore) | 201 + `Location`; risponde `uploadUrl` + `formFields` (POST policy); 415 / 413 / 422 quota |
| `POST /api/v1/media/{id}/confirm` | owner | `READY` o `QUARANTINED` nel body; 404 se non tuo |
| `GET /api/v1/media/{id}` · `/{id}/download-url` | owner, o chiunque se `READY` e allegato a un'entità visibile | 404 altrimenti; download con `Content-Disposition: attachment` |
| `GET /api/v1/media/attached?entityType&entityId` | auth | solo `READY`; 404 per una segnalazione non visibile |
| `GET /api/v1/media/my` | auth | `PagedModel`, sort solo `createdAt`/`sizeBytes` |
| `DELETE /api/v1/media/{id}` | owner o ADMIN | 204 |
| `POST /api/v1/devices` `{token, platform}` (M7.4) | authenticated | 204; upsert: un token già registrato passa all'utente corrente |
| `DELETE /api/v1/devices/{token}` (M7.4) | authenticated | 204 idempotente; il token di un altro utente non si tocca |

Mapping: i service restituiscono view (`from(entity, GeometryMapper)`, vedi M4.1); il web ha i suoi record di request e **response** e un mapper MapStruct per feature (`TrailMapper`, `RefugeMapper`, `MaintenanceMapper`, `SosMapper`, `MediaMapper`, `uses = GeometryMapper.class`) per request → command e view → response. La response separata decide cosa esce dall'API: `HazardResponse` non espone `reporterId` (dato personale), `TrailDetailResponse` non espone `version` (va nell'`ETag` quando servirà), `TicketResponse` nemmeno (è nell'`ETag`).

Validazione dei parametri: niente `@Validated` sui controller. Spring MVC valida già da solo `@RequestParam`/`@PathVariable` annotati (`HandlerMethodValidationException`, gestita in `GlobalExceptionHandler`); con `@Validated` si aggiungerebbe un proxy AOP che valida una seconda volta.

#### M5.3 — OpenAPI
- [x] `OpenApiConfig`: `@SecurityScheme(name = "bearerAuth", type = HTTP, scheme = "bearer", bearerFormat = "JWT")`, info del progetto
- [x] `@Tag` per controller (già presenti); risposte di errore con schema `ProblemDetail` (`application/problem+json`) aggiunte da un solo `OpenApiCustomizer` in `OpenApiConfig`, invece di `@ApiResponse` ripetute: 400, 429 e 500 ovunque; 401/403 sulle operazioni con `bearerAuth`; 404 sui path con `{…}`; 409 sulle scritture autenticate. Le risposte già dichiarate (`AuthController`) restano. Ogni rotta protetta deve dichiarare `security = @SecurityRequirement(name = "bearerAuth")`: senza, Swagger non manda il token (mancava sulle 3 GET di `RefugeController`)
- [x] Docs disabilitate fuori da `local` (`springdoc.api-docs.enabled: false` nel profilo base)
- [x] Da M7.1 il documento è il contratto del client: ogni `@Operation` ha un `operationId` (verbo + risorsa), i campi mai null dei `*Response` hanno `@Schema(requiredMode = REQUIRED)`, ogni `Pageable` ha `@ParameterObject`. Lo controlla `OpenApiContractIT` contro `docs/openapi.json`

**Checkpoint M5:**
- [x] Swagger UI su `/swagger-ui.html`: "Authorize" con il token di `hiker@` → `GET /refuges/{id}` parte con `Authorization: Bearer` e risponde 200 (verificato nel browser il 28/09; senza token 401)
- [x] Body malformato → 400 con `errors[]`; lat=200 → 400 (`ProblemDetailContractIT`)
- [x] PATCH ticket senza `If-Match` → 428 (`MaintenanceControllerTest`); con versione vecchia → 409 (`MaintenanceOptimisticLockIT`)
- [x] `POST /bookings` senza `Idempotency-Key` → 428; non UUID → 400 (`BookingControllerTest`)
- [x] **Nessuna** risposta di errore con `Content-Type` diverso da `application/problem+json` (`ProblemDetailContractIT`: 400/401/403/404/409/428/429, tutti con `traceId`; dai filtri arriva anche `;charset=UTF-8`)

---

### Milestone 6 — QA & integration testing

#### M6.1 — `AbstractIntegrationTest`
**Pattern:** *singleton containers*: container `static`, avviati una volta per JVM, condivisi da tutte le classi IT. Così il context cache di Spring resta valido e la suite resta veloce.
- [x] `@SpringBootTest(webEnvironment = RANDOM_PORT)`, `@ActiveProfiles("test")`
- [x] `PostgreSQLContainer` (Testcontainers 2: `org.testcontainers.postgresql`, non generico) con `postgis/postgis:16-3.4-alpine` + `asCompatibleSubstituteFor("postgres")`; proprietà via `@DynamicPropertySource`
- [x] Redis: `GenericContainer("redis:7.2-alpine").withExposedPorts(6379)`
- [x] Avvio nel blocco `static` con `Startables.deepStart` (in parallelo; **non** `@Container`, che li fermerebbe a fine classe)
- [x] Pulizia: **`@BeforeEach`** (non `@AfterEach`: si parte puliti anche se il test precedente è morto) con `TRUNCATE … CASCADE` di tutte le tabelle + `FLUSHALL` Redis (azzera anche i bucket del rate limit). Niente `@Transactional` sui test
- [x] Helper: `obtainToken(Role)`, `createUser(Role)`, `call(...)` (HTTP vero sulla porta, serve alla concorrenza), `runConcurrently(n, task)` (partenza con `CountDownLatch`), fixture SQL `insertTrail/insertRefuge/insertTeam`, `isProblemJson`
- [x] `application-test.properties`: segreto JWT e chiavi MinIO finte, password Redis vuota (il `.env` locale non deve finire nei test). Rate limit: le policy sono costanti nel codice, quindi niente override: `FLUSHALL` prima di ogni test e ogni test resta sotto le 5 chiamate a `/auth`. Access token scaduto: firmato a mano in `AuthFlowIT`, niente `accessTtl` corto (un contesto in più)

#### M6.2 — Suite (ognuna = un file)
| Test | Cosa dimostra | Criterio |
|---|---|---|
| `MigrationIT` | Flyway V1–V7 + `ddl-auto=validate` su vero PostGIS | context carica |
| `TrailSpatialQueryIT` | `ST_DWithin` in **metri**, `ST_Intersects` bbox, percorso semplificato | punto a ~100 m trovato con r=200, non con r=50; bbox che taglia il sentiero lo trova, una accanto no; **regressione lon/lat**: con coordinate invertite il test fallisce |
| `RefugeBookingConcurrencyIT` | nessun overbooking | capacity 10, **50 thread** × 1 posto stesse date, ognuno con la **sua** `Idempotency-Key` (con la stessa chiave e lo stesso utente sarebbe un retry, non una nuova prenotazione), `CountDownLatch` di partenza → **esattamente 10 successi, 40 × 409**, `maxNightlyOccupancy == 10` |
| `SosAssignmentConcurrencyIT` | invio esclusivo della squadra | 10 operatori concorrenti su un alert, ognuno con una squadra diversa → **1 successo, 9 × 409**; dispatch concorrente dello stesso team su 2 alert → 1 successo |
| `MaintenanceOptimisticLockIT` | lost update impedito | due update con la stessa `expectedVersion` → il secondo 409; versione finale = +1 |
| `AuthFlowIT` | ciclo token completo | register/login/refresh/reuse-detection/logout-blacklist/sessione assoluta scaduta/password > 72 byte → 400 (scenari del checkpoint M2) |
| `IdempotencyIT` | nessun duplicato sui retry | 10 thread con la stessa `Idempotency-Key` su `POST /sos` e su una prenotazione → **una sola riga** creata, **un** 201 e nove 200 con lo stesso id; stessa chiave con body diverso → 422 sulle prenotazioni, 200 con l'allerta esistente sugli SOS (mai rifiutati); dieci `POST /sos` **senza** chiave dallo stesso utente → una sola allerta (advisory lock) |
| `SosNotificationRecoveryIT` | nessun SOS senza notifica | allerta con `notified_at` NULL più vecchia di 60 s → il job la notifica; lanciato due volte → una sola notifica effettiva |
| `RateLimitIT` | 429 + `Retry-After` | N+1-esima richiesta bloccata |
| `ProblemDetailContractIT` | contratto errori | 400/401/403/404/409/429 → `application/problem+json` con `type/title/status/instance` |
| Unit: `AuthServiceLoginLimitTest`, `AuthServiceLogoutTest`, `RefugeBookingServiceTest`, `MediaServiceTest`, `SosAlertTest` | logica pura con Mockito | nessun container. `AuthServiceLoginLimitTest` verifica che con email inesistente `passwordEncoder.matches` venga **comunque** chiamato (tempo costante); `MediaServiceTest` copre i magic bytes |

Pattern del test di concorrenza (da scrivere tu): `ExecutorService` a N thread, `CountDownLatch ready/start`, ogni task chiama il **service** (non il repository) e registra successo/eccezione in collezioni thread-safe; `invokeAll` + asserzioni sui conteggi. Esegui ogni test di concorrenza **almeno 5 volte** di fila (`@RepeatedTest(5)`): se passa solo a volte, hai una race.

Opzionali, da aggiungere quando servono (`MediaUploadIT` fatto in M7.5): un test ArchUnit che fa rispettare le regole di dipendenza del §1 (utile se il team cresce); JaCoCo.

**Checkpoint M6 (Definition of Done del backend):**
- [x] `./mvnw verify` verde da zero con Docker attivo (41 unit + 63 IT, ~45 s; due esecuzioni consecutive verdi)
- [x] Test di concorrenza verdi 5/5 (`@RepeatedTest(5)`)
- [x] Nessun test usa H2 o database in memoria

---

### Milestone 7 — Backend per l'app mobile Kotlin Multiplatform (Android + iOS)

**Contesto:** non ci sarà un frontend web: l'unico client è un'app **Kotlin Multiplatform** (Android e iOS, rete con Ktor, client generato dal documento OpenAPI). Conseguenze già valide senza lavoro: **niente CORS** (lo usano solo i browser); refresh token **nel body JSON** (corretto per il mobile: l'app lo salva cifrato, Android Keystore / iOS Keychain).

Stato verificato il 28/09 su `/v3/api-docs` e sul codice (motiva i task sotto):
- 15 `operationId` con suffisso numerico (`create_4`, `getById_5`, …): nel client generato diventano `create4()`, e cambiano quando si aggiunge un controller
- nessuno schema di risposta ha `required`: in Kotlin ogni proprietà diventerebbe nullable
- nessuna rotta `/users`: l'app non può leggere il profilo né cancellare l'account (obbligatorio per App Store e Google Play)
- `MediaPolicy` accetta solo JPEG/PNG/WebP: la fotocamera di iPhone salva in HEIC
- rate limit di 5 req/min **per IP** su `/auth/**`: sulle reti mobili molti utenti escono con lo stesso IP (CGNAT degli operatori)

Ordine consigliato: M7.1 → M7.2 + M7.2.1 (stessa `V8`) → M7.3 (servono al client per partire) → M7.4 → M7.5 → M7.6 → M7.7.

#### M7.1 — Contratto OpenAPI stabile per la generazione del client
**Obiettivo:** il client Kotlin si genera da `/v3/api-docs` (openapi-generator, `kotlin` + Ktor, o equivalente KMP) senza ritocchi a mano.
- [x] `operationId` esplicito e unico su ogni `@Operation` (es. `createBooking`, `getTrail`, `raiseSos`): verbo + risorsa, stabile nel tempo. Checkpoint automatico: un test che legge `/v3/api-docs` e fallisce se un `operationId` finisce con `_<numero>`
- [x] Campi delle **risposte** marcati obbligatori dove non sono mai null (`@Schema(requiredMode = REQUIRED)` sulle componenti dei record `*Response`, oppure nel `OpenApiCustomizer` a partire dai tipi primitivi e dagli id). Le request hanno già `@NotNull`/`@NotBlank`, che springdoc traduce in `required`
- [x] Enum pubblicati come enum nello schema (già così) e date come `format: date` / `date-time` (ISO-8601, `Instant` in UTC: in Kotlin `kotlinx.datetime.Instant` / `LocalDate`)
- [x] Documento OpenAPI versionato con uno **snapshot test**, non con `springdoc-openapi-maven-plugin` (il plugin vuole l'app accesa durante il build, quindi Postgres/Redis fuori da Testcontainers):
  - `shared/OpenApiContractIT` (estende `AbstractIntegrationTest`) legge `/v3/api-docs`, lo normalizza (JSON indentato, chiavi ordinate, `servers` rimosso: contiene la porta casuale) e lo confronta con `docs/openapi.json`. Diverso → il test fallisce con il diff
  - `-Dopenapi.update=true` riscrive il file invece di confrontarlo (si lancia a mano dopo una modifica voluta alle API, poi si committa)
  - in `application-test.properties`: `springdoc.api-docs.enabled=true` (nel profilo base è spento: senza, il test riceve 404)
  - nello stesso test: nessun `operationId` che finisce con `_<numero>`
  - il progetto KMP genera il client da questo file, non da un server acceso
- [x] Catalogo degli errori per il client: gli slug di `ProblemTypes` sono stabili e documentati (tabella in M5.1): il client li mappa su una `sealed class` di errori, mai sul testo di `detail`

**Checkpoint:** generazione del client Kotlin dal file committato senza warning; nessun metodo con suffisso numerico; `TokenResponse.accessToken` non nullable nel codice generato.

**Fatto (29/09, scritto da Claude su richiesta), tutte le voci sopra:**
- 53 `operationId` espliciti; `@Schema(requiredMode = REQUIRED)` sulle componenti mai null dei record `*Response` (nullable solo quelle con colonna nullable nel DDL); nel customizer `required` su `ProblemDetail`, `FieldError` (item di `errors`, con `title` per il nome della classe generata), `PagedModel*` e `PageMetadata`; slug di `ProblemTypes` nella descrizione di `ProblemDetail.type` (letti per reflection, non un enum).
- `shared/OpenApiContractIT`: snapshot `docs/openapi.json` (`-Dopenapi.update=true` per riscriverlo), nessun `operationId` mancante/duplicato/`_<n>`, nessun oggetto in query.
- **Bug trovato:** `Pageable` senza `@ParameterObject` finiva nel contratto come un unico parametro `pageable` (oggetto): il client generato avrebbe mandato `?pageable=...` e Spring, che legge `page`/`size`/`sort`, avrebbe ignorato la paginazione. Corretto su `searchTickets`, `findMyMedia`, `findActiveSosAlerts`; ogni nuovo endpoint paginato usa `@ParameterObject @PageableDefault(...) Pageable`.
- Trappola: il pretty printer di Jackson usa `System.lineSeparator()` (`\r\n` su Windows): lo snapshot si normalizza a `\n` (anche `.gitattributes`), altrimenti rosso su Windows e verde in CI.
- Verificato: client generato con `openapi-generator` 7.x (`kotlin`, `--library multiplatform`, `dateLibrary=kotlinx-datetime`): 53 metodi con i nomi del contratto, nessun suffisso numerico, `TokenResponse.accessToken: String` non nullable, date `Instant`/`LocalDate`. Unico warning: "OpenAPI 3.1 support is still in beta" del generatore. `./mvnw clean verify` verde: 41 unit + 66 IT.
- Per l'app: gli enum generati sono rigidi (un valore nuovo lato server rompe la deserializzazione). Nel client `Json { ignoreUnknownKeys = true }`, e aggiungere valori agli enum delle risposte solo insieme a un aggiornamento dell'app.

#### M7.2 — Profilo utente e cancellazione dell'account
**Obiettivo:** l'app mostra e modifica il profilo; l'utente può cancellare l'account dall'app (**obbligatorio**: App Store Review Guideline 5.1.1(v); Google Play chiede anche un link web per la richiesta di cancellazione).
- [x] `identity/web/UserController` (`/api/v1/users/me`):
  - `GET` → `UserProfileResponse(id, email, displayName, role, createdAt)` (il JWT contiene solo `sub` e `roles`, niente dati personali)
  - `PATCH` → `UpdateProfileRequest(@NotBlank @Size(2..100) displayName)`
  - `POST /password` → `ChangePasswordRequest(currentPassword, @Size(min=12) @MaxUtf8Bytes(72) newPassword)`: verifica la password attuale, revoca tutte le famiglie di refresh token dell'utente
  - `DELETE` → 204: cancellazione dell'account (sotto)
- [x] `identity/application/UserAccountService`: `deleteAccount(UUID userId, Jwt accessToken)` in una transazione:
  - revoca refresh token (tutte le famiglie) + blacklist del `jti` corrente
  - anonimizzazione, non `DELETE` fisico: le FK (segnalazioni, prenotazioni, SOS, ticket) restano valide. `email` → `deleted-<uuid>@invalid`, `display_name` → `Utente cancellato`, `password_hash` → hash non verificabile, `enabled = false`, `deleted_at = now`
  - prenotazioni future `CONFIRMED` → `CANCELLED`; allerta SOS attiva → `CANCELLED`
  - media dell'utente: cancellati (riga + oggetto) tramite `MediaService`, non via repository (regola del §1). Un HIKER può caricare foto solo sulle sue segnalazioni, quindi sono dati suoi e non contenuto condiviso
  - segnalazioni di pericolo: restano (servono agli altri escursionisti), `reporter_id` punta all'utente anonimizzato
  - le altre feature espongono un metodo nel loro service (`RefugeBookingService.cancelAllFutureOf(userId)`, `SosService.cancelActiveOf(userId)`, `MediaService.deleteAllOf(userId)`): `identity` non usa i loro repository
- [x] **Self-service solo per `HIKER`.** `DELETE /users/me` con ruolo `PARK_MANAGER`, `RESCUE_OPERATOR` o `ADMIN` → 409 `account-managed` ("contact an administrator"). Motivo (pratica comune degli account aziendali, es. Google Workspace, Microsoft Entra): gli account del personale li crea e li chiude l'organizzazione, perché hanno in carico rifugi (`manager_id`), ticket assegnati, missioni e foto dei sentieri. L'obbligo degli store riguarda gli account che l'utente crea dall'app, cioè solo gli HIKER (la registrazione crea solo HIKER). La chiusura di un account del personale (riassegnazione di rifugi e ticket, poi anonimizzazione) è una funzione ADMIN, fuori da M7
  - nuovo slug `ACCOUNT_MANAGED` in `ProblemTypes` + eccezione in `shared/domain/exception` + handler 409
- [x] `V8__users_account.sql`: `users.deleted_at timestamptz NULL`, `users.age_confirmed_at timestamptz NULL` (vedi M7.2.1); `User.markDeleted(Instant now)` nel dominio
- [x] Login e refresh rifiutano un utente con `deleted_at` (già coperto da `enabled = false`: verificarlo in un test)

**Checkpoint:** `UserAccountIT`: dopo `DELETE /users/me` → login 401, refresh 401, access token corrente 401; prenotazione futura `CANCELLED`; email originale riutilizzabile per una nuova registrazione; `DELETE /users/me` con un token `PARK_MANAGER` → 409 `account-managed` e l'account resta attivo.

#### M7.2.1 — Età minima in registrazione (GDPR art. 8)
**Norma:** per i servizi della società dell'informazione il GDPR (art. 8) fissa a 16 anni l'età per acconsentire da soli, e ogni Stato può abbassarla fino a 13. In Italia è **14 anni** (art. 2-quinquies del Codice privacy, D.Lgs. 101/2018). Sotto quella soglia servirebbe il consenso verificato di un genitore: GeoSentinel non lo gestisce, quindi sotto i 14 anni non si registra.

Scelte (prassi delle linee guida ICO, *Age Appropriate Design Code*, e dell'EDPB):
- [x] **Age gate neutro:** `RegisterRequest.birthDate` (`@NotNull LocalDate`, ISO-8601). Mai una casella "ho almeno 14 anni": suggerisce la risposta. L'app mostra un campo data vuoto, senza indicare la soglia
- [x] **Minimizzazione (art. 5.1.c):** la data di nascita serve solo al controllo e **non si salva**. Si salva `users.age_confirmed_at` (quando il controllo è passato), che basta a dimostrare di averlo fatto (accountability, art. 5.2). Gli utenti del seed e quelli creati da un ADMIN restano con `NULL`
- [x] Controllo in `AuthService.register`, **prima** di ogni scrittura (del minore non resta nessun dato): `Period.between(birthDate, LocalDate.now(clock)).getYears() >= minAge`. La soglia con il `Clock`, non con un'annotazione sul DTO (fuso della JVM, come `@FutureOrPresent` sulle prenotazioni)
  - data nel futuro o mancante → 400 (`@NotNull @Past` sul DTO, `errors[]`): `@Past` usa il fuso della JVM, ma sbaglia solo su oggi/domani, che la soglia rifiuta comunque. Niente limite inferiore (1900): una data vecchia passa solo la soglia, come qualsiasi data adulta
  - età sotto la soglia → 422 `age-requirement-not-met`, `detail` generico ("registration is not available for this age") senza la soglia
- [x] Soglia configurabile: `geosentinel.registration.min-age=14`. Cambia da Stato a Stato (13–16), e un'apertura in altri paesi UE non richiede codice
- [x] Nuovo slug `AGE_REQUIREMENT_NOT_MET` in `ProblemTypes` + eccezione in `shared/domain/exception` + handler 422; catalogo degli errori di M7.1 aggiornato
- [x] Dopo un rifiuto l'app non permette di ripetere subito la registrazione con un'altra data: lo ricorda in locale. È compito dell'app, il backend non conserva nulla del tentativo

Fuori da M7: il consenso verificato dei genitori per i 13enni; le API di età degli store (iOS *Declared Age Range*, Google Play *Age Signals*). Si valutano lato app se le leggi USA sull'età negli store diventano rilevanti.

**Checkpoint:** `RegistrationAgeIT`: 14 anni compiuti oggi → 201 e `age_confirmed_at` valorizzato; un giorno prima del compleanno → 422 `age-requirement-not-met` e nessuna riga in `users`; data futura → 400; `birthDate` mancante → 400; nessuna colonna con la data di nascita nello schema.

**Fatto (29/09): M7.2 e M7.2.1 scritti dall'utente, revisionati e corretti da Claude su richiesta.**
- Non compilava: classi inesistenti (`booking.application`, `JwtTokenBlacklistService`, `RefreshTokenService`, `getFirstName`), `req`/`minAge`/`User.registerHiker` in `register`, `SosService.cancelActiveOf` con due parametri, `MediaService.deleteAllOf` con `markDeleted()`/`getBucketName()`, handler vuoti.
- Bug corretti:
  - `register` salvava l'utente due volte e prima del controllo sull'email;
  - `User.markDeleted`, `cancelAllFutureOf` e `cancelActiveOf` vuoti o senza effetto: niente anonimizzazione, prenotazioni e SOS non cancellati;
  - `UUID id(UUID id)` in `SosAlertRepository`: query derivata non valida, l'app non sarebbe partita;
  - password attuale sbagliata → `IllegalArgumentException` → 500: ora 422 (non 401, l'app crederebbe scaduto il token);
  - `@Size(max = 72)` contava caratteri: `@MaxUtf8Bytes(72)` su entrambe le password (anche la attuale, oltre 72 byte BCrypt lancia);
  - hash inutilizzabile di 73 byte (`UUID:UUID`) → BCrypt lancia → 500 sulla cancellazione: ora un solo UUID;
  - `birthDate` assente da `RegisterRequest`/`RegisterCommand`.
- Allineamenti: eccezioni che estendono `DomainException`, slug in `ProblemTypes`, DTO in `identity/web/dto/UserDtos` (non nel controller), `role` come enum, niente `@Validated` né import `*`, `@ResponseStatus(NO_CONTENT)` sul DELETE.
- Scelte: `changePassword` sta in `AuthService` e restituisce nuovi token (200 `TokenResponse`: tutte le sessioni revocate, l'app resta connessa, gli altri dispositivi no); `PATCH /users/me` restituisce il profilo (200); `deleteAccount` esegue prima tutto ciò che il rollback annulla, poi la blacklist del `jti` (Redis giù → rollback), per ultimi gli oggetti MinIO; nome anonimizzato `Deleted user`, email `deleted-<id>@invalid`.
- Test: `UserAccountIT` (4), `RegistrationAgeIT` (4); aggiornati `AuthFlowIT`, `MaxUtf8BytesTest`, i due unit test di `AuthService`, `MigrationIT` (V8). `docs/openapi.json` rigenerato. `./mvnw clean verify` verde: 41 unit + 74 IT.
- Limite noto: se MinIO fallisce a metà di `deleteAllOf`, gli oggetti già cancellati non tornano; la riprova della cancellazione è idempotente.

#### M7.2.2 — Reset della password con codice via email
> Aggiunta il 17/10, dopo M7: l'app non aveva modo di rientrare con una password dimenticata. Scritta dall'utente, revisionata e corretta da Claude su richiesta.

**Obiettivo:** chi ha dimenticato la password ne imposta una nuova dall'app con un codice ricevuto per email, senza rivelare quali email sono registrate.

**Perché un codice e non un link:** l'app è l'unico client (D13) e non esiste una pagina web su cui atterrare; un link richiederebbe deep link verificati (App Links / Universal Links). Il codice si copia nella stessa schermata della nuova password.

- [x] **Codice:** 16 caratteri dall'alfabeto di Crockford (senza `I L O U`), ~80 bit, mostrato come `XXXXXXXX-XXXXXXXX`. `PasswordResetCode.normalize` accetta minuscole, trattini, spazi e le lettere ambigue (`O → 0`, `I/L → 1`). Valido 15 minuti (`geosentinel.password-reset.ttl`), una sola volta, consumato dopo 5 errori (`max-attempts`)
- [x] `V13__password_reset_tokens.sql`: `id`, `user_id` FK (indice `(user_id, created_at DESC)`), `code_hash` (BCrypt con `{bcrypt}`, il codice in chiaro non si salva), `expires_at` (indice per la pulizia), `consumed_at`, `failed_attempts smallint CHECK >= 0`, `created_at`
- [x] **`POST /api/v1/auth/password-reset/request`** (`requestPasswordReset`) → sempre 204:
  - nel thread della richiesta solo il limite e l'evento `PasswordResetRequested(normalizedEmail)`: nessuna lettura del DB né BCrypt, così il tempo di risposta non dice se l'account esiste (`PasswordResetServiceTest`)
  - limite **per email** di 3 richieste all'ora (`RedisPasswordResetLimiter`, `rl:pwreset::<sha256>`, fail-closed), uguale per le email inesistenti: anche il 429 non rivela nulla
  - `PasswordResetMailListener` (`@Async("passwordResetMailExecutor")` + `@EventListener`) chiama `issueCode`, che in una transazione blocca l'utente, consuma i codici aperti, salva il nuovo e lo restituisce **dopo il commit**; poi spedisce. Un'email non parte mai per un codice non salvato
  - executor dedicato a un thread (FIFO, `MdcTaskDecorator` per il `traceId`), separato da `sosNotificationExecutor`: un SMTP lento non ritarda gli SOS
- [x] **`POST /api/v1/auth/password-reset/confirm`** (`confirmPasswordReset`) → 204 o 422 `invalid-reset-code`:
  - lock sull'utente (`findByIdForUpdate`), poi il codice aperto più recente: stesso ordine di `changePassword` (ADR-0021)
  - BCrypt **sempre**: hash fittizio se non c'è un codice aperto, segnaposto fisso al posto di un codice malformato (mai l'input grezzo: oltre 72 byte BCrypt lancia → 500)
  - un errore conta anche se la risposta è 422: `@Transactional(noRollbackFor = InvalidResetCodeException.class)`
  - codice giusto: consumato con tutti gli altri aperti, nuova password (`@Size(min = 12)`, `@MaxUtf8Bytes(72)`, come M7.2), refresh token revocati e `revokeAllIssuedUntil(userId, now)` (M7.7). Nessuna sessione nuova: l'app manda al login
  - limite per account sul login azzerato (`LoginAttemptLimiter.reset`): chi era bloccato dai tentativi sbagliati entra subito con la password nuova
- [x] **Email:** porta `PasswordResetMailer`, `SmtpPasswordResetMailer` (MIME UTF-8, testo semplice) se `geosentinel.mail.enabled=true`, altrimenti `LoggingPasswordResetMailer` (log senza email né codice). Configurazione `MAIL_*` nel `.env` → `spring.mail.*`, timeout SMTP di 5/10 s
  - `management.health.mail.enabled=false`: un SMTP giù non deve portare `/actuator/health` a 503 (proxy e compose darebbero morta l'app, SOS compresi)
  - sviluppo: Mailpit nel compose (`axllent/mailpit`, SMTP 1025, caselle su `http://localhost:8025`), acceso dal profilo `local` (Mailpit tolto il 23/11/2026: le email partono dall'SMTP del `.env`, es. Gmail)
- [x] Cancellazione dell'account: `UserAccountService.deleteAccount` cancella anche i codici (`PasswordResetTokenRepository.deleteAllOf`, regola di M7.2)
- [x] `PasswordResetCleanupJob` ogni notte alle 03:35 UTC: via i codici scaduti da più di un giorno

**Checkpoint:**
- [x] `PasswordResetIT` (10): flusso completo (vecchia password 401, nuova 200, access token e refresh token precedenti 401); codice valido una volta; email sconosciuta → 204 e nessuna riga; 5 errori salvati e codice consumato; codice malformato o di 96 byte → 422, non 500; una nuova richiesta invalida la precedente; codice scaduto → 422; quarta richiesta → 429 con `Retry-After`, anche per un'email inesistente; password debole → 400; codici cancellati con l'account e dal job; account bloccato dai login sbagliati sbloccato dal reset
- [x] `PasswordResetCodeTest`, `PasswordResetTokenTest`, `PasswordResetServiceTest`; `MigrationIT` con V13; `docs/openapi.json` rigenerato
- [x] dal vivo con Mailpit: l'email arriva (accentate corrette), codice in minuscolo accettato, nel log né email né codice, invio sul thread `pwreset-mail-1` con il `traceId` della richiesta
- [x] `./mvnw clean verify` verde: 51 unit + 152 IT

**Fatto (17/10).** Bug corretti nella review:
- l'app non partiva: `@Id` di `org.springframework.data.annotation` invece di `jakarta.persistence` in `PasswordResetToken`;
- nessun codice era mai valido: `expiresAt.isBefore(expiresAt)` (sempre falso) in `isUsable`;
- un codice malformato saltava BCrypt solo se esisteva un codice aperto: il tempo rivelava l'email; un codice di 32 caratteri accentati dava 500;
- `.env.example` con valori `//` (`MAIL_ENABLED=//` → nessun mailer, avvio fallito) e chiavi `MAIL_HOST/PORT/USER/PASSWORD` non collegate a `spring.mail.*`; nessun timeout SMTP;
- `/actuator/health` a 503 con l'SMTP spento (trovato da un test d'integrazione); tag di Mailpit segnaposto (`vX.Y.Z`); import di `infrastructure` nel listener; `@ResponseStatus(NO_CONTENT)` mancante (OpenAPI e client documentavano 200).

Limiti chiusi subito dopo (17/10, su richiesta): richiesta asincrona (tempo uguale con o senza account, BCrypt fuori dal thread HTTP), executor dedicato con `traceId`, limite sui login azzerato dal reset.

**SMTP vero (18/10, su richiesta):** `MAIL_SMTP_AUTH` e `MAIL_STARTTLS` (spenti di default, Mailpit invariato) →
`mail.smtp.auth`, `starttls.enable` e `starttls.required`: con un server vero lo STARTTLS è obbligatorio, così un
intermediario non può togliere il TLS e leggere le credenziali. Provato con Gmail (`smtp.gmail.com:587`, password per le
app, mittente = l'account): codice arrivato nella casella. Configurazione in `.env.example`; per tornare a Mailpit si
tolgono le righe `MAIL_*`. Gmail va bene per le prove (circa 500 email al giorno); per la pubblicazione serve un servizio
apposta con un dominio proprio.

**Limite noto:** se l'SMTP fallisce, l'utente non riceve il codice e non lo sa (risposta già 204); lo ritenta dall'app, entro il limite di 3 all'ora. Nessuna coda di reinvio: un codice vecchio non ha valore.

#### M7.2.3 — Login con Google (ID token nativo)
> Aggiunta il 17/10, decisione in ADR-0024. Scritta dall'utente, revisionata e corretta da Claude su richiesta il 18/10.

**Obiettivo:** entrare dall'app con l'account Google, senza browser e senza segreti Google nel backend.

- [x] **Flusso:** l'app ottiene l'ID token dal SDK (Credential Manager su Android, GoogleSignIn su iOS) e lo manda a **`POST /api/v1/auth/google`** (`loginWithGoogle`), body `{ idToken, birthDate? }`, risposta `TokenResponse`
- [x] **Verifica** (`GoogleIdTokenVerifier`, porta `GoogleIdentityVerifier`): `NimbusJwtDecoder` sulle chiavi di `https://www.googleapis.com/oauth2/v3/certs` (RS256, `exp`/`nbf` con 60 s di tolleranza, timeout di default di Spring Security), poi:
  - `iss` letto come stringa, `https://accounts.google.com` o `accounts.google.com` (`Jwt.getIssuer()` converte in URL e lancia sulla forma senza schema → 500);
  - `aud` tra i client ID di `GOOGLE_CLIENT_IDS` (vuota = ogni token rifiutato); `exp` obbligatorio; `sub` ed `email` presenti, email ≤ 254 caratteri;
  - chiavi non scaricabili (`RemoteKeySourceException` nella catena) → 503, ogni altro errore → 401;
  - il verificatore è un bean della porta, non un `JwtDecoder`: un secondo decoder romperebbe il resource server.
- [x] **`AuthService.loginWithGoogle`**, in quest'ordine:
  1. limite per account sul `sub` (`LoginAttemptLimiter`, chiave `sha256("google:" + sub)`);
  2. **email non verificata → 422, nulla creato né collegato** (altrimenti un Google con l'email non verificata della vittima crea l'account e resta collegato quando la vittima entra con il suo Google);
  3. advisory lock transazionale sull'email normalizzata (`UserIdentityRepository.lockEmail`, namespace 7002; 7001 è la quota dei media): primi accessi concorrenti in fila, nessun 500 dal vincolo `UNIQUE`;
  4. identità già collegata → sessione (utente bloccato con `findByIdForUpdate`, disabilitato → 401);
  5. email di un account esistente: personale → 409 `account-managed`; disabilitato → 401; già collegato a un altro Google → 422; altrimenti collegamento, `password_hash` azzerato, refresh token revocati e `revokeAllIssuedUntil(userId, now - 1 s)` (M7.7), nuova sessione;
  6. account nuovo: `birthDate` obbligatoria (422 se manca), stessa età minima di M7.2.1, `User.createHikerWithoutPassword`, nome da Google (2–100 caratteri, altrimenti "Escursionista") → 201.
- [x] `V14__google_identity.sql`: `users.password_hash` nullable; `user_identities` (`id`, `user_id` FK `ON DELETE CASCADE` con indice, `provider` con `CHECK`, `subject`, `email`, `linked_at`, `UNIQUE (provider, subject)`)
- [x] **Password assente:** il login con password fa comunque BCrypt sull'hash fittizio (stesso tempo, 401); `changePassword` → 422 (si passa dal reset via codice, M7.2.2); `UserProfileResponse.hasPassword` per l'app
- [x] Cancellazione dell'account: `UserIdentityRepository.deleteAllOf` (regola di M7.2; l'utente è anonimizzato, il `CASCADE` non scatta)

**Checkpoint:**
- [x] `GoogleIdTokenVerifierTest` (10): entrambi gli issuer, issuer estraneo, audience di un'altra app, client ID vuoto, `exp` ed email mancanti, `email_verified` assente, 503 contro 401
- [x] `GoogleLoginIT` (11): account creato senza password (201) poi 200 senza data; 422 senza `birthDate` e nessuna riga; email non verificata mai creata né collegata; collegamento di un HIKER e password che smette di valere; personale 409; seconda identità rifiutata; 10 primi accessi concorrenti → un account, `@RepeatedTest(5)`
- [x] `MigrationIT` con V14; `docs/openapi.json` rigenerato; `./mvnw clean verify` verde: 61 unit + 163 IT
- [x] client OAuth Web, Android (SHA-1 del debug) e iOS nella Google Cloud Console, Web e iOS in `GOOGLE_CLIENT_IDS` (18/10)
- [x] integrato nell'app KMP (18/10): Credential Manager su Android, SDK GoogleSignIn su iOS (vedi "Dopo M9" del suo piano)
- [x] (provato dall'utente il 22/12, Android e iPhone) dal vivo: primo accesso con un account Google vero (201, data di nascita), poi 200; su iPhone il bundle id riscritto da xtool deve combaciare con il client iOS

**Bug corretti nella review (18/10):** non compilava (`GoogleProperties.jwtSetUri` contro `jwkSetUri()`, import di `RemoteKeySourceException` dal package sbagliato, costruttore di `AuthService` nei test); presa dell'account con email non verificata nel caso "account nuovo"; seconda identità Google sullo stesso account; issuer senza schema → 500; doppio primo accesso → 500; token senza `exp` accettato; email oltre 254 caratteri → 500; il dominio importava `application.UserProfile`.

**Contratto corretto per l'app (18/10):** i tre 422 avevano tutti lo slug `business-rule`, quindi l'app non poteva capire quando chiedere la data di nascita senza leggere il `detail`. Ora la data mancante è 422 `birth-date-required` (`BirthDateRequiredException`, asserito in `GoogleLoginIT`); email non verificata e seconda identità restano `business-rule`. Guida all'API aggiornata (login Google, reset, slug `birth-date-required`, `invalid-reset-code`, `identity-provider-unavailable`), `docs/openapi.json` rigenerato.

**Non coperto (ADR-0024):** nonce, Apple e altri provider, collegamento volontario da un account già aperto.

#### M7.3 — Rete mobile: rate limit, compressione, timeout
- [x] **Rate limit su `/auth/**` adatto al CGNAT**, con tre policy configurabili invece di costanti (`@ConfigurationProperties` `geosentinel.rate-limit.*`, così `RateLimitIT` imposta i suoi valori), ognuna con il proprio prefisso di bucket:
  - `login-per-minute` = 30 per IP su login e register (fail-closed): il brute force lo ferma il limite **per account** (`RedisLoginAttemptLimiter`, 10 / 15 min), l'IP è solo un tetto contro gli abusi
  - `refresh-per-minute` = 120 per IP su `/auth/refresh` (bucket `rl:refresh:`). Il refresh ignora il bearer, quindi si conta sempre per IP. Il token opaco ha 256 bit (indovinarlo è impossibile) e la reuse detection copre il furto: qui il limite serve solo contro il flood, e sotto CGNAT molti telefoni fanno refresh insieme
  - `general-per-minute` = 60 per utente autenticato o per IP (invariato). L'app manda sempre il bearer, anche sulle GET pubbliche, così conta per utente e non per IP
  - `logout` resta nella policy di login ma è autenticato, quindi conta per utente
- [x] Compressione delle risposte JSON (risparmia dati mobili): `server.compression.enabled=true`, `mime-types=application/json,application/problem+json`, `min-response-size=1KB`
- [x] GET condizionali sulle rotte pubbliche dei sentieri (liste e GeoJSON possono pesare): `ShallowEtagHeaderFilter` su `/api/v1/trails/**` e `/api/v1/pois/**` → `304 Not Modified` con `If-None-Match`
- [x] `GET /bookings/my` paginato (`PagedModel`, sort in whitelist) come le altre liste: una lista che cresce non va scaricata tutta su mobile
- [x] Contratto dei retry per il client (documentato qui e nella descrizione OpenAPI): `429`, `409 resource-busy` e `503 storage-unavailable` portano `Retry-After` → il client aspetta quel tempo; `Idempotency-Key` generata **una volta per azione** e salvata finché l'azione non riceve una risposta definitiva (anche dopo la chiusura dell'app)
- [x] Contratto del refresh: una sola richiesta di refresh alla volta (il plugin `Auth` di Ktor con `bearer { refreshTokens { } }` la serializza). Due refresh paralleli con lo stesso token fanno scattare la reuse detection (M2.3) e chiudono la sessione: comportamento voluto, va scritto nel contratto

**Checkpoint:** 20 login con password errata da 20 account diversi dallo stesso IP → nessun 429; 11 login sbagliati sullo stesso account → 429; 50 refresh dallo stesso IP con token di utenti diversi → nessun 429; una GET da ~10 KB con `Accept-Encoding: gzip` torna compressa; seconda GET di un sentiero con `If-None-Match` → 304.

**Fatto (30/09, scritto da Claude su richiesta), tutte le voci sopra:**
- `identity/infrastructure/security/RateLimitProperties` (`geosentinel.rate-limit.login-per-minute=30`, `refresh-per-minute=120`, `general-per-minute=60`, `@Validated @Positive`); `RateLimitFilter` costruisce le tre policy dalla configurazione, bucket `rl:auth:`, `rl:refresh:`, `rl:`; login e refresh fail-closed, il resto fail-open. Il filtro gira dopo `BearerTokenAuthenticationFilter`: con il bearer anche le GET pubbliche contano per utente (verificato).
- Compressione in `application.properties` (`server.compression.*`).
- `shared/config/HttpCacheConfig`: `ShallowEtagHeaderFilter` su `/api/v1/trails/*` e `/api/v1/pois/*`. Due trappole:
  - Spring Security manda `Cache-Control: no-store` su tutto, e con `no-store` il filtro non genera l'ETag (e l'app non potrebbe conservare la risposta). In `SecurityConfig` il matcher `PUBLIC_CATALOG` (GET di trails/POI) riceve `Cache-Control: no-cache`; tutte le altre rotte restano `no-store` (`CacheControlHeadersWriter` sul matcher negato);
  - **Tomcat non comprime una risposta con ETag forte**: l'ETag è debole (`setWriteWeakETag(true)`), altrimenti le GET del catalogo non sarebbero mai gzip. `If-None-Match` usa il confronto debole, il 304 arriva anche dopo una risposta compressa.
- `GET /bookings/my` → `PagedModel<BookingResponse>`, `@ParameterObject @PageableDefault(size = 20, sort = "checkIn", DESC)`, whitelist `checkIn`, `checkOut`, `createdAt` (`status` escluso: ordine alfabetico). `BookingRepository.findByUserId(userId, Pageable)` al posto di `findByUserIdOrderByCheckInDesc`. **Cambio incompatibile per l'app** (da lista a pagina): il client va rigenerato.
- Contratti di retry, refresh e GET condizionale nella descrizione del documento OpenAPI (`info.description`); `Retry-After` su 429 / 409 `resource-busy` / 503 `storage-unavailable` era già presente. `docs/openapi.json` rigenerato.
- Test: `RateLimitIT` riscritto (i checkpoint sopra + bucket per utente + refresh che non consuma il bucket del login), `shared/MobileNetworkIT` (gzip di una risposta > 10 KB, 304, ETag nuovo dopo un cambio di stato, `no-store` sulle rotte personali, paginazione e sort 400), `RateLimitFilterTest` (policy per gruppo di rotte), `ProblemDetailContractIT` aggiornato. Helper `exhaustAuthRateLimit()` in `AbstractIntegrationTest`: si ferma quando il bucket è vuoto, non dopo N richieste (il bucket si ricarica durante il ciclo). `./mvnw clean verify` verde due volte: 42 unit + 85 IT.
- Nota: il checkpoint "50 refresh con token di utenti diversi" usa token casuali (401): il limite per IP non guarda il token, e 50 token veri richiederebbero 50 login.

#### M7.4 — Notifiche push (Firebase Cloud Messaging, anche per iOS)
**Obiettivo:** la notifica SOS oggi è solo un log. FCM consegna sia su Android sia su iOS (tramite APNs, configurato nella console Firebase).
- [x] Nuova feature `notification/`:
  - `domain/DeviceToken` (`id`, `userId`, `token varchar(4096) UNIQUE`, `platform ANDROID|IOS`, `lastSeenAt`), estende `AuditableEntity`
  - `application/port/PushNotifier`: `void send(Collection<String> tokens, PushMessage message)` → record `(String title, String body, Map<String,String> data)`
  - `application/DeviceService`: `register(userId, token, platform)` (upsert: lo stesso token passa all'utente che lo registra), `unregister(userId, token)`, `tokensOf(Collection<UUID> userIds)`
  - destinatari per ruolo: `notification` non conosce i ruoli e non usa `UserRepository`. `identity/application/UserQueryService.activeUserIdsWithRole(Role)` (solo `enabled`) → `DeviceService.tokensOf(ids)`. Niente ruolo copiato in `device_tokens` (diventerebbe vecchio al primo cambio di ruolo) e niente **topic FCM** per gli SOS: l'iscrizione al topic va gestita a ogni cambio di ruolo o logout, e un operatore disabilitato continuerebbe a ricevere gli allarmi. Invio diretto ai token con `sendEachForMulticast`, a blocchi di 500 (limite FCM)
  - `infrastructure/push/FcmPushNotifier` (Firebase Admin SDK, credenziali da `GOOGLE_APPLICATION_CREDENTIALS` nel `.env`, mai nel repo) e `LoggingPushNotifier` quando `geosentinel.push.enabled=false` (default in `local` e `test`)
  - token rifiutati da FCM come `UNREGISTERED`/`INVALID_ARGUMENT` → cancellati
  - `DeviceService.deleteAllOf(userId)`, chiamato da `UserAccountService.deleteAccount` (M7.2): i token dei dispositivi sono dati personali, e un account cancellato non deve più ricevere push
- [x] Rotte `POST /api/v1/devices` (`{token, platform}`, 204) e `DELETE /api/v1/devices/{token}` (204); il logout dell'app chiama il `DELETE` prima di `/auth/logout`
- [x] `V9__device_tokens.sql`: tabella + indice su `user_id` + `CHECK` su `platform`
- [x] `SosNotificationListener.deliver`: push agli utenti `RESCUE_OPERATOR` (dati: solo `alertId` e tipo evento, **mai** posizione o note mediche nel payload: si leggono dall'API con il token). Se l'invio fallisce, `notified_at` resta NULL e `SosNotificationRecovery` riprova (M4.3)
- [x] Push all'escursionista su `dispatch` (squadra in arrivo) e `resolve`, con lo stesso schema (`AFTER_COMMIT`, executor dedicato)

**Fatto (30/09, scritto da Claude su richiesta; l'utente aveva creato gli scheletri vuoti), tutte le voci sopra:**
- `notification/`: `domain/DeviceToken` + `DevicePlatform`; `application/port/PushNotifier` (`send` → `Result(delivered, invalidTokens)`, record `PushMessage`); `application/DeviceService` (`register` con upsert `ON CONFLICT (token)`, `unregister` idempotente, `deleteAllOf`, `tokensOf`, `sendToUsers` → `DeliveryReport`); `infrastructure/persistence/DeviceTokenRepository`; `infrastructure/push/FcmPushNotifier` (blocchi da 500, priorità alta Android/APNs) e `LoggingPushNotifier`; `web/DeviceController` + `dto/DeviceDtos`.
- `emergency`: `SosNotificationListener.deliver` manda la push ai `RESCUE_OPERATOR` attivi (`UserQueryService.activeUserIdsWithRole`); nuovo `SosAlertStatusChangedEvent` pubblicato da `dispatchTeam`/`resolveAlert` → push all'escursionista (`SOS_DISPATCHED`/`SOS_RESOLVED`, best effort, senza recupero). Payload: solo `type` e `alertId`.
- `UserAccountService.deleteAccount` chiama `DeviceService.deleteAllOf`.
- Scelte diverse dal piano:
  - `token varchar(1024)`, non 4096: un indice B-tree rifiuta righe oltre ~2700 byte (500 su un token lungo). I token FCM sono ~160 caratteri;
  - credenziali da `geosentinel.push.credentials-file=${GOOGLE_APPLICATION_CREDENTIALS:}`: il `.env` diventa property di Spring, non variabile d'ambiente, quindi `GoogleCredentials.getApplicationDefault()` non lo vedrebbe. `PUSH_ENABLED` (default `false`) accende FCM;
  - SOS notificato se almeno un dispositivo ha ricevuto la push (riprovare finché tutti la ricevono ripeterebbe la push agli altri ogni 30 s per un solo token guasto); nessun dispositivo registrato → notificato con un warning (niente loop);
  - token cancellati anche per `SENDER_ID_MISMATCH` (token di un altro progetto Firebase).
- Bug trovati nella verifica:
  - escludere Firestore/Storage toglieva `google-http-client-jackson2`, che `FirebaseOptions` usa di default: compilava, gli IT erano verdi (usano il notifier finto), ma l'avvio con le push accese andava in `NoClassDefFoundError`. Trovato con una prova diretta di `FcmPushNotifier` (account di servizio finto); dipendenza aggiunta;
  - NPE in `FcmPushNotifier`: `getMessagingErrorCode()` è null per gli errori non FCM (credenziali, rete) e `Set.of(...).contains(null)` lancia;
  - `httpclient5` (arriva con firebase-admin) fa scegliere Apache HttpClient a `RestClient.create()`, che ripete da solo i 429 dopo `Retry-After`: `RateLimitIT` e `ProblemDetailContractIT` ricevevano 400 invece di 429. `AbstractIntegrationTest.call` usa `JdkClientHttpRequestFactory`.
- Test: `notification/SosPushIT` (8, `PushNotifier` finto `@Primary`), `MigrationIT` (V9), TRUNCATE di `device_tokens`. `docs/openapi.json` rigenerato (`registerDevice`, `unregisterDevice`). `./mvnw clean verify` verde due volte: 42 unit + 93 IT.
- Resta la prova manuale con Firebase e un dispositivo: richiede l'app KMP (senza app non esistono token FCM).

**Checkpoint:** `SosPushIT` con un `PushNotifier` finto (bean di test): raise → gli operatori ricevono un messaggio con solo `alertId`; notifier che lancia → `notified_at` NULL e il recupero la rinvia; token `UNREGISTERED` → cancellato. Prova manuale con un dispositivo vero e il progetto Firebase.

#### M7.5 — Media dal telefono
- [x] **HEIC** (predefinito della fotocamera iOS). **Deciso (30/09): l'app converte in JPEG, backend invariato.** Scelta consigliata: l'app converte in **JPEG** e ridimensiona (lato lungo ≤ 2048 px, qualità ~80%) prima dell'upload: più leggero su rete mobile, visibile ovunque (Android non legge HEIC in tutte le versioni). Il backend resta com'è; se invece si vuole accettare HEIC: `image/heic` nella whitelist di `MediaPolicy` + magic bytes (`ftyp` a offset 4 con brand `heic`/`heix`/`mif1`) + test
- [x] Contratto dell'upload per il client (Ktor `submitFormWithBinaryData`): tutti i `formFields` senza modifiche (ordine libero), poi `file` per ultimo; `Content-Type` della parte file uguale a quello dichiarato; dopo il 204 di MinIO chiamare `/confirm`; upload scaduto (10 min) → nuova `upload-requests`
- [x] `MINIO_PUBLIC_ENDPOINT` = indirizzo con cui il **telefono** raggiunge MinIO (la firma include l'host): emulatore Android `http://10.0.2.2:9000`, simulatore iOS `http://localhost:9000`, telefono vero `http://<IP del PC>:9000`
- [x] `MediaUploadIT` (rimasto facoltativo in M6): con il client mobile diventa il test di regressione del contratto di upload

**Checkpoint:** foto scattata dall'app su emulatore Android e simulatore iOS → `READY` e visibile nella segnalazione; `MediaUploadIT` verde in CI.

**Fatto (01/10, scritto da Claude su richiesta):**
- Contratto dell'upload nella descrizione del documento OpenAPI (`info.description`, sezione *Media upload contract*): tipi ammessi e conversione HEIC → JPEG, POST multipart senza bearer, `formFields` invariati e `file` per ultimo, `Content-Length` obbligatorio, errori di MinIO (400 `EntityTooLarge`, 403), confirm (`READY` / `QUARANTINED`, 422 senza file, ripetibile), scadenza a `expiresAt`. `docs/openapi.json` rigenerato.
- `.env.example`: gli indirizzi di `MINIO_PUBLIC_ENDPOINT` per emulatore, simulatore e telefono (firewall di Windows sulla 9000); con l'host sbagliato MinIO risponde 403 `SignatureDoesNotMatch`.
- `media/MediaUploadIT` (5 test): container `pgsty/minio` (stesso tag del compose, `GenericContainer`: nessuna dipendenza nuova), bucket creato dal test, endpoint e public endpoint dal `@DynamicPropertySource`. Upload di un HIKER sulla sua segnalazione → `READY`, un altro HIKER la vede in `/attached` e la scarica (byte identici, `image/jpeg`, `Content-Disposition: attachment`); PARK_MANAGER su un sentiero; file più grande del dichiarato → 400 `EntityTooLarge` da MinIO e confirm 422; `Content-Type` o `key` manomessi → 403; testo dichiarato JPEG → `QUARANTINED`, oggetto cancellato, confirm ripetuto con lo stesso esito.
- **Trappola trovata:** MinIO rifiuta un POST policy chunked (`400 EmptyRequestBody`): serve il `Content-Length`. Nel contratto per l'app; con Ktor e parti `ByteArray` la lunghezza è nota. Nel test `BufferingClientHttpRequestFactory`.
- Backend e `MediaPolicy` invariati (HEIC lo converte l'app). `./mvnw clean verify` verde: 42 unit + 98 IT.
- Resta il checkpoint manuale con l'app (emulatore e simulatore).

#### M7.6 — Ambiente raggiungibile dai dispositivi
- [x] **Sviluppo:** documentare in `.env.example` e nel README gli indirizzi per emulatore/simulatore/telefono (vedi M7.5). HTTP in chiaro solo in sviluppo: Android richiede un `network_security_config` che lo permetta verso `10.0.2.2` / IP del PC; iOS `NSAllowsLocalNetworking` in `Info.plist` (configurazione dell'app, non del backend)
- [x] `GET /actuator/health` per i controlli (già pubblico, senza dettagli)

**Checkpoint:** l'app su emulatore Android, simulatore iOS e telefono nella stessa Wi-Fi raggiunge API e MinIO del PC.

**Fatto (01/10, scritto da Claude su richiesta):**
- README scritto (prima c'era solo il titolo): sviluppo, indirizzi per emulatore/simulatore/telefono, `network_security_config` / `NSAllowsLocalNetworking`. `.gitignore`/`.dockerignore`: `.env.*` tranne `.env.example`.
- **Deciso (01/10): il progetto (tesi triennale) resta in locale sul PC.** L'app si prova su emulatore Android, simulatore iOS e iPhone con `docker-compose.yml` (indirizzi nel README).

#### M7.7 — Test e review
- [x] `MediaUploadIT` (M7.5). Già fatti: `UserAccountIT` (M7.2), `RegistrationAgeIT` (M7.2.1), `SosPushIT` (M7.4), test del contratto OpenAPI (M7.1), `RateLimitIT` aggiornato (M7.3)
- [x] Review con la catena del §5 (riga 7)

**Fatto (01/10, scritto da Claude su richiesta):**
- Stabilità: `SchedulingConfig` con `@ConditionalOnProperty(geosentinel.scheduling.enabled, matchIfMissing = true)`, spento in `application-test.properties`. I job (`SosNotificationRecovery` ogni 30 s, `MediaCleanupJob`, pulizie notturne) non girano più da soli durante gli IT; i test che li riguardano chiamano il metodo direttamente.
- `updateCapacity` → 409 `capacity-exceeded` se la nuova capacità è sotto gli ospiti confermati di una notte da stanotte in poi (`BookingRepository.lastConfirmedCheckOut` + `maxNightlyOccupancy`, sotto il lock del rifugio). Le prenotazioni passate e cancellate non contano. Chiude il limite noto di M4.2: per un rifugio danneggiato le prenotazioni in eccesso vanno comunque gestite a mano (non esiste un'API per cancellare quelle altrui).
- Review di sicurezza e Java del codice di M7 (inline, sul diff da M7.1). Due problemi reali, corretti:
  - **access token degli altri dispositivi validi dopo la cancellazione dell'account e il cambio password** (fino a 15 min): un account cancellato poteva ancora prenotare, lanciare SOS e caricare foto, che `MediaService.deleteAllOf` non avrebbe più visto. Ora `TokenBlacklist.revokeAllIssuedUntil(userId, until)`: chiave Redis `bl:user:<id>` = secondo epoch, TTL = `access-ttl`; `JtiBlacklistValidator` controlla `jti` e revoca per utente con un solo `MGET` (fail-closed). Inclusiva al secondo (`iat` ha la precisione del secondo): la cancellazione revoca fino a `now`, il cambio password fino a `now - 1 s`, così la sessione nuova resta valida;
  - **`changePassword` senza limite sui tentativi**: con un access token rubato si poteva indovinare la password attuale a 60 tentativi al minuto e prendere l'account. Ora lo stesso limite per account del login (`LoginAttemptLimiter`, 10 ogni 15 min, bucket condiviso) → 429 + `Retry-After`.
- Rivisti senza problemi: payload e log delle push (solo `type` + `alertId`), cancellazione dei token invalidi, `unregister` limitato all'utente, rate limit e cache HTTP (M7.3), contratto media (M7.5).
- Limite accettato: nessun tetto al numero di token push per utente (il rate limit generale ne limita la crescita a 60/min).
- Test: `RefugeCapacityIT` (2), `UserAccountIT` esteso (token di un altro dispositivo → 401 dopo cancellazione e cambio password, 429 sui tentativi della password attuale). `./mvnw clean verify` verde due volte di fila: 42 unit + 104 IT.
- Verifiche finali: `/security-review` sulle modifiche di M7.6–M7.7 (revoca per utente fail-closed, query con parametri bound): nessuna vulnerabilità. AgentShield: B (80/100), tutti avvisi testuali su `CLAUDE.md`; segreti, permessi, hook e MCP a 100.

**Checkpoint M7:**
- [x] `./mvnw verify` verde (42 unit + 104 IT, 01/10)
- [x] client Kotlin generato dal `docs/openapi.json` committato (M7.1, generato e controllato fuori dal progetto dell'app)
- [x] (provato dall'utente il 22/12; push solo su Android, su iPhone manca la chiave APNs) flusso completo dall'app su Android e iOS: registrazione → login → sentieri vicini → segnalazione con foto → SOS → notifica push all'operatore → cancellazione dell'account. **Richiede l'app KMP**: ogni passo è già coperto lato backend dagli IT (`AuthFlowIT`, `TrailSpatialQueryIT`, `MediaUploadIT`, `SosPushIT`, `UserAccountIT`)

---

### Milestone 8 — Verifica in due passaggi (TOTP)

> Pianificata il 18/10. Decisioni in **ADR-0025**. Il codice lo scrivi tu.
> **Completata il 19/10:** scritta dall'utente, poi revisionata e corretta da Claude su richiesta (vedi "Review del 19/10" in fondo alla milestone).
> **Nell'app il 19/10** (M10 del piano mobile): login con il codice dopo 401 `mfa-required`, anche con Google; attivazione, codici di recupero, disattivazione e azzeramento da `ADMIN`. Provata dal vivo su questo backend, sull'emulatore e sull'iPhone (l'`otpauthUri` apre l'app Password di iOS). Unica differenza dal piano mobile, corretta lì: l'azzeramento della propria verifica è 422 `business-rule`, non 409.

**Obiettivo:** chi vuole protegge l'account con un secondo fattore: un codice a 6 cifre da un'app di autenticazione (Google Authenticator, Aegis, Password di iOS…), più 10 codici di recupero per il telefono perso.

**Scelte (da ADR-0025):**
- **TOTP (RFC 6238), non SMS né email.** Niente costi né provider; l'SMS si intercetta (SIM swap); l'email è già il canale del reset (M7.2.2), quindi come secondo fattore non aggiungerebbe nulla. Parametri standard, gli unici che tutte le app leggono: HMAC-SHA1, 6 cifre, passo di 30 s, tolleranza ±1 passo
- **Implementazione con `javax.crypto.Mac`, nessuna libreria:** l'algoritmo sono una decina di righe e i vettori di prova dell'RFC (appendice B) lo verificano. Serve un encoder Base32 (RFC 4648, solo encoding, per l'URI `otpauth://`): prima di scriverlo, controlla con `dependency:tree` se `commons-codec` arriva già (es. da Firebase) e usa quello
- **Facoltativa per tutti i ruoli, personale compreso** (deciso il 18/10)
- **Login senza stato:** niente "token di sfida" né tabella delle sfide. Password giusta e 2FA attiva ma codice assente → 401 `mfa-required`; l'app chiede il codice e **rimanda la stessa richiesta** con `mfaCode`. Un solo campo per TOTP e codice di recupero (6 cifre → TOTP, altrimenti recupero)
- **Vale su ogni accesso all'account**, anche `POST /auth/google`: altrimenti chi controlla l'account Google della vittima salterebbe il secondo fattore. Il refresh non lo chiede (la sessione è già verificata)

**Dati — `V15__mfa.sql`:**
| Tabella | Contenuto |
|---|---|
| `user_mfa` | `user_id uuid PK` FK `users(id)`, `secret_enc bytea NOT NULL` (segreto cifrato: va riletto per calcolare il codice, quindi niente hash), `enabled_at timestamptz NULL` (NULL = configurazione iniziata e non confermata), `last_used_step bigint NULL` (anti-replay), `created_at` |
| `mfa_recovery_codes` | `id`, `user_id` FK con indice, `code_hash varchar(64) NOT NULL` (SHA-256: il codice ha ~80 bit, BCrypt qui costerebbe 10 confronti lenti a ogni tentativo), `used_at timestamptz NULL`, `created_at`; `UNIQUE (user_id, code_hash)` |

**Contratti:**
```java
// identity/domain
final class Totp {                                   // funzioni pure, testate con i vettori dell'RFC
    static int codeAt(byte[] secret, long step);    // HOTP con troncamento dinamico, 6 cifre
    static long stepAt(Instant t);                  // epochSecond / 30
}
// identity/application
public class MfaService {
    MfaSetupView startSetup(UUID userId);                         // segreto nuovo (160 bit), riga con enabled_at NULL → (secret Base32, otpauthUri)
    List<String> enable(UUID userId, String code);                // conferma con un TOTP valido → 10 codici di recupero in chiaro, una volta sola
    void disable(UUID userId, String code);                       // TOTP o codice di recupero
    List<String> regenerateRecoveryCodes(UUID userId, String code); // solo TOTP; i vecchi codici smettono di valere
    void verifyLogin(User user, String mfaCode);                  // chiamato da AuthService: lancia MfaRequiredException / InvalidMfaCodeException
    boolean isEnabled(UUID userId);
    void deleteAllOf(UUID userId);                                // cancellazione dell'account (regola di M7.2)
}
final class MfaSecretCipher { byte[] encrypt(byte[] plain); byte[] decrypt(byte[] enc); } // AES-256-GCM, IV casuale di 12 byte in testa
```
- [x] **Chiave di cifratura** `MFA_ENCRYPTION_KEY` (32 byte in base64) nel `.env` e in `.env.example`, letta come `geosentinel.mfa.encryption-key` e controllata all'avvio come `JwtProperties` (fail-fast sui byte). Diversa da `JWT_SECRET`. Rotazione della chiave: fuori da M8 (limite noto)
- [x] **Verifica di un codice**, sempre con il lock sull'utente (`findByIdForUpdate`, ordine di ADR-0021) e il `Clock` bean:
  - TOTP accettato se combacia in uno dei passi `now-1 … now+1` **e** il passo è > `last_used_step`, che poi si aggiorna: lo stesso codice non vale due volte (replay), nemmeno in due login paralleli
  - confronto in tempo costante (`MessageDigest.isEqual` sui byte del codice)
  - codice di recupero: generato e normalizzato con `PasswordResetCode` (stesso alfabeto di Crockford, già nel codebase), marcato `used_at` alla prima verifica
- [x] **Limiti:** chi arriva al codice conosce già la password, quindi il limite del login (10 ogni 15 min, ~960 tentativi al giorno) non basta: con 3 codici validi su 10⁶ (±1 passo) darebbe ~1 probabilità su 350 al giorno. Limite proprio per account sui codici sbagliati (login, `disable`, `recovery-codes`): **5 all'ora** (~1 su 2800 al giorno), stessa implementazione di `RedisLoginAttemptLimiter` con prefisso `rl:mfa:` e policy propria, fail-closed → 429 + `Retry-After`. Il 401 `mfa-required` (codice assente) non conta come errore. Deciso il 18/10, al posto di un limite ancora più stretto che bloccherebbe anche l'utente vero
- [x] **Avviso per email** al terzo codice sbagliato **del login** dentro la finestra del limite: chi arriva al codice ha già la password giusta, quindi l'utente va avvisato ("qualcuno ha inserito la tua password: cambiala"). Al massimo un'email per finestra (chiave Redis `mfa:alert:<userId>` con TTL di un'ora, `SET NX`), inviata dopo il commit con l'executor e il mailer di M7.2.2 (porta `PasswordResetMailer` estesa con un secondo metodo, o una porta `AccountSecurityMailer` se il nome stona). Nessun dato del tentativo nell'email (né IP né orario preciso). Gli errori su `disable` e `recovery-codes` non mandano email: lì l'utente è già loggato
- [x] **Login** (`AuthService.login`, ordine attuale invariato fino al BCrypt): password giusta → `mfaService.verifyLogin(user, request.mfaCode())` → sessione. Il 401 `mfa-required` arriva solo a chi conosce già la password: è il comportamento standard, va scritto nella guida
- [x] **Login Google** (`AuthService.loginWithGoogle`): stessa verifica al passo 4 (identità già collegata) e al passo 5 (collegamento di un account esistente) di M7.2.3, **prima** di collegare o emettere la sessione. Un account nuovo non ha 2FA
- [x] **Reset della password (M7.2.2):** invariato. Non crea sessioni, quindi non aggira il secondo fattore: dopo il reset il login chiede ancora il codice
- [x] **Rotte** (regole di M7.1: `operationId`, `REQUIRED`, `bearerAuth`):
  | Metodo | Rotta | Body → risposta | operationId |
  |---|---|---|---|
  | POST | `/api/v1/users/me/mfa/setup` | — → 200 `MfaSetupResponse(secret, otpauthUri)`; 409 `mfa-already-enabled` se è già attiva | `startMfaSetup` |
  | POST | `/api/v1/users/me/mfa/enable` | `{code}` → 200 `RecoveryCodesResponse(codes)`; 422 `invalid-mfa-code` | `enableMfa` |
  | POST | `/api/v1/users/me/mfa/disable` | `{code}` → 204 | `disableMfa` |
  | POST | `/api/v1/users/me/mfa/recovery-codes` | `{code}` → 200 `RecoveryCodesResponse` | `regenerateRecoveryCodes` |
  - `LoginRequest` e `GoogleLoginRequest` con `mfaCode` facoltativo (`@Size(max = 32)`: mai input grezzo lungo verso il parsing)
  - `otpauthUri` = `otpauth://totp/GeoSentinel:<email>?secret=…&issuer=GeoSentinel&digits=6&period=30` (email URL-encoded); `secret` anche in chiaro per l'inserimento a mano
  - nuovi slug in `ProblemTypes`: `mfa-required` (401), `invalid-mfa-code` (401 al login, 422 sulle rotte `/mfa`), `mfa-already-enabled` (409); eccezioni in `shared/domain/exception`
  - `UserProfileResponse.mfaEnabled` (`REQUIRED`)
- [x] **Risposte mai in cache e mai nei log:** segreto, URI e codici di recupero viaggiano solo nel body (`no-store` è già il default fuori dal catalogo, M7.3); nessun log con quei valori
- [x] Cancellazione dell'account: `MfaService.deleteAllOf` in `UserAccountService.deleteAccount`
- [x] **Telefono e codici di recupero persi insieme** (deciso il 18/10): un `ADMIN` azzera la 2FA dell'utente, dopo aver verificato l'identità **fuori dall'app** (di persona o per telefono: è una procedura, non codice). La scorciatoia "il reset della password via email azzera anche la 2FA" è scartata: ridurrebbe la 2FA a un secondo fattore che vale quanto la casella email
  - `POST /api/v1/admin/mfa-resets` (`resetUserMfa`), body `{ email }`, solo `ADMIN` (`@PreAuthorize`), → 204; email sconosciuta o senza 2FA → 404 (l'ADMIN può saperlo)
  - `MfaService.adminReset(UUID adminId, String email)`: lock sull'utente, cancella `user_mfa` e i codici, **chiude tutte le sessioni** (refresh token revocati + `revokeAllIssuedUntil(userId, now)`, regola di M7.7), email all'utente ("la verifica in due passaggi è stata disattivata da un amministratore"). Un `ADMIN` non azzera la propria (422 `business-rule`, come ogni regola di dominio nel codebase): serve un secondo `ADMIN`
  - log `INFO` con l'id dell'ADMIN e dell'utente (mai l'email): è l'unica traccia di chi ha agito
- [x] `docs/openapi.json` rigenerato, `api-guide.md` (flusso del login con `mfa-required`, nuovi slug, reset da ADMIN), `CHANGELOG.md`, ADR-0025

**Checkpoint:**
- [x] `TotpTest`: i vettori SHA-1 dell'RFC 6238 (appendice B, troncati a 6 cifre), passo ai bordi dei 30 s
- [x] `MfaSecretCipherTest`: andata e ritorno; un byte cambiato nel testo cifrato → errore (GCM), mai il segreto sbagliato
- [x] `MfaIT`: setup → enable con un codice calcolato nel test (`Totp.codeAt` con il `Clock` dei test) → login senza codice 401 `mfa-required`, con codice 200; **stesso codice una seconda volta → 401** (replay); codice del passo precedente accettato, di due passi prima no; codice di recupero valido una volta sola; 6 codici sbagliati → 429 (anche con la password giusta); al terzo errore del login una sola email (mailer finto), anche dopo altri errori nella stessa ora; reset da `ADMIN` → login senza codice, sessioni precedenti 401, email partita; reset da `HIKER` → 403; reset di sé stesso → 422; login Google su un account con 2FA → `mfa-required`; `disable` → login di nuovo senza codice; setup ripetuto senza enable sostituisce il segreto; righe cancellate con l'account
- [x] `MigrationIT` con V15; `./mvnw clean verify` verde

**Limiti noti accettati:** l'attivazione non chiude le altre sessioni aperte (chi teme un furto cambia la password, che le revoca tutte, M7.7); rotazione di `MFA_ENCRYPTION_KEY` non prevista; il reset da `ADMIN` si fida della verifica d'identità fatta fuori dall'app; l'attivazione non chiede la password (gli account solo Google non ne hanno una: la attenua l'email); il segreto cifrato non è legato all'utente (nessun AAD: servirebbe un accesso in scrittura al DB, che basta già a cambiare la password).

**Review del 19/10 (corretta da Claude su richiesta):**
- **bloccante:** in `application-test.properties` la chiave era tra `<…>` (base64 non valido): nessun IT partiva. Ora è una chiave finta di 32 byte a zero (bassa entropia, gitleaks non la segnala);
- **avviso perso sul login Google:** `loginWithGoogle` senza `noRollbackFor` annullava la transazione al codice sbagliato e l'evento `AFTER_COMMIT` non partiva. Ora ha `noRollbackFor = InvalidMfaCodeException.class`, come `login`;
- **contatore degli avvisi:** `INCR` ed `EXPIRE` erano due comandi. Un guasto tra i due lasciava la chiave senza TTL e nessun avviso più per quell'utente. Ora sono uno script Lua atomico;
- **aggiunto:** email all'attivazione e alla disattivazione (`MfaStatusChanged`, `MfaAlertMailer.sendStatusChanged`). Chi ruba un access token può attivare la 2FA e chiudere fuori il titolare: così lui lo sa subito;
- import inutili tolti da `MfaController`; `Totp.codeAt` e `stepAt` pubblici per gli IT; test unitari di `AuthService` e `MigrationIT` aggiornati; `.env.example` spiega come generare la chiave;
- test: `TotpTest` (vettori dell'RFC, finestra, Base32), `MfaSecretCipherTest` (manomissione, chiave diversa), `MfaIT` (16 test, tra cui 8 login paralleli con lo stesso codice → una sola sessione, `@RepeatedTest(5)`, e l'avviso dal login Google). `docs/openapi.json` rigenerato. `./mvnw verify` verde: 76 unit + 179 IT.

**Audit della 2FA del 10/11 (ADR-0026, `V17__mfa_setup_email_code`, corretto da Claude su richiesta):** cinque piste proposte da un audit esterno, verificate sul codice.
- **respinta — il reset della password scavalca la 2FA:** `confirmReset` non apre sessioni e la 2FA resta al login (scelta di §9 sopra);
- **respinta — gestione della 2FA con il solo bearer:** rischio già accettato; con il solo bearer si cancella anche l'account, chiedere la password solo qui non alza la garanzia;
- **corretta — blocco della 2FA di una vittima:** il bucket `rl:mfa:` era unico per login e rotte `/mfa`, e chi conosceva la password ne bloccava il titolare per sempre (un errore ogni 12 minuti). Ora due bucket: `rl:mfa:` (login) e `rl:mfa-session:` (`enable`, `disable`, `recovery-codes`, cambio password); il reset della password e quello da ADMIN li azzerano entrambi;
- **corretta — il cambio password apriva una sessione senza 2FA:** `mfaCode` facoltativo in `ChangePasswordRequest`, obbligatorio con la 2FA attiva; `MfaService.verifyStepUp` → 422 `invalid-mfa-code` (mai 401, l'app lo prenderebbe per un token scaduto);
- **corretta — account pre-registrato con l'email di un altro:** chi registrava `vittima@gmail.com` e attivava la 2FA chiudeva fuori la vittima anche al login con Google. Ora `setup` manda un codice all'email dell'account (16 caratteri, 15 minuti, solo l'hash SHA-256 in `user_mfa`) ed `enable` richiede `emailCode` oltre al TOTP; il collegamento a Google cancella anche i dispositivi (`DeviceService.deleteAllOf`).

**Checkpoint dell'audit:**
- [x] `MfaIT`: `enableNeedsTheCodeSentToTheAccountEmail` (senza codice 400, sbagliato 422, minuscolo senza trattino 200, hash cancellato), `changePasswordNeedsTheSecondFactor`, `drainedLoginBucketDoesNotBlockTheOwnerInSession`, `googleLinkRemovesTheDevicesOfThePreRegisteredAccount`; il codice email si legge dal mock di `MfaAlertMailer` (`awaitEmailCode`)
- [x] `PasswordResetIT`: il reset riuscito azzera `rl:mfa:`
- [x] `MigrationIT` con V17; `docs/openapi.json` rigenerato; `./mvnw verify` verde (76 unit + 189 IT)
- [x] Prova dal vivo (10/11): app sull'emulatore, email su Mailpit; setup con codice email sbagliato → errore sul campo, giusto → 2FA attiva; cambio password senza codice, con codice sbagliato e con un codice di recupero
- [x] Reset da ADMIN dal vivo sull'account vero dell'utente (app di autenticazione persa): 204, email di avviso da Gmail

**Limiti noti accettati (ADR-0026):** senza email configurata la 2FA non si attiva; chi conosce la password spende ancora il bucket del login (il titolare lo sblocca cambiando la password); l'account pre-registrato senza 2FA tiene i dati creati da chi l'aveva registrato. **Non coperto:** verifica dell'email alla registrazione (correzione alla radice).

---

### Milestone 9 — Foto profilo ✅ (19/10)

> Pianificata il 18/10. Riusa la feature `media` (M3): nessuna tabella nuova, nessun nuovo percorso di upload. Il codice lo scrivi tu.
> **Nell'app il 19/10** (M11 del piano mobile): JPEG quadrato da 512 px senza EXIF, anche da HEIC sull'iPhone; seconda foto → la prima risponde 404; rimozione → `avatarMediaId` null.

**Obiettivo:** l'utente mette, cambia o toglie una foto profilo dall'app.

**Scelte:**
- **La foto è un `MediaFile` allegato all'utente** (`entityType = USER`, `entityId = id dell'utente`): upload, confirm, magic bytes, quarantena, quota e pulizia restano quelli di M3. Niente colonna `avatar_media_id` in `users`: la foto corrente è l'**ultimo** media `READY` di tipo `USER` dell'utente, e al confirm di una nuova le precedenti si cancellano (riga e oggetto). Una sola fonte di verità
- **Visibile solo al proprietario.** Oggi nessuna schermata mostra un utente agli altri, quindi non serve moderazione né una regola di visibilità nuova. Mostrarla ad altri (es. all'operatore che gestisce un SOS) è un'estensione da decidere a parte: cambia la privacy
- **Ritaglio e ridimensionamento nell'app** (quadrato, lato ≤ 512 px, JPEG senza EXIF, A13 del piano mobile): il backend non elabora immagini

**Dati — `V16__media_user_target.sql`:** solo il vincolo, come in V11: `DROP CONSTRAINT chk_media_files_entity_type` e di nuovo con `('TRAIL', 'HAZARD_REPORT', 'REFUGE', 'USER')`.

- [x] `MediaTargetType.USER`
- [x] `MediaService.initiateUpload`: la `@PreAuthorize` oggi ammette senza `PARK_MANAGER` solo `null` e `HAZARD_REPORT`: aggiungere `USER`, altrimenti un HIKER riceve 403
- [x] `checkTarget`: `case USER` → `entityId` deve essere `ownerId`, altrimenti 404 (non si carica la foto di un altro)
- [x] `isTargetVisible`: `USER` → `false` esplicito (il proprietario passa già da `isOwnedBy`). **Trappola:** oggi un tipo non gestito cade nel ramo delle segnalazioni (`hazardReportService.getHazard`); meglio uno `switch` completo, così il compilatore segnala il prossimo tipo dimenticato
- [x] **Sostituzione:** in `confirmUpload`, se il file diventa `READY` ed è di tipo `USER`, cancella gli altri media `USER` dello stesso utente: prima le righe (flush), poi gli oggetti, come `deleteAllOf`. Due confirm paralleli: il lock per utente della quota (`lockOwner`) li mette in fila, l'ultimo vince
- [x] `MediaService.currentAvatarOf(UUID userId)` → `Optional<UUID>`; `UserAccountService` lo usa per `UserProfileResponse.avatarMediaId` (nullable: senza `REQUIRED`). La dipendenza `identity → media` esiste già (`deleteAllOf`)
- [x] **Rimozione:** `DELETE /api/v1/media/{id}` esistente (il proprietario può già cancellare). Nessuna rotta nuova
- [x] Download: `GET /api/v1/media/{id}/download-url` esistente (URL firmato, 5 min). L'app mette in cache l'immagine per `mediaId` (cambia a ogni nuova foto), non per URL, e solo in memoria (niente disco: al logout non resta nulla)
- [x] Cancellazione dell'account: già coperta da `MediaService.deleteAllOf`
- [x] `docs/openapi.json` rigenerato (enum `USER` nelle risposte: **l'app va aggiornata insieme**, regola di M7.1), `api-guide.md` (foto profilo = upload con target `USER`), `CHANGELOG.md`

**Checkpoint:**
- [x] in `MediaUploadIT` (MinIO vero, stesso contesto; più due confirm paralleli → una sola foto): HIKER carica la sua foto → `READY`, `/users/me` ha `avatarMediaId`; seconda foto → la prima non esiste più (riga e oggetto); target `USER` con l'id di un altro → 404; un altro utente non la legge né la scarica (404); `DELETE` → `avatarMediaId` null; account cancellato → nessun oggetto rimasto
- [x] `MigrationIT` con V16; `./mvnw clean verify` verde (19/10: 76 unit + 185 IT)

---

### Dopo M9 (21–22/11) — Percorso A→B (fatto; aperta la review)

> Su richiesta dell'app (sua sezione "Dopo il redesign"). Scritto da Claude su richiesta. ADR-0027 (21/11) sostituita
> dall'ADR-0028 (22/11).

**Obiettivo:** `GET /api/v1/trails/route?fromLon&fromLat&toLon&toLat` (pubblica, `no-store`) dà un percorso a piedi
vero da A a B, anche dove i sentieri del parco non sono collegati tra loro.

**Storia:** il 21/11 una rete in memoria con JTS sui soli sentieri del database (ADR-0027, `TrailNetwork`). Erano
circa 57 gruppi non collegati, e tra due gruppi l'app mostrava una linea dritta. Il 22/11 sostituita da GraphHopper.

**Scelte (ADR-0028):**
- **GraphHopper 10** (`israelhikingmap/graphhopper:10.2`) nel `docker-compose.yml`, profilo `hike` senza quote, senza
  CH né LM. Estratto OSM della Calabria da `tools/routing/build_extract.sh` (osmium sul `sud-latest.osm.pbf` di
  `tools/osm-import`), configurazione in `tools/routing/config.yml`, grafo nel volume `geosentinel_graphhopper_data`.
- **Porta** `trail/application/RoutingEngine`, **adattatore** `trail/infrastructure/routing/GraphHopperRoutingEngine`
  (`POST /route`, timeout 2 s + 10 s, `geosentinel.routing.url` = `ROUTING_URL`).
- **Solo sui sentieri del parco:** priorità 0 a ciò che non è un itinerario escursionistico OSM
  (`foot_network == MISSING`); partenza e arrivo entro 1 km dal sentiero (`RouteService.MAX_SNAP_METERS`), altrimenti
  422 `no-route`. Niente strade.
- **Sentieri `CLOSED`:** tracciato allargato di 10 m, unito in PostGIS (`TrailRepository.findClosedAreasGeoJson`),
  mandato a ogni richiesta come area con priorità 0 nel custom model.
- **`trailIds`:** sentieri aperti seguiti per almeno 50 m entro 20 m, in ordine lungo il percorso
  (`TrailRepository.findTrailIdsAlong`).
- **Errori:** 400 di GraphHopper → 422 `no-route`; rete, timeout, 5xx → 503 `routing-unavailable` con `Retry-After: 5`.
- Tolti `TrailNetwork`, il suo test e l'evento `TrailsChanged`.

**Checkpoint:**
- [x] `GraphHopperRoutingEngineTest` (4, `MockRestServiceServer`): punti in `[lon, lat]`, area nel custom model,
  niente custom model senza aree, 400 → vuoto, 5xx → `RoutingUnavailableException`
- [x] `TrailRouteIT` (4, motore finto con `@MockitoBean`): sentieri seguiti in ordine e `no-store`; sentiero chiuso
  mandato come area e tolto dai `trailIds`; 422 `no-route`; 503 `routing-unavailable` con `Retry-After`
- [x] `docs/openapi.json` rigenerato (descrizione della rotta, 503); `./mvnw verify` verde (193 IT)
- [x] Dal vivo, compose locale, solo sentieri: Camigliatello → Lorica 25,1 km su 9 sentieri (con le strade erano
  18,9 km); da Cosenza (oltre 1 km dai sentieri) e fuori dalla Calabria → 422; un'area vietata fa girare il percorso
- [x] `TrailRouteIT` (5): anche partenza a più di 1 km dal sentiero → 422; `./mvnw verify` verde (194 IT)
- [x] Dall'app sull'emulatore (prima versione, con le strade): dalla pagina del rifugio, Camigliatello → Lo Scoiattolo
- [x] Dall'app, solo sentieri: provato sull'iPhone (build `ab7150e` dell'app, 22/11)
- [ ] Review con la catena di §5 (riga "Percorso A→B")

---

### Dopo M9 (23–24/11) — Pulizia per la tesi e rate limit del login (fatto)

> Scritto da Claude su richiesta. Il progetto è una tesi triennale e gira solo in locale.

**Fatto:**
- **Mailpit tolto** dal compose: le email partono dall'SMTP configurato nel `.env` (es. Gmail).
- **Commenti riscritti** in italiano in forma esplicativa: intestazione di ogni file, Javadoc su classi, metodi e
  test. Codice invariato (controllato togliendo i commenti e confrontando con il commit precedente).
- **`User.passwordHash`** mappato come colonna nullable, coerente con V14 (account Google senza password).
- **Produzione tolta:** `docker-compose.prod.yml`, `deploy/Caddyfile`, `application-prod.properties` e
  `ProdProfileIT` eliminati; documentazione ripulita. CI, `Dockerfile` e `docker-compose.yml` restano.
- **Rate limit del login** (24/11):
  - il limite per account si azzera dopo un accesso riuscito (login, login con Google, cambio password; solo dopo il
    secondo fattore), quindi chi entra spesso non riceve 429;
  - due livelli in `RedisLoginAttemptLimiter`: 10 tentativi ogni 15 minuti per account e IP, 100 all'ora per account
    su tutti gli IP; chi sbaglia la password di una vittima da un IP blocca solo quell'IP. Resta fail-closed;
  - `ClientIp`: chiave del client condivisa, IPv6 per rete /64;
  - token rifiutati contati per IP in `ProblemAuthenticationEntryPoint` (oltre 60 al minuto → 429);
  - prefisso `rl:pwreset:` corretto;
  - il "bypass del limite per IP con i token" segnalato in review era un falso positivo: su login, registrazione,
    refresh, Google e reset il bearer è già ignorato (`TOKENLESS_AUTH_PATHS`).

**Checkpoint:**
- [x] `ClientIpTest` (4), `RedisLoginAttemptLimiterTest` (3), `AuthServiceLoginLimitTest` (nessun reset su password
  sbagliata), `RateLimitIT` (12 login riusciti di fila → 200; token non validi oltre il limite → 429)
- [x] `./mvnw clean verify` verde (24/11: 87 unit + 193 IT); backend ricostruito nel compose, health `UP` anche
  dall'IP della rete locale

---

### Nuove feature (pianificate il 26/11): ordine e regole comuni

> Pianificate il 26/11 su richiesta dell'utente. Il codice lo scrivi tu; Claude revisiona. Ordine:
> **M10 prezzi → M11 pagamenti → M12 impianti sciistici → M13 funghi → M14 riconoscimento con l'AI.**
> M12 riusa le prenotazioni e i pagamenti, M14 riusa il catalogo delle specie di M13.
> Scelte dell'utente (26/11): allo sci si prenota lo **skipass giornaliero**; prima **Stripe**, PayPal dopo
> dietro la stessa porta; i posti dei funghi li rende **privati o pubblici chi li segnala**.

Regole che valgono per tutte e cinque:
- **Denaro:** sempre `integer` in **centesimi di euro** (`*_cents`), mai `double`. Una sola valuta (EUR), quindi
  niente colonna `currency`: si aggiunge quando servirà. Il prezzo si **copia sulla prenotazione** al momento della
  creazione: se il gestore lo cambia dopo, chi ha già prenotato paga quello di allora. Gli importi li calcola solo il
  server: il client non manda mai un importo.
- **Migrazioni:** V1–V22 sono immutabili (V18 prezzi, V19 pagamenti, V20 metodo di pagamento, V21 oggetti da cancellare, V22 sci). V23 funghi (più il catalogo
  ripetibile `R__mushroom_species.sql`). `validate` non controlla `NOT NULL` né lunghezze: vanno replicati a mano.
- **Enum nelle risposte:** `BookingStatus.PENDING_PAYMENT` e gli enum nuovi cambiano il client generato. Ogni
  milestone che ne aggiunge uno va integrata nell'app **nello stesso giro** (regola di M7.1).
- **Cancellazione dell'account:** ogni feature nuova con dati personali espone `…Of(UUID userId)` e
  `UserAccountService.deleteAccount` la chiama (skipass futuri come le prenotazioni, posti dei funghi). Eccezione:
  i pagamenti restano per la contabilità, con `user_id` messo a `NULL` (vedi M11).
- **Contratto OpenAPI:** `operationId`, `REQUIRED` sui campi mai null, `docs/openapi.json` rigenerato,
  `api-guide.md` e `CHANGELOG.md` aggiornati, come sempre.
- **Rete mobile:** una GET pubblica nuova con ETag va sia in `HttpCacheConfig` sia in `PUBLIC_CATALOG`.

---

### Milestone 10 — Prezzo per notte dei rifugi

> Oggi `Refuge` non ha un prezzo (né in V3 né in V11) e OpenStreetMap non lo dà: lo imposta il gestore.

**Obiettivo:** ogni rifugio ha un prezzo **a persona per notte** (com'è d'uso nei rifugi italiani); la
disponibilità mostra il totale prima di prenotare; la prenotazione conserva quanto costava.

**Scelte:**
- `price_per_night_cents` **nullable**: `NULL` = prezzo non impostato. Senza prezzo la prenotazione resta com'è oggi
  (confermata subito, si paga in rifugio); con un prezzo, da M11, passa dal pagamento online.
- Totale = prezzo × notti × ospiti.
- Il prezzo lo cambia il gestore del rifugio o un ADMIN, come la capacità (stesso controllo di `updateCapacity`,
  stesso lock `findByIdForUpdate`).

**Dati — `V18__refuge_price.sql`:**
- `refuges.price_per_night_cents integer NULL CHECK (price_per_night_cents BETWEEN 0 AND 100000)`
- `bookings.total_price_cents integer NULL CHECK (total_price_cents >= 0)`: copia al momento della prenotazione;
  `NULL` per le prenotazioni vecchie e per i rifugi senza prezzo

**Contratti:**
```java
// refuge/domain
Refuge.changePrice(Integer pricePerNightCents)     // null ammesso (toglie il prezzo); fuori da 0..100000 → IllegalArgumentException
Booking.create(..., Integer totalPriceCents)       // copia, mai ricalcolata
// refuge/application
RefugeView updatePrice(UUID actorId, boolean actorIsAdmin, UUID refugeId, Integer pricePerNightCents)
// AvailabilityView: + Integer totalPriceCents (prezzo × notti × ospiti richiesti; null senza prezzo)
// refuge/web
PATCH /api/v1/refuges/{id}/price   { "pricePerNightCents": 3500 }   operationId updateRefugePrice
```
- `RefugeResponse.pricePerNightCents` e `BookingResponse.totalPriceCents` nullable (senza `REQUIRED`).
- `UpdateRefugePriceRequest.pricePerNightCents` con `@Min(0) @Max(100000)` (null = togli il prezzo).
- Seed locale (`R__local_seed.sql`): un prezzo di prova sui rifugi del seed. Nel seed OSM (`tools/osm-import`) resta
  `NULL`: un prezzo inventato su un rifugio vero sarebbe un dato falso.

**Checkpoint:**
- [x] `BookingTest`: il totale copiato non cambia se poi cambia il prezzo del rifugio
- [x] `RefugeBookingServiceTest`: `updatePrice` solo gestore o ADMIN (403 altrimenti)
- [x] IT: prenotazione con prezzo → `totalPriceCents` = prezzo × notti × ospiti; senza prezzo → `null`; prezzo
  negativo → 400; `MigrationIT` con V18 (`RefugePriceIT`)
- [x] `docs/openapi.json` rigenerato; `./mvnw verify` verde

> **Fatta il 27/11** (scritta da Claude su richiesta). Differenze dal contratto sopra:
> - `Booking.create` non riceve il totale: lo calcola `Refuge.totalPriceCents(notti, ospiti)`, l'unico punto del
>   calcolo (usato anche dalla disponibilità), con `Math.multiplyExact`;
> - `changePrice` fuori intervallo lancia `BusinessRuleViolationException` (422, come la capacità), non
>   `IllegalArgumentException` (sarebbe un 500); dal web il 400 arriva prima, da `@Min/@Max`;
> - la disponibilità ha `?guests=` (1–20, default 1) e restituisce anche `guests`;
> - seed locale (su richiesta dell'utente, 28/11): un `UPDATE` in fondo a `R__local_seed.sql` dà a ogni rifugio senza
>   prezzo un prezzo base pseudo-casuale e stabile (25–60 €, da `hashtext(id)`); il seed OSM resta senza prezzi;
> - `spring.jackson.deserialization.accept-float-as-int=false`: `35.99` in un campo intero dà 400 invece di 35 (bug
>   trovato in review, `RefugePriceIT`);
> - provata sull'emulatore con l'app (M12 del piano mobile) il 28/11.

---

### Milestone 11 — Pagamenti online (Stripe, poi PayPal)

> **Fatta il 30/11 con Stripe** (scritta da Claude su richiesta; PayPal resta da fare). Dove questa sezione e
> l'[ADR-0029](adr/0029-pagamenti-online.md) non coincidono vale l'ADR: ritorno diretto a `geosentinel://` (niente rotta
> `/payments/return`), stato `CLOSING` e rimborsi fuori dalla transazione, `PaymentClosedEvent` e
> `PaymentReconciliationJob` al posto di `PaymentExpiredEvent` e `PaymentExpiryJob`, chiavi `checkout-<id>` e
> `refund-<id>`, minimo 0,50 €, `paidOnline` e `onlinePayment` nelle risposte; il sync di una scaduta risponde 200
> `CANCELLED` (il 409 arriva solo dal ritentativo della prenotazione); la cancellazione dell'account rimborsa con il job.
>
> Nuovo **ADR-0029** (pagamenti). Solo **modalità di test** (chiavi `sk_test_…`, carta 4242 4242 4242 4242): il
> progetto è una tesi e gira in locale, nessun pagamento vero.

**Obiettivo:** chi prenota un rifugio con un prezzo (e da M12 uno skipass) paga con carta dall'app; se annulla in
tempo viene rimborsato.

**Scelte (da fissare nell'ADR-0029):**
- **Porta `PaymentProvider`** in `payment/application` (è un sistema esterno: la regola D2 la ammette), adattatore
  `StripePaymentProvider`; `PayPalPaymentProvider` è il secondo adattatore, dopo (ultimo checkpoint).
- **Stripe Checkout (pagina ospitata da Stripe)**, aperta dall'app nel browser di sistema (Custom Tabs /
  `ASWebAuthenticationSession`). I dati della carta non passano mai né dall'app né dal backend: nessun SDK di Stripe
  nell'app KMP.
- **Ritorno nell'app:** `success_url` e `cancel_url` puntano a `GET /api/v1/payments/return?target=…&id=…`
  (pubblica, nessun dato), che risponde 302 verso `geosentinel://payments/return?...`. Così l'app riceve un
  callback con uno schema suo: su iOS `ASWebAuthenticationSession` si chiude da sola, su Android una Custom Tab con un
  intent filter sullo schema. Se Stripe accetta direttamente uno schema personalizzato come `success_url` (da
  verificare nella documentazione), la rotta di ritorno non serve. Il ritorno **non** conferma niente: conferma solo
  il sync.
- **Conferma senza webhook:** in locale Stripe non raggiunge il backend. Il backend chiede a Stripe lo stato della
  sessione quando l'app torna (`POST /bookings/{id}/payment/sync`) e in un job ogni minuto per i pagamenti in attesa.
  Il webhook (`checkout.session.completed`, firma `Stripe-Signature` verificata, id dell'evento univoco per
  l'idempotenza, rotta `permitAll` fuori dal rate limit) si aggiunge solo se servirà: in locale funziona solo con
  `stripe listen --forward-to`.
- **Posti tenuti durante il pagamento:** la prenotazione nasce `PENDING_PAYMENT` e **conta nella capacità**
  (altrimenti due persone pagano lo stesso letto). La sessione di Checkout scade dopo 35 minuti
  (`expires_at`, fissato quando nasce il pagamento): Stripe ne vuole almeno 30 **dalla creazione della sessione**
  (verificato il 30/11), quindi restano 5 minuti per ritentare se la prima chiamata fallisce. Scaduta senza
  pagamento, la prenotazione passa a `CANCELLED` e i posti si liberano.
- **Nessuna chiamata a Stripe con il lock sul rifugio (corretto il 30/11).** Con timeout di 2 s + 10 s e
  `lock_timeout = 3s`, uno Stripe lento farebbe fallire le altre prenotazioni di quel rifugio. Tre passi:
  1. `book` (transazione, con il lock): salva la prenotazione `PENDING_PAYMENT` e il pagamento `PENDING`, poi commit;
  2. `openCheckout` (**fuori** da ogni transazione): crea la sessione su Stripe;
  3. una transazione breve salva `provider_ref` e `checkout_url` con un `UPDATE` condizionale
     (`status = 'PENDING' AND provider_ref IS NULL`). Con 0 righe si rilegge il pagamento: se un retry ha già
     salvato la sessione si restituisce il suo URL; se nel frattempo è scaduto si chiama `expire` → 409
     `payment-expired`.

  Il coordinamento sta in un bean di `refuge/application` **senza** `@Transactional`, chiamato dal controller (una
  chiamata interna a `book` salterebbe il proxy). Stripe giù → 503, la prenotazione resta `PENDING_PAYMENT` e il
  retry con la stessa `Idempotency-Key` riparte dal passo 2. Se nessuno ritenta, il job la fa scadere: senza
  `provider_ref` non chiama Stripe, perché l'URL non è mai stato consegnato e nessuno può averla pagata.
- **Gara all'ultimo secondo:** prima di annullare una prenotazione scaduta, il job chiama `expire` sulla sessione; se
  Stripe risponde che è già pagata, la conferma invece di annullarla.
- **Rimborso:** l'annullamento di una prenotazione pagata prima del check-in rimborsa tutto. Dopo il check-in
  l'annullamento è già vietato (`Booking.cancel`). Una politica a percentuali si aggiunge se servirà.
- **Idempotenza verso Stripe:** header `Idempotency-Key` = id del pagamento sulla creazione della sessione e sul
  rimborso: un retry non crea una seconda sessione né un secondo rimborso.
- **Niente ciclo `refuge → payment → refuge`:** `refuge` chiama `PaymentService` per avviare e rimborsare;
  `payment` pubblica `PaymentSucceededEvent(paymentId, targetType, targetId)` e `PaymentExpiredEvent(…)`, che
  `refuge` (e poi `ski`) ascolta con `@EventListener` nella stessa transazione per confermare o annullare.
- **Cancellazione dell'account:** le prenotazioni future pagate si annullano **con rimborso**; le righe di `payments`
  restano (servono alla contabilità) con `user_id = NULL`.
- **Chiamate HTTP:** la scelta tra `RestClient` e l'SDK `stripe-java` va nell'ADR. Servono quattro chiamate
  form-encoded: creazione della sessione, lettura, expire, rimborso. Con `RestClient` serve la request factory
  fissata (trappola di `httpclient5`, vedi `CLAUDE.md`) e timeout di 2 s + 10 s. Errori di rete, timeout e 5xx →
  `PaymentUnavailableException` → 503 `payment-unavailable` con `Retry-After`.
- **Configurazione:** `STRIPE_SECRET_KEY` nel `.env` (in `.env.example` solo il nome); `geosentinel.payments.enabled`
  spento di default: spento, i rifugi con un prezzo si prenotano come oggi (si paga in rifugio). Nei test un
  `PaymentProvider` finto con `@MockitoBean`: **mai chiamate vere in CI**.

**Dati — `V19__payments.sql`:**
| Tabella / modifica | Contenuto |
|---|---|
| `payments` | `id uuid PK`, `user_id uuid NULL` FK `users(id)` con indice, `target_type varchar(20) NOT NULL CHECK IN ('REFUGE_BOOKING','SKI_PASS_BOOKING')`, `target_id uuid NOT NULL`, `provider varchar(20) NOT NULL CHECK IN ('STRIPE','PAYPAL')`, `provider_ref varchar(255) NULL UNIQUE` (id della sessione), `checkout_url text NULL` (per restituire lo stesso URL ai retry; `provider_ref` e `checkout_url` si salvano insieme), `amount_cents integer NOT NULL CHECK (amount_cents > 0)`, `status varchar(20) NOT NULL CHECK IN ('PENDING','PAID','EXPIRED','REFUNDED')`, `expires_at timestamptz NOT NULL`, `paid_at`, `refunded_at`, `created_at`; `UNIQUE (target_type, target_id)`; indice parziale su `expires_at WHERE status = 'PENDING'` per il job |
| `bookings` | `DROP CONSTRAINT` del CHECK su `status` e di nuovo con `'PENDING_PAYMENT'` |

**Contratti:**
```java
// payment/application
public interface PaymentProvider {
    CheckoutSession createCheckout(UUID paymentId, int amountCents, String description, Instant expiresAt); // (providerRef, checkoutUrl)
    ProviderStatus fetchStatus(String providerRef);     // PAID, OPEN, EXPIRED
    ProviderStatus expire(String providerRef);          // PAID se nel frattempo è stata pagata
    void refund(String providerRef, UUID paymentId);    // rimborso totale, idempotente
}
public class PaymentService {
    PaymentView register(UUID userId, PaymentTarget target, int amountCents); // solo DB, nella transazione della prenotazione
    PaymentStart openCheckout(PaymentTarget target, String description); // fuori transazione; se checkout_url c'è già, lo restituisce senza chiamare Stripe
    PaymentView sync(UUID userId, PaymentTarget target); // rilegge da Stripe; 404 se non tuo
    void refund(PaymentTarget target);                   // ultima istruzione della transazione di cancel (effetto irreversibile per ultimo)
    void deleteAllOf(UUID userId);                       // user_id = NULL, niente cancellazione
}
// payment/application/PaymentExpiryJob: ogni 60 s; `@Scheduled` spento nei test, che lo chiamano direttamente
// refuge: book() con prezzo e pagamenti accesi → PENDING_PAYMENT + register(); dopo il commit openCheckout()
// BookingResponse: + checkoutUrl (nullable), paymentExpiresAt (nullable)
POST /api/v1/bookings/{id}/payment/sync    operationId syncBookingPayment   → BookingResponse
```
- **`PENDING_PAYMENT` conta come `CONFIRMED` ovunque si leggono posti o limiti.** È la modifica più facile da
  dimenticare. Oggi `'CONFIRMED'` o `BookingStatus.CONFIRMED` compaiono in cinque punti, da rivedere uno per uno:
  - `BookingRepository.maxNightlyOccupancy` (capacità per notte, anche nella disponibilità);
  - la query `MAX(check_out)` usata dal 409 di `updateCapacity`;
  - `findActiveOverlappingBookings`;
  - il limite per utente di `book` (`countByUserIdAndStatusAndCheckOutAfter`, ADR-0021);
  - `cancelAllFutureOf`: la cancellazione dell'account deve annullare anche quelle in attesa, chiudendo la sessione
    di Stripe.
  Il modo più corto: una costante `ACTIVE_STATUSES = (CONFIRMED, PENDING_PAYMENT)` e `status IN (...)` nelle query.
- `Booking.isSameRequest` invariato: un retry con la stessa `Idempotency-Key` restituisce la prenotazione in attesa
  con lo **stesso** `checkoutUrl`, letto da `payments.checkout_url` (nessuna seconda sessione). Se è ancora `NULL`
  riparte da `openCheckout`.
- **Stessa chiave verso Stripe, stessi parametri:** `expires_at`, importo, descrizione e URL di ritorno devono essere
  identici a ogni retry, altrimenti Stripe risponde errore. Per questo `expires_at` si legge da `payments` e non si
  ricalcola. Limite: Stripe ripete anche un `500` salvato con quella chiave; in quel caso la prenotazione scade e
  l'utente ne fa un'altra.
- Errori nuovi in `ProblemTypes`: `payment-unavailable` (503), `payment-expired` (409: sync o "paga ora" dopo la
  scadenza).

**Checkpoint:**
- [x] `PaymentServiceTest` (provider finto): avvio; sync pagato → evento e prenotazione `CONFIRMED`; scaduta →
  `CANCELLED`; gara: scaduta ma `expire` risponde `PAID` → `CONFIRMED`
- [x] `StripePaymentProviderTest` (`MockRestServiceServer`, o il client finto dell'SDK): importo, `expires_at`,
  `Idempotency-Key`; 5xx → `PaymentUnavailableException`
- [x] IT: Stripe lento sul primo `createCheckout` → un'altra prenotazione dello stesso rifugio non aspetta il lock;
  Stripe giù → 503, poi retry con la stessa chiave → 200 con `checkoutUrl` e una sola riga in `payments`; secondo
  retry → stesso URL, nessuna nuova chiamata a Stripe
- [x] IT di concorrenza (`@RepeatedTest(5)`): 10 posti, 20 prenotazioni in parallelo con pagamento → 10 × 201 e
  10 × 409 (i posti in attesa contano)
- [x] IT: annullamento di una prenotazione pagata → rimborso chiamato una volta; Stripe giù → 503 e prenotazione
  ancora `CONFIRMED`; account cancellato → rimborso e `payments.user_id` `NULL`
- [x] Dal vivo con le chiavi di test: pagamento con 4242… → `CONFIRMED`; carta rifiutata (4000 0000 0000 0002) →
  resta in attesa e scade (scadenza provata spostando `expires_at`); rimborso visibile nella dashboard di test di Stripe
- [x] **PayPal:** vedi M11.1 qui sotto

#### M11.1 — Scelta tra carta e PayPal (deciso il 30/11, prima di M12)

> PayPal passa **da Stripe** (metodo di pagamento di Checkout), non da un secondo adattatore: rimborsi, scadenze e
> riconciliazione restano quelli di M11. Verificato il 30/11: la sandbox accetta una sessione con il solo `paypal`. La
> schermata di PayPal nella sandbox è simulata da Stripe; PayPal vero richiederebbe di attivare l'account. Aggiornare
> l'ADR-0029. La scelta avviene in una pagina dell'app (M13.1 del piano mobile).

- **Prenotazione:** `createBooking` crea `PENDING_PAYMENT` e il pagamento, senza chiamare Stripe: niente più 503 né 409
  `payment-expired` da quella rotta. `checkoutUrl` è `null` finché non si sceglie un metodo.
- **Nuova rotta** `POST /api/v1/bookings/{id}/payment/checkout` (`operationId` `startBookingCheckout`), corpo
  `{"method": "CARD" | "PAYPAL"}` → `BookingResponse` con `checkoutUrl`. 404 se non è tua, 409 `payment-expired` se il
  tempo è finito, 503 `payment-unavailable` se Stripe non risponde. Su una prenotazione non più in attesa risponde 200
  con lo stato attuale, senza chiamare Stripe.
- **Stesso metodo richiesto due volte:** stessa sessione e stesso URL.
- **Cambio di metodo:** si chiude la sessione precedente; se risulta pagata si conferma la prenotazione e **non** se ne
  apre un'altra (nessuno paga due volte). Altrimenti la si sostituisce con un `UPDATE` condizionale
  (`provider_ref` = quello chiuso); con 0 righe ha vinto un'altra richiesta: si chiude la sessione nuova e si rilegge.
- **Sessione chiusa per cambiare metodo:** il sync e il job possono vederla `EXPIRED` prima della sostituzione. Non
  devono annullare la prenotazione: una sessione scaduta conta solo se è ancora quella salvata e la **nostra** scadenza
  è passata; altrimenti il pagamento torna senza sessione.
- **Scadenza:** i 35 minuti restano la nostra scadenza (`expires_at`) e la fa rispettare il job, che chiude la sessione.
  Verso Stripe `expires_at` = nostra scadenza + 31 minuti, fisso: Stripe ne vuole almeno 30 dalla creazione, quindi il
  metodo si può scegliere e cambiare fino all'ultimo. Cade il limite dei 5 minuti (`PROVIDER_MIN_TTL`). Se il pagamento
  arriva tra la nostra scadenza e il giro del job, conta come pagato.
- **Dati — `V20__payment_method.sql`:** `payments.method varchar(10) NULL CHECK IN ('CARD','PAYPAL')` (`NULL` finché non
  si sceglie; `CARD` per le righe di V19 con una sessione) e `payments.checkout_attempt integer NOT NULL DEFAULT 0`.
- **Idempotenza verso Stripe:** chiave `checkout-<id>-<tentativo>`. Il tentativo aumenta a ogni cambio di metodo: con la
  chiave di prima, tornando alla carta Stripe restituirebbe la vecchia sessione già chiusa.
- **Porta:** `createCheckout` riceve anche metodo e tentativo; `payment_method_types[0]` = `card` o `paypal`. Con PayPal
  conta sempre `payment_status = paid` (una sessione completata ma non pagata resta in attesa).
- **Sync:** non crea più la pagina mancante, perché non conosce il metodo.
- **Fatta il 30/11** (scritta da Claude su richiesta). Differenze: 31 minuti invece di 30 verso Stripe (scarto tra gli
  orologi); la sessione chiusa si toglie **prima** di creare la nuova (con un 503 resterebbe salvato un URL morto) e la
  scelta si registra prima di chiamare Stripe (stessa chiave con due metodi = 400); stesso metodo richiesto di nuovo →
  si rilegge lo stato da Stripe; sessione completata ma non incassata → 503 sul cambio.
- **Contratto:** `paymentMethod` (nullable) in `BookingResponse`; enum nuovo, quindi app aggiornata nello stesso giro.

**Checkpoint M11.1:**
- [x] `StripePaymentProviderTest`: metodo e chiave con il tentativo
- [x] IT: doppio tocco sullo stesso metodo → un solo URL; carta → PayPal → carta → tre sessioni, le prime due chiuse;
  cambio con la prima già pagata → `CONFIRMED` e nessuna nuova sessione; cambio dopo la scadenza → 409; prenotazione
  altrui → 404; Stripe giù → 503 e poi retry
- [x] IT di concorrenza (`@RepeatedTest(20)`): scelte diverse in parallelo, e scelta in gara con sync, job e
  annullamento → mai due sessioni aperte, mai una prenotazione annullata dopo un pagamento senza rimborso
- [x] Dal vivo con la sandbox: PayPal approvato → `CONFIRMED`; PayPal rifiutato → in attesa, poi carta; rimborso di un
  pagamento PayPal

---

### Milestone 12 — Impianti sciistici della Calabria e skipass

> Su M10 e M11. Scritta da Claude su richiesta (01/12).

**Obiettivo:** sulla mappa ci sono gli impianti sciistici della Calabria; per ognuno l'app dice se oggi è aperto o
chiuso e perché; se è aperto si prenota (e si paga) lo skipass giornaliero.

**Cosa c'è in OpenStreetMap (letto il 26/11 da `tools/osm-import/.cache/sud.osm.pbf`):** in Calabria non ci sono
aree `landuse=winter_sports`. Ci sono 22 tratti `aerialway=*` e 34 piste `piste:type=downhill`, raggruppati in
quattro località:
| Località | Centro (lat, lon) | Impianti in OSM | Piste in OSM |
|---|---|---|---|
| Gambarie d'Aspromonte | 38,16 / 15,85 | seggiovie Gambarie–Monte Scirocco e Monte Scirocco–Nardello, skilift Telese e Nino Martino | 5 con nome (Sud, Azzurra, Nord, Telese, Nino Martino) |
| Lorica – Monte Botte Donato (Sila Grande) | 39,27 / 16,48 | Funivia Lorica (cabinovia), seggiovia Valle del Cavaliere, skilift Valle d'Inferno 1 e 2 | 5, senza nome |
| Camigliatello Silano – Monte Curcio (Sila Grande) | 39,32 / 16,42 | Cabinovia Monte Curcio | 3 (Rossa, Blu) |
| Sila Piccola, 39,19 / 16,65 (**Villaggio Palumbo**, confermato l'01/12: in OSM dista 381 m dagli impianti, che non hanno nome) | 39,19 / 16,65 | 2 seggiovie, 1 skilift, 1 tappeto | 11, senza nome |

Il gruppo a 40,14 / 15,84 (Monte Sirino) sta in **Basilicata**, dentro il riquadro ma fuori dal confine: lo scarta
il ritaglio sul confine regionale di `build_seed.sql`. Altre località calabresi (es. Ciricilla, la neve nordica del
Pollino) non hanno impianti di risalita in OSM: si aggiungono a mano se servono.

**Scelte:**
- Feature nuova `ski/` (`domain`, `application`, `infrastructure`, `web`), come `refuge`.
- **Import da OSM:** senza aree e con impianti spesso senza nome, il raggruppamento automatico non regge. In
  `build_seed.sql` una piccola tabella scritta a mano (nome + punto delle quattro località); per ognuna il seed
  conta impianti e piste entro 3 km e costruisce l'area come inviluppo convesso (`ST_ConvexHull`) di impianti e
  piste. Prezzo, capienza e stagione OSM non li ha: nel seed OSM restano `NULL` e li imposta il gestore; il seed
  locale ne mette di prova.
- **Aperto o chiuso.** Non c'è un dato in tempo reale sulla neve, quindi lo stato è indicativo e l'app lo dice:
  1. se il gestore ha impostato uno stato manuale ancora valido (`override_status` fino a `override_until`), vale
     quello (motivo `MANAGER`): es. chiuso per mancanza di neve, aperto in anticipo;
  2. altrimenti aperto se oggi è dentro la stagione (`season_start`…`season_end`, giorno e mese, anche a cavallo
     d'anno: dicembre → marzo), chiuso fuori (motivo `SEASON`);
  3. senza stagione impostata → `UNKNOWN` (motivo `NOT_CONFIGURED`, non prenotabile).
  Lo stato si calcola nel service con il bean `Clock` e non si salva: così non serve un job che lo aggiorni.
- **Skipass giornaliero:** prezzo a persona al giorno (`price_per_day_cents`), capienza giornaliera
  (`daily_capacity`), da 1 a 7 giorni consecutivi, e **ogni giorno deve risultare aperto**. Stesso schema di
  `RefugeBookingService.book`: lock sulla riga dell'impianto → chiave di idempotenza → date → capacità **giorno per
  giorno** (`generate_series` sui giorni, estremi inclusi) → pagamento (M11) → save.
- Ruoli: crea e gestisce un impianto un `PARK_MANAGER` (diventa il suo `managerId`, come per i rifugi) o un ADMIN.
- Rotte pubbliche in lettura, **disponibilità compresa** (non contiene dati personali, e così basta un solo
  matcher `GET /api/v1/ski-resorts/**` in `permitAll`), con ETag debole in `HttpCacheConfig` **e** `PUBLIC_CATALOG`.
  Lo skipass sta sotto `/ski-passes`, fuori da quel matcher (stesso motivo per cui i pericoli stanno sotto
  `/hazards` e non sotto `/trails/**`).
  La risposta contiene lo stato calcolato per oggi, quindi l'ETag cambia da solo al cambio di stagione.

**Dati — `V22__ski_resorts.sql`:**
| Tabella | Contenuto |
|---|---|
| `ski_resorts` | `id`, `name varchar(120) NOT NULL`, `location geometry(Point,4326) NOT NULL` (+ GiST su `::geography`), `area geometry(Polygon,4326) NULL`, `altitude_min_m`, `altitude_max_m`, `lifts_count smallint NULL`, `pistes_count smallint NULL`, `season_start varchar(5) NULL` e `season_end varchar(5) NULL` (`MM-DD`, CHECK con regex, entrambe o nessuna), `override_status varchar(10) NULL CHECK IN ('OPEN','CLOSED')`, `override_until date NULL` (insieme a `override_status`), `price_per_day_cents integer NULL`, `daily_capacity integer NULL CHECK (daily_capacity > 0)`, `manager_id uuid NULL` FK, `version`, auditing |
| `ski_pass_bookings` | `id`, `resort_id` FK con indice, `user_id` FK con indice, `first_day date`, `last_day date` (`CHECK last_day >= first_day AND last_day - first_day < 7`), `skiers smallint CHECK (skiers BETWEEN 1 AND 10)`, `status` (`PENDING_PAYMENT`, `CONFIRMED`, `CANCELLED`), `total_price_cents integer NULL`, `idempotency_key uuid NOT NULL`, `UNIQUE (user_id, idempotency_key)`, auditing |

**Contratti:**
```java
// ski/domain
enum SkiResortStatus { OPEN, CLOSED, UNKNOWN }     enum StatusReason { SEASON, MANAGER, NOT_CONFIGURED }
ResortStatus SkiResort.statusOn(LocalDate day)      // pura, testata senza Spring
// ski/application
public class SkiResortService {
    List<SkiResortSummaryView> findNearby(double lon, double lat, double radiusM, int limit); // ≤ 50 km, come i rifugi
    SkiResortView get(UUID id);                                                  // con statusOn(oggi)
    SkiPassAvailabilityView availability(UUID id, LocalDate from, LocalDate to); // per giorno: aperto, posti liberi; più il totale
    SkiPassResult book(UUID userId, UUID idempotencyKey, SkiPassCommand cmd);    // @PreAuthorize HIKER
    void cancel(UUID userId, UUID bookingId);                                    // rimborso se pagato e prima di first_day
    SkiResortView updateSettings(UUID actorId, boolean isAdmin, UUID id, SkiResortSettings s);  // stagione, prezzo, capienza
    SkiResortView setOverride(UUID actorId, boolean isAdmin, UUID id, long expectedVersion,
                              SkiResortStatus status, LocalDate until);           // status null = togli
    void cancelAllFutureOf(UUID userId);
}
// ski/web
GET    /api/v1/ski-resorts/nearby             listNearbySkiResorts      (pubblica, ETag)
GET    /api/v1/ski-resorts/{id}               getSkiResort              (pubblica, ETag)
GET    /api/v1/ski-resorts/{id}/availability  getSkiPassAvailability    (pubblica, senza ETag: cambia a ogni prenotazione)
PUT    /api/v1/ski-resorts/{id}/settings      updateSkiResortSettings  (If-Match; sostituisce tutto)
PUT    /api/v1/ski-resorts/{id}/override      setSkiResortOverride      (If-Match: c'è @Version)
POST   /api/v1/ski-passes                     bookSkiPass               (Idempotency-Key obbligatoria)
GET    /api/v1/ski-passes/my                  listMySkiPasses           (paginata, sort in whitelist)
GET    /api/v1/ski-passes/{id}                getSkiPass
DELETE /api/v1/ski-passes/{id}                cancelSkiPass
POST   /api/v1/ski-passes/{id}/payment/checkout  startSkiPassCheckout  (carta o PayPal, come startBookingCheckout di M11.1)
POST   /api/v1/ski-passes/{id}/payment/sync   syncSkiPassPayment
```
- Errore nuovo: `resort-closed` (422: uno dei giorni richiesti è chiuso). `capacity-exceeded` (409) esiste già.
- **Fatta l'01/12** (scritta da Claude su richiesta). Differenze dal contratto sopra:
  - `PUT` e `If-Match` anche su `settings`: sovrascrive quattro campi, e con un `PATCH` quelli assenti sparirebbero;
  - `version` nel corpo e non nell'ETag: con l'ETag = versione il 304 nasconderebbe il cambio di stagione;
  - due service, `SkiResortService` e `SkiPassService`, più `SkiPassCheckoutService` fuori dalle transazioni;
  - "oggi" è il giorno in Europe/Rome; disponibilità al massimo 31 giorni, skipass attivi al massimo 5 per utente;
  - capienza sotto i posti venduti → 409; chiudere è sempre permesso: gli skipass restano, `cancellable` è vero anche il
    primo giorno se l'impianto è chiuso, con rimborso. Nessun avviso automatico a chi ha lo skipass (limite noto);
  - nessuna API crea impianti: arrivano dall'import. La quarta località è Villaggio Palumbo (a 400 m dagli impianti).
- L'area esce come GeoJSON con un record `GeoJsonPolygon` in `shared/web/geo`, validato nel costruttore come
  `GeoJsonLineString`.

**Checkpoint:**
- [x] `SkiResortTest`: stagione dicembre → marzo (1 gennaio aperto, 1 luglio chiuso); override scaduto ignorato;
  stagione assente → `UNKNOWN`
- [x] IT di concorrenza (`@RepeatedTest(5)`): capienza giornaliera 10, 30 prenotazioni parallele dello stesso giorno →
  10 × 201 e 20 × 409
- [x] IT: due giorni di cui uno chiuso → 422 `resort-closed`; retry con la stessa chiave → 200 e una sola riga;
  annullamento di uno skipass pagato → rimborso; ETag e 304 sulla GET pubblica; account cancellato → skipass futuri
  annullati
- [x] Import OSM: le quattro località arrivano nel seed con l'area, il Sirino no; `MigrationIT` con V22
- [x] `docs/openapi.json` rigenerato; `./mvnw verify` verde

---

### Milestone 13 — Funghi: stagione vicino ai sentieri e posti segnalati

> **Scritta da Claude su richiesta dell'utente (07/12).** Prima dei testi per l'utente, verifica le regole vere: in Calabria la raccolta dei funghi
> è regolata da una **legge regionale** (autorizzazione o tesserino, giorni consentiti, chili per persona), e nei
> parchi (Sila, Aspromonte, Pollino) valgono anche i regolamenti del parco, con zone dove è vietata. Numero della
> legge, limiti e fonti vanno cercati e citati: non scriverli a memoria.

**Obiettivo:** vicino a un sentiero l'app dice quali funghi sono in stagione in questo periodo; gli utenti segnano i
posti dove li hanno trovati, privati (un diario) o pubblici.

**Scelte:**
- **Catalogo delle specie statico**, uguale per tutti: migrazione **ripetibile** `db/migration/R__mushroom_species.sql`
  (gira in tutti i profili e si può correggere; `INSERT … ON CONFLICT (code) DO UPDATE`). Una ventina di specie comuni
  in Calabria, comprese le **velenose e mortali** che si confondono con quelle commestibili (es. *Amanita
  phalloides*). Per ogni specie: mesi della stagione, fascia di quota, habitat (faggio, castagno, pino laricio,
  querce…), commestibilità secondo la fonte, specie con cui si confonde, fonte. I dati vengono da fonti citabili
  (guide micologiche, ASL, enti regionali): da cercare e citare nel file.
- **"In stagione"** = il mese di oggi è dentro la stagione della specie e, se l'app manda la quota (la ricava già dal
  profilo altimetrico), la quota è dentro la fascia. Niente meteo per ora: "dopo le piogge" (Open-Meteo, senza
  chiave) è un'estensione da decidere se servirà.
- **Posti segnalati:** un punto, la specie (facoltativa), la data del ritrovamento, una nota (≤ 500 caratteri) e la
  **visibilità scelta da chi segnala**: `PRIVATE` (solo lui) o `PUBLIC` (tutti gli utenti autenticati). Un
  `PARK_MANAGER` può **nascondere** un posto pubblico (es. in una zona dove la raccolta è vietata); nascosto, lo vede
  solo chi l'ha segnalato. `reporterId` mai nella risposta (come per i pericoli): solo `mine: boolean`.
- I posti si leggono solo da autenticati (non sono catalogo pubblico): niente ETag, `no-store`.
- **Matcher:** in `permitAll` e in `PUBLIC_CATALOG` solo i due path esatti `GET /api/v1/mushrooms/species` e
  `GET /api/v1/mushrooms/season`, **mai** `/api/v1/mushrooms/**`: sotto lo stesso prefisso c'è `POST
  /mushrooms/identify`, che costa e deve restare autenticato.
- Limite: 30 posti al giorno per utente, nel giorno di Europe/Rome. Si contano le **creazioni**, non le righe vive:
  la review di sicurezza ha mostrato che "30, cancella, altri 30" aggirava il conteggio delle righe. Il contatore è
  `mushroom_spot_daily_counts(user_id, day, created)`, incrementato con un upsert atomico (`INSERT … ON CONFLICT DO
  UPDATE … RETURNING`): la riga fa da lock tra richieste simultanee e non serve un advisory lock. Il 31° posto riceve
  `RateLimitExceededException`, cioè 429 con `Retry-After` fino alla mezzanotte di Roma, e il rollback annulla
  l'incremento.
- Visibilità, oscuramento e cancellazione sono `UPDATE`/`DELETE` condizionali (`hideIfPublic`, `updateVisibility`,
  `deleteOwned`), mai modifiche dell'entità senza versione: un oscuramento simultaneo al passaggio a privato non tocca
  nulla. `found_on` va dal 2000-01-01 a oggi; nota e codice della specie senza il carattere NUL (sarebbe un 500 di
  PostgreSQL). Anche "`found_on` non nel futuro" usa il giorno di Roma. Niente
  foto dei posti per ora: si aggiungono con un `MediaTargetType` nuovo se serviranno.
- **Correzioni del 07/12 (confermate dall'utente):**
  1. aggiunta `GET /api/v1/mushroom-spots/{id}` (`getMushroomSpot`). Risponde 404 se il posto è privato e non tuo,
     oppure se è nascosto e non tuo;
  2. limite giornaliero come sopra (429, non il 422 dell'ADR-0021);
  3. `changeVisibility(PUBLIC)` su un posto nascosto **non** azzera `hidden_at`: chi l'ha segnalato non annulla la
     decisione del gestore;
  4. `hide` su un posto già nascosto risponde 200 senza cambiare nulla; su un posto `PRIVATE` risponde 404, perché il
     gestore non deve sapere che esiste;
  5. `mushroom_species` **fuori** dal `TRUNCATE` di `AbstractIntegrationTest` (`R__` non la ripopola tra un test e
     l'altro); nel `TRUNCATE` entra solo `mushroom_spots`.
- La risposta di un posto porta `mine` e `hidden` (per l'etichetta "Nascosto dal parco" del proprietario), mai
  `reporterId` né `hiddenBy`.

**Fonti verificate (07/12):**
- **Regole:** L.R. Calabria 26/11/2001 n. 30, testo coordinato con le L.R. 9/2009, 47/2011 e 53/2017
  ([PDF del Consiglio regionale](http://www.consiglioregionale.calabria.it/upload/istruttoria/legge-regionale-26-11-2001-n-30-calabria.pdf),
  aggiornato al 26/01/2026). Cosa prevede:
  - art. 3: misure minime del cappello, raccolta solo di giorno, dai 14 anni con tessera;
  - art. 4: vietati rastrelli e uncini, contenitori rigidi e forati, mai buste di plastica;
  - art. 5 e 5-ter: per i residenti tessera amatoriale con 3 kg al giorno (5 kg nei comuni montani), professionale
    con 10 kg; per i non residenti permesso micologico-turistico (3, 7 o 30 giorni) con 3 kg;
  - art. 5-bis: vietata nelle riserve integrali e nelle aree indicate dalla Giunta; nelle aree protette regionali
    autorizzano gli enti gestori;
  - Allegato D: specie protette;
  - art. 14: sanzioni da 100 a 500 €.
  
  La legge non nomina i parchi nazionali: per Pollino, Sila e Aspromonte l'app rimanda alle regole dell'Ente parco
  senza riassumerle.
- **Catalogo:**
  - stagione e habitat dalle schede "in Calabria da … a …" di ISPRA, MLG 184/18 e 185/18 (museo micologico di Acri);
  - commestibili: L.R. 30/2001 art. 3 c. 1 e Allegato C;
  - tossiche e mortali: Ministero della Salute, "I funghi: guida alla prevenzione delle intossicazioni" (F. Assisi,
    CAV Milano);
  - sosia: stesso opuscolo (ovolo di *A. caesarea* contro *A. phalloides*, *A. caesarea* contro *A. muscaria*).
  
  Entrano solo le specie che hanno **entrambe** le fonti: 11 specie, non una ventina. Le schede non danno quote,
  quindi `altitude_min_m`/`altitude_max_m` restano NULL: con i dati veri il filtro della quota non esclude nulla
  (la logica è comunque testata). Escluse:
  - *A. pantherina*: la scheda di Acri è della var. *abietina*;
  - *Cantharellus*, *Macrolepiota procera* e altre: la commestibilità sta nell'Allegato I del DPR 376/1995, di cui
    esiste solo una scansione non leggibile.

**Dati — `V23__mushrooms.sql` + `R__mushroom_species.sql`:**
| Tabella | Contenuto |
|---|---|
| `mushroom_species` | `code varchar(60) PK` (es. `boletus-edulis`), `scientific_name varchar(120) NOT NULL UNIQUE`, `common_name_it varchar(120) NOT NULL`, `edibility varchar(20) NOT NULL CHECK IN ('EDIBLE','NOT_EDIBLE','TOXIC','DEADLY')`, `season_from_month smallint NOT NULL`, `season_to_month smallint NOT NULL` (anche a cavallo d'anno), `altitude_min_m`, `altitude_max_m` NULL, `habitat varchar(200)`, `lookalike_codes varchar(60)[] NOT NULL DEFAULT '{}'`, `source varchar(300) NOT NULL`. La tabella la crea V23, i dati li mette R__ |
| `mushroom_spots` | `id`, `reporter_id uuid NOT NULL` FK con indice, `location geometry(Point,4326) NOT NULL` (+ GiST su `::geography`), `species_code` FK `NULL`, `found_on date NOT NULL`, `note varchar(500) NULL`, `visibility varchar(10) NOT NULL CHECK IN ('PRIVATE','PUBLIC')`, `hidden_at timestamptz NULL`, `hidden_by uuid NULL`, auditing |

**Contratti:**
```java
// mushroom/application
public class MushroomSeasonService {
    List<SpeciesView> inSeason(LocalDate day, Integer altitudeM);   // day null → oggi dal Clock
    List<SpeciesView> catalog();
    Optional<SpeciesView> byScientificName(String name);             // serve a M14
}
public class MushroomSpotService {
    SpotView create(UUID userId, CreateSpotCommand cmd);             // found_on non nel futuro
    List<SpotView> findNearby(UUID userId, double lon, double lat, double radiusM, int limit); // propri + pubblici non nascosti, ≤ 50 km
    PagedModel<SpotView> mine(UUID userId, Pageable p);
    SpotView changeVisibility(UUID userId, UUID spotId, Visibility v);  // 404 se non tuo
    void delete(UUID userId, UUID spotId);                              // proprietario o ADMIN
    SpotView hide(UUID managerId, UUID spotId);                         // PARK_MANAGER, solo PUBLIC
    void deleteAllOf(UUID userId);                                      // cancellazione dell'account
}
// mushroom/web
GET    /api/v1/mushrooms/species               listMushroomSpecies           (pubblica, ETag)
GET    /api/v1/mushrooms/season?date&altitude  listMushroomsInSeason         (pubblica, ETag)
POST   /api/v1/mushroom-spots                  createMushroomSpot
GET    /api/v1/mushroom-spots/nearby           listNearbyMushroomSpots
GET    /api/v1/mushroom-spots/mine             listMyMushroomSpots           (paginata)
GET    /api/v1/mushroom-spots/{id}             getMushroomSpot
PATCH  /api/v1/mushroom-spots/{id}/visibility  changeMushroomSpotVisibility
POST   /api/v1/mushroom-spots/{id}/hide        hideMushroomSpot
DELETE /api/v1/mushroom-spots/{id}             deleteMushroomSpot
```
- `SpeciesResponse` porta sempre `edibility` e `lookalikeCodes`: l'app li mostra **solo** insieme all'avviso (M15 del
  piano mobile).

**Checkpoint:**
- [x] `MushroomSeasonServiceTest`: stagione a cavallo d'anno; quota fuori fascia esclusa; quota assente ignorata;
  giorno di default nel fuso di Roma
- [x] IT (`MushroomIT`, 8 test): un posto `PRIVATE` non lo vede un altro utente (né in lista né per id); `PUBLIC` sì;
  nascosto dal gestore → sparisce per gli altri e resta per il segnalatore, anche se lo rimette pubblico;
  `reporterId` assente dal JSON; account cancellato → nessun posto rimasto; 31° posto del giorno → 429, anche dopo
  una cancellazione; 10 richieste simultanee con 25 posti già creati → esattamente 5 passano
- [x] `R__mushroom_species.sql` con la fonte su ogni riga; `MigrationIT` con V23 e la ripetibile
- [x] `docs/openapi.json` rigenerato; review Java e di sicurezza (07/12, nessun problema alto, correzioni applicate)

#### M13.1 — Foto e post dei posti (07/12, V24, scritta da Claude su richiesta)
- `MediaTargetType.MUSHROOM_SPOT` (V24 allarga il `CHECK` di `media_files.entity_type`). Pubblica chi vede il posto
  (`MushroomSpotService.isVisibleTo`: proprietario sempre, gli altri solo se pubblico e non nascosto), altrimenti
  404: un posto privato è il **diario** del proprietario, uno pubblico è un **feed** in cui pubblica chiunque lo veda.
- `GET /mushroom-spots/{id}/posts` (`listMushroomSpotPosts`, paginato, sort solo `createdAt`): ogni post ha l'URL
  firmato, il nome dell'autore (`UserQueryService.displayNamesOf`), `mine` e `canDelete` (autore, proprietario del
  posto o `ADMIN`: il proprietario modera il suo feed). `SpotResponse.coverMediaId` + `coverUrl` (nullable): la
  prima foto con il suo URL, così la griglia dell'app non fa una richiesta per riquadro (rate limit 60/min).
- **Revoca dei link:** quando il posto diventa privato o nascosto (`MushroomSpotRestrictedEvent`) ogni foto pronta
  si copia su una chiave nuova (`ObjectStorage.copyObject` + `MediaFile.rekey`) e la vecchia si cancella dopo il
  commit (le nuove dopo un rollback): gli URL già rilasciati smettono subito di funzionare. Se MinIO è giù il
  cambio di visibilità risponde 503 (fail-closed).
- **Corse con la cancellazione:** `confirmUpload` prende il lock sul posto (`lockVisibleTo`, `PESSIMISTIC_WRITE`) e
  ricontrolla la visibilità; se il posto non c'è più o non è più visibile la foto si cancella e risponde 404
  (`noRollbackFor`). Cancellando un posto (`MushroomSpotDeletedEvent`) si cancellano le sue foto nella stessa
  transazione; con l'account le cancella `MediaService.deleteAllOf`.
- **Tetto:** 50 foto per utente per posto (pronte più upload in corso recenti), oltre 422 `media-limit-reached`.
- [x] `MediaUploadIT`: `mushroomSpotPostsFollowVisibilityAndOldLinksAreRevoked`,
  `photoConfirmedAfterSpotDeletionLeavesNothing`, `photosPerSpotAreLimited` (MinIO vero).
- **Limiti noti accettati:** un telefono che ha già visto una foto la tiene nella cache di Coil; il nome di chi
  pubblica è visibile a chi vede il posto pubblico.

---

### Milestone 14 — Riconoscimento dei funghi da foto con l'AI (proxy)

> **Superata l'08/12, mai scritta:** il riconoscimento gira sul telefono (sezione "M14" qui sotto, ADR-0030).
> I checkpoint di questa versione non valgono più.

> Su M13. Nuovo **ADR-0030**. Il codice lo scrivi tu.

**Obiettivo:** l'utente fotografa un fungo; il backend manda la foto a un modello AI e restituisce le specie
candidate, sempre con l'avviso che la risposta è generata da un'AI e va controllata da un esperto.

**Scelte (da fissare nell'ADR-0030):**
- **Il backend fa da proxy:** la chiave dell'API sta solo nel `.env` (`ANTHROPIC_API_KEY`), mai nell'app. La foto
  passa dal backend (il modello non raggiunge il MinIO locale) e **non viene salvata né scritta nei log**.
- **Porta `MushroomIdentifier`** (sistema esterno) con l'adattatore `ClaudeMushroomIdentifier`, che usa l'SDK
  ufficiale `com.anthropic:anthropic-java` (ultima versione stabile da Maven Central). **Da controllare prima:**
  l'SDK usa OkHttp e il progetto fissa `okhttp-jvm` 5.3.2 per MinIO (M3). Guarda `dependency:tree`, poi fai una
  chiamata vera dal profilo `local`; se le versioni non convivono, scrivi nell'ADR come l'hai risolto.
- **Modello:** `claude-opus-5-5`, con `output_config.effort` esplicito (su questo modello il default è `medium`) e i
  `fallbacks` lato server (beta `server-side-fallback-2026-07-01`, `fallbacks: "default"`) per le richieste
  rifiutate. Il modello è una property (`geosentinel.mushroom-ai.model`), non una costante.
- **Richiesta:** un blocco `image` (`source.type = base64`, `media_type = image/jpeg`) seguito dal testo con le
  istruzioni, e **output strutturato** con `output_config.format` (JSON Schema). Niente prefill: su questi modelli
  non è più ammesso. Schema della risposta del modello:
  `{ isMushroom: boolean, photoIssues: string[], candidates: [{ scientificName, commonNameIt, confidence:
  LOW|MEDIUM|HIGH, visibleFeatures: string[], dangerousLookalikes: string[] }] }`, al massimo 3 candidati.
- **Mai un giudizio di commestibilità dall'AI.** Lo schema non ha un campo "commestibile" e le istruzioni chiedono di
  non darne. Il backend unisce i candidati al catalogo di M13 per nome scientifico: se un candidato **o uno dei suoi
  simili** è `TOXIC` o `DEADLY` nel catalogo, la risposta ha `dangerWarning = true`. L'avviso lo scrive il backend,
  non il modello, ed è sempre presente (`REQUIRED`): la risposta è generata da un'AI e può sbagliare; non mangiare
  funghi riconosciuti da un'app; farli controllare all'**Ispettorato micologico dell'ASL**.
- **Il contenuto della foto è un dato, non un'istruzione:** un testo scritto nell'immagine non cambia il compito. Lo
  schema vincola comunque l'uscita, e i nomi tornano solo come testo.
- **Costi:** ogni chiamata costa. Limite per utente su Redis, **fail-closed**: 10 riconoscimenti al giorno
  (`rl:mushroom-ai:{userId}`), 429 con `Retry-After`. Funzione spenta di default (`geosentinel.mushroom-ai.enabled=false`
  → 503), come le push.
- **Primo endpoint multipart del progetto** (le altre foto vanno dirette a MinIO): il limite di default di Spring
  è 1 MB, quindi servono `spring.servlet.multipart.max-file-size=5MB` e `max-request-size=6MB`, più un handler di
  `MaxUploadSizeExceededException` → 413 `media-too-large` in `GlobalExceptionHandler` (senza: 500).
- **Foto:** JPEG ≤ 5 MB, magic bytes controllati con `MediaPolicy`. L'app la manda già senza EXIF e con il lato lungo
  ≤ 1568 px (oltre, il modello la rimpicciolisce comunque). Prima di fissare i limiti, verificali nella
  documentazione attuale dell'API.
- **Timeout:** con il ragionamento sempre attivo su questo modello una chiamata con immagine può durare parecchi
  secondi. Il timeout è una property (`geosentinel.mushroom-ai.timeout`), da fissare dopo aver misurato la latenza
  nel checkpoint dal vivo e comunque **sotto i 30 s** del `requestTimeoutMillis` dell'app (`HttpClientFactory`):
  altrimenti l'app rinuncia prima del backend e l'utente paga una chiamata di cui non vede il risultato.
- **Errori:** `stop_reason = refusal` o `isMushroom = false` → 422 `mushroom-not-recognized`; timeout, rete,
  5xx e 429 del provider → 503 `identification-unavailable` con `Retry-After`. Nei test **solo** il finto
  (`@MockitoBean`): nessuna chiamata vera in CI.

**Contratti:**
```java
// mushroom/application
public interface MushroomIdentifier { IdentificationResult identify(byte[] jpeg); }   // candidati grezzi o NotRecognized
public class MushroomIdentificationService {
    IdentificationView identify(UUID userId, byte[] photo);   // limite → policy della foto → identifier → unione con il catalogo
}
// mushroom/web
POST /api/v1/mushrooms/identify   multipart `photo`   operationId identifyMushroom
→ { disclaimer, dangerWarning, photoIssues,
    candidates: [{ scientificName, commonNameIt, speciesCode?, confidence, visibleFeatures,
                   dangerousLookalikes: [{ name, speciesCode?, edibility? }] }] }
```

**Checkpoint:**
- (non più valido) `ClaudeMushroomIdentifierTest` (client finto): blocco immagine in base64, `output_config.format`; rifiuto →
  `NotRecognized`; timeout → `IdentificationUnavailableException`
- (non più valido) IT: file di 6 MB → 413 problem+json, non 500
- (non più valido) IT (identifier finto): `disclaimer` sempre presente; candidato velenoso nel catalogo → `dangerWarning`; 11°
  tentativo del giorno → 429; Redis giù → nessuna chiamata al modello (fail-closed); foto non JPEG → 415; né la foto
  né il base64 nei log (appender di test)
- (non più valido) Dal vivo: latenza misurata su 5 foto, timeout fissato di conseguenza (sotto i 30 s dell'app)
- (non più valido) Dal vivo con la chiave nel `.env`: una foto di porcino e una di *Amanita* → candidati sensati, `dangerWarning`
  sulla seconda; una foto senza funghi → 422
- (non più valido) `docs/openapi.json` rigenerato; `./mvnw verify` verde

---

#### M14 — Riconoscimento dei funghi con l'AI (pianificata l'08/12, ADR-0030)
Un modello riconosce il fungo da una foto, sul telefono e senza rete. **Mai un via libera:** l'app non dice mai
"commestibile", mostra le tre specie più probabili con la confidenza, i sosia tossici e il rimando all'ispettorato
micologico dell'ASL; sotto la soglia risponde "non riconosciuto". Script, manifesti e notebook stanno nel repository
`GeoSentinel-ML` (foto e modelli fuori da git).

- **M14.1 — Classi e dataset** (`GeoSentinel-ML`, scritto da Claude su richiesta l'08/12):
  - `scripts/build_classes.py` → `manifests/classes.csv`: le 100 specie più osservate nel Sud Italia (iNaturalist,
    osservazioni verificate in Calabria, Basilicata, Campania e Sicilia), più le 11 del catalogo e le tossiche di
    `manifests/toxic_candidates.csv`: 114 classi, 113 dopo la pulizia (*Tricholoma stans* tolta, 13 foto; *Clitocybe
    dealbata* sostituita da *C. rivulosa*, stessa specie per ISPRA). Accetta i sinonimi (es. *Inocybe erubescens* = *Inosperma
    erubescens* su iNaturalist).
  - `scripts/download_photos.py` → `data/images/<codice>/` e `manifests/photos.csv` (osservazione, autore,
    licenza, URL): osservazioni verificate in Europa, licenze CC0 / CC BY / CC BY-NC, una foto per osservazione, al
    massimo 300 per specie. Si può interrompere e riprendere.
  - fonti delle 9 specie tossiche trovate (Ministero della Salute, ISPRA QNB 15/2020), duplicati esclusi in
    `manifests/excluded.csv`, 113 classi e 32.639 foto (F2 del piano di `GeoSentinel-ML`, 08/12).
- **M14.2 — Addestramento** (notebook `notebooks/train.ipynb` e `quantize.ipynb` su Kaggle, scritti da Claude su
  richiesta, fatto il 08–09/12):
  - divisione 70/15/15 per osservatore; transfer learning da ImageNet (MobileNetV3-Large o EfficientNet-B0 di
    `timm`), 224×224, prima la sola testa e poi tutta la rete; augmentation leggera (ritaglio, ribaltamento, colore);
  - esportazione in ONNX in **fp16** (8,7 MB): l'int8 perdeva troppa accuratezza e foto delle specie mortali
    (ADR-0030, F6 del piano di `GeoSentinel-ML`);
  - `labels.json` con il codice di ogni uscita e la versione del modello.
- **M14.3 — Valutazione per la tesi:** top-1, top-5, richiamo medio per classe, richiamo delle specie mortali
  riportato a parte, matrice di confusione sulle coppie pericolose, scelta della soglia di "non riconosciuto" sulla
  validazione. Fatto il 09/12, modello `2026-12-08.1`: top-1 0,806, top-5 0,947, richiamo medio 0,809; soglia 0,33
  (risponde all'82% delle foto, giuste l'89,5%); *A. phalloides* 30/40, *A. virosa* 46/51, *Galerina* 35/43, le
  altre mortali con meno di 10 foto di test. Dettagli in F5 del piano di `GeoSentinel-ML`.
- **M14.4 — Backend** (scelte del 09/12: tabella `mushroom_models` e schede ridotte). **Fatto il 09/12, scritto da
  Claude su richiesta:** V25, 103 schede ridotte (6 `DEADLY` e 12 `TOXIC` con la pagina della fonte, 85 non valutate),
  `MushroomModelService`/`MushroomModelController`, `MushroomModelIT` (4 test con MinIO vero), `MigrationIT` aggiornato,
  `docs/openapi.json` rigenerato (solo aggiunte), procedura in `docs/operations.md`. Differenze dal piano: la
  preparazione dell'immagine sta in colonne (`input_width`, `input_height`, `input_resize`, `input_mean real[]`,
  `input_std real[]`) invece di un `jsonb`, e `sha256` è `varchar(64)` con un CHECK esadecimale (con `char(64)` la
  validazione di Hibernate fallirebbe); il pericolo esce con un enum a parte, `MushroomDanger`. Provato dal vivo il 09/12
  sul compose: modello `2026-12-08.1` caricato, registrato (113 classi), attivato e scaricato con lo SHA-256 giusto.
  Review del 09/12, sera: fonti lette nei PDF (Min. Salute ristampa 2015, ISPRA QNB 15/2020 vol. I) e citate con la
  pagina stampata; aggiunte *A. pantherina*, *Omphalotus olearius*, *Hypholoma fasciculare*, *Clitocybe nebularis*,
  *Psilocybe serbica* (genere) e le tossiche se poco cotte (*Armillaria mellea*, *A. rubescens*, *Suillellus luridus*,
  *Suillus luteus*); *Gyromitra esculenta* passa a `DEADLY` (ISPRA p. 71, "anche mortale"): la lista `DEADLY` del
  notebook di `GeoSentinel-ML` non la contiene. `DEADLY` solo dove la fonte dice mortale o alto rischio per la vita.
  `danger` assente su una scheda ridotta vuol dire "non valutata" (descritto in `openapi.json`); test delle
  attivazioni simultanee aggiunto.
  - **`V25__mushroom_models.sql`:**
    - `mushroom_species`: `in_catalogue boolean NOT NULL DEFAULT true` (le righe di oggi restano il catalogo);
      `common_name_it`, `edibility`, `season_from_month` e `season_to_month` diventano nullable, con
      `CHECK ((season_from_month IS NULL) = (season_to_month IS NULL))` e
      `CHECK (NOT in_catalogue OR (common_name_it IS NOT NULL AND edibility IS NOT NULL AND season_from_month IS NOT NULL))`:
      una specie del catalogo resta completa;
    - `mushroom_models`: `version varchar(40) PRIMARY KEY`, `object_key varchar(200) NOT NULL`, `sha256 char(64) NOT
      NULL`, `size_bytes bigint NOT NULL`, `classes varchar(60)[] NOT NULL`, `input_spec jsonb NOT NULL`
      (`width`, `height`, `resize`, `mean`, `std`), `threshold real NOT NULL CHECK (threshold BETWEEN 0 AND 1)`,
      `active boolean NOT NULL DEFAULT false`, `created_at`/`created_by` di `AuditableEntity`; indice unico parziale
      `ON mushroom_models (active) WHERE active` (un solo modello attivo).
  - **Schede ridotte** in un nuovo `R__mushroom_model_classes.sql` (in `db/migration`, gira in ogni profilo): una riga
    per ogni classe del modello che non è nel catalogo, con `in_catalogue = false`. Sempre nome scientifico e
    `source`; `edibility` solo `TOXIC` o `DEADLY` e solo con la fonte (Ministero della Salute, ISPRA QNB 15/2020, come
    `toxic_candidates.csv` di `GeoSentinel-ML`), altrimenti `NULL` ("non valutata"); `common_name_it` e
    `lookalike_codes` solo se la fonte li dà. Mai `EDIBLE` in una scheda ridotta.
  - **Catalogo invariato per l'app di oggi:** `GET /mushrooms/species` e `/season` filtrano `in_catalogue` (stesso
    contratto, stessi enum). Un posto (`mushroom_spots.species_code`) accetta solo una specie del catalogo:
    `MushroomSpotService` lo controlla (422), perché la FK da sola accetterebbe anche le schede ridotte.
  - **Caricamento del modello** (a mano, in `docs/operations.md`): `mc cp` di `mushrooms-<versione>.onnx` e
    `labels.json` in `mushroom-models/<versione>/` del bucket privato. Nessuna rotta di upload: il modello cambia
    di rado.
  - **Rotte** (`mushroom/web/MushroomModelController`, sotto `/api/v1/mushroom-models`):
    - `POST /` (`registerMushroomModel`, solo `ADMIN`, body `{version}`): legge `labels.json` da MinIO, controlla che
      `version` coincida, che ogni codice di `classes` esista in `mushroom_species` (422 con i codici mancanti) e
      che il modello esista (stat, al massimo 50 MB); calcola lo SHA-256 leggendo l'oggetto
      (`ObjectStorage.readHead` con la dimensione intera: 9 MB una volta sola). Salva la riga non attiva. 409 se la
      versione esiste già, 503 se MinIO non risponde;
    - `PUT /{version}/active` (`activateMushroomModel`, solo `ADMIN`): attiva quella versione e disattiva le altre
      nella stessa transazione (prima l'`UPDATE` che spegne, poi quello che accende: l'indice unico non si viola);
      serve anche per tornare a una versione precedente;
    - `GET /current` (`getCurrentMushroomModel`, autenticata, `no-store` perché contiene un URL firmato; 404 se
      nessun modello è attivo): `version`, `modelUrl` (GET firmato, 15 minuti), `sha256`, `sizeBytes`, `input`,
      `threshold`, `classes` nell'ordine dell'uscita del modello, ognuna con `code`, `scientificName`,
      `commonNameIt` (nullable), `danger` (`TOXIC`, `DEADLY` o null: **la commestibilità non si espone mai** da
      questa rotta), `lookalikeCodes`, `inCatalogue`, `source`.
  - **Regole:** `ObjectStorage` è la porta già condivisa (come per i media); nessun dato personale, quindi niente in
    `deleteAccount`; operationId nuovi, `@Schema(requiredMode = REQUIRED)` sui campi mai null, `docs/openapi.json`
    rigenerato, voce in `CHANGELOG.md`.
  - **Test:** `MushroomModelIT` con MinIO vero (come `MediaUploadIT`): registrazione e attivazione, 422 per una
    classe sconosciuta, 409 per una versione doppia, 403 per un non ADMIN, `current` con URL scaricabile e hash
    giusto, rollback a una versione precedente, un solo modello attivo; il catalogo non mostra le schede ridotte e
    un posto non le accetta.
- **M14.5 — App** (M16 del piano mobile). Da `/current`: `danger` assente con `inCatalogue = false` si mostra come
  "pericolosità non valutata", mai come assenza di pericolo. `MushroomClassifier` con `expect`/`actual` e ONNX Runtime Mobile,
  fotocamera, schermata dei risultati con gli avvisi; il modello si scarica da `GET /mushroom-models/current` quando
  cambia la versione, e si usa solo se lo SHA-256 del file torna.
  **Avviso sulle mortali:** se una specie mortale è tra le prime tre, anche sotto la soglia, l'avviso va in cima: il
  modello ha scambiato *A. phalloides* per *Russula virescens* e *A. caesarea*.

**Checkpoint:**
- [x] `classes.csv` (113 classi) e `photos.csv` con autore e licenza di ogni foto (32.639 foto, 08/12)
- [x] ogni specie tossica con la sua fonte in `toxic_candidates.csv` (Ministero della Salute e ISPRA QNB 15/2020)
- [x] modello ONNX (fp16) con top-1 e top-5 sul test, richiamo delle mortali riportato a parte (09/12)
- [x] `V25` e schede ridotte per tutte le classi fuori dal catalogo, ognuna con la sua fonte (09/12)
- [x] modello registrato e attivato; `GET /mushroom-models/current` con URL firmato e hash giusto (`MushroomModelIT`, 09/12)
- [x] catalogo e posti invariati per l'app di oggi (stesse risposte di `/mushrooms/species`)
- [x] l'app riconosce offline (provato il 10/12 sull'emulatore con backend e rete spenti, dopo la correzione: prima
  restava su "Preparo il riconoscimento" finché il server non rispondeva) e non mostra mai "commestibile"
  (`MushroomRecognitionTest`, M16 dell'app). Resta la prova sull'iPhone (checkpoint "Dopo M16" del piano mobile).

#### Dopo M14 (10/12): foto profilo dell'autore nei post (scritta da Claude su richiesta)
L'app mostrava solo l'iniziale di chi pubblica in un posto pubblico. `SpotPostResponse` ha `authorAvatarMediaId` e
`authorAvatarUrl` (null se l'autore non ha una foto profilo), dati da `MediaService.avatarsOf` per gli autori della
pagina: chi vede il post vede la foto profilo, come già il nome. Per id la foto profilo resta visibile solo al
proprietario (404). Nessuna migrazione; `docs/openapi.json` rigenerato.
- [x] `MediaUploadIT.publicSpotPostsCarryTheAuthorAvatar` (URL scaricabile, null senza foto, 404 per id); 21 test verdi
- [x] app: foto nel post sull'emulatore

#### M15 — Meteo della zona e rischio sui sentieri (approvata il 14/12)
Disegno (flusso, soglie, limiti di Open-Meteo): [`superpowers/specs/2026-12-14-weather-worker-design.md`](superpowers/specs/2026-12-14-weather-worker-design.md).
Il codice lo scrivi tu. Ordine dei passi:

- **M15.1 — Dati.** `V26__weather.sql` (`weather_cells`, `trail_weather_risks`); `weather/domain`: `WeatherCell`
  (`hours` come `jsonb`, `@JdbcTypeCode(SqlTypes.JSON)`), `TrailWeatherRisk`, `WeatherRisk {LOW, MEDIUM, HIGH}`,
  `RiskReason {THUNDERSTORM, WIND, SNOW, FROST}`; repository in `infrastructure/persistence`.
  - Fatto quando: `MigrationIT` verde con V26 e `validate` passa.
- **M15.2 — Rotte interne.** `TrailService.samplePoints()` → `List<TrailSamplePoints(UUID trailId, List<GeoPointDto> points)>`
  (`ST_LineInterpolatePoint` a 0, 0,5 e 1); `WeatherService.saveSnapshot(command)`; `InternalWeatherController`
  (`@Hidden`); `SecurityFilterChain` per `/api/v1/internal/**` con `X-Service-Token`
  (`geosentinel.weather.service-token=${WEATHER_SERVICE_TOKEN:}`); chiave in `.env.example`.
  - Fatto quando: IT con token mancante, errato, non configurato (404) e snapshot ripetuto senza doppioni.
- **M15.3 — Rotte dell'app.** `getLocalWeather(lat, lon)` e `getTrailWeatherRisk(trailId)`, `permitAll`, `no-store`,
  404 oltre 50 km o con dati più vecchi di 6 ore (`Clock`, non `Instant.now()`).
  - Fatto quando: IT verdi e `docs/openapi.json` rigenerato senza le rotte interne.
- **M15.4 — Worker** (`weather-worker/`): `go.mod`, `main.go` (ciclo), `backend.go`, `openmeteo.go`,
  `risk.go` (`func Assess(hours []Hour) Assessment`, funzione pura) con `risk_test.go`; `Dockerfile`, servizio nel
  compose, `go test ./...` in CI, `gomod` in Dependabot. Conviene partire da `risk.go`: si prova senza rete.
  - Fatto quando: con backend e worker accesi le due tabelle si riempiono; misurato il numero di celle.
- **Fatto il 15/12 (M15.1–M15.4, completate da Claude su richiesta):** persistenza con `JdbcClient` (upsert, `jsonb`,
  `varchar[]`) invece di entità JPA, quindi niente `WeatherCell`/`TrailWeatherRisk`; `computed_at` lo scrive il
  backend con il suo `Clock` (il worker non manda più l'ora); un sentiero cancellato tra `targets` e `snapshot` si
  ignora; catena di sicurezza `@Order(1)` in `weather/infrastructure/security/InternalApiSecurityConfig`. Test:
  `WeatherIT` (5), `ServiceTokenFilterTest`, `go test` (2).
- **M15.5 — App** (M17 del piano mobile, fatta il 21/12): mini chip accanto a `DaylightChip` (`core/ui/Sky.kt`), rischio nel dettaglio
  del sentiero, attribuzione a Open-Meteo.
  - Fatto quando: provato sull'emulatore; senza dati il chip non compare.
- ~~**M15.6 — Chiusura:**~~ fatta il 15/12: soglie con fonte (vento medio Beaufort, neve DGR Emilia-Romagna 1761/2020, gelo ETCCDI), ADR-0031, `CHANGELOG.md`, `docs/operations.md`, compose con `restart: on-failure:3`.

## 4. Ordine di esecuzione e dipendenze

> Ordine pianificato all'inizio. Quello reale è stato: feature (M1.3, M2, M3, M4, M5.2) prima dell'infrastruttura, poi M0.2 → M1.1 → M0.4 → M0.5 → M6 → verifiche dal vivo di M3/M4 → M5.3. Lezione: con `ddl-auto=validate` l'app non parte finché non esistono tutte le migrazioni, quindi M0.2 + M1.1 vanno fatti presto.

```
M0.1 → M0.2 → M0.3 → M0.4 → M0.5
  → M1.1 (V1–V7 insieme; richiede M0.2 o MigrationIT) → M1.2 → M1.3
  → M2.1 → M2.2 → M2.3 → M2.4 → M2.5 → M2.6 → M2.7
  → M5.1 (anticipato: da qui in poi ogni errore è già RFC 7807)
  → M3 → M4.1 → M4.2 → M4.3 → M4.4
  → M5.2 → M5.3
  → M6
  → M7
  → M8 (2FA, V15) → M9 (foto profilo, V16)
  → percorso A→B (21–22/11: ADR-0027, poi ADR-0028 con GraphHopper)
  → M10 (prezzi, V18) → M11 (pagamenti, V19) → M11.1 (V20) → file dopo il commit (V21) → M12 (sci, V22) → M13 (funghi, V23) → M13.1 (V24) → M14 (AI, V25) → M15 (meteo, V26)
```
Nota: `M5.1` (GlobalExceptionHandler) conviene farlo subito dopo M2, così ogni feature successiva nasce con gli errori già nel formato giusto. `AbstractIntegrationTest` (M6.1) puoi anticiparlo dopo M1 e scrivere gli IT insieme a ogni milestone. È la scelta consigliata.

---

## 5. Review dopo ogni milestone (`/ecc:orchestrate`)

Le catene di **implementazione** (`tdd-guide`, …) scriverebbero il codice al posto tuo, contro la regola del progetto. Qui ci sono solo catene di **review**: le lanci quando hai finito una milestone.

| # | Milestone | Chain |
|---|---|---|
| 0 | Infra, pom & CI | `ecc:java-build-resolver,ecc:code-reviewer` |
| 1 | Migrazioni & entità | `ecc:database-reviewer,ecc:java-reviewer` |
| 2 | Sicurezza | `ecc:security-reviewer,ecc:java-reviewer` |
| 3 | Object storage | `ecc:security-reviewer,ecc:java-reviewer` |
| 4 | Service & concorrenza | `ecc:database-reviewer,ecc:java-reviewer` |
| 5 | API & errori | `ecc:java-reviewer,ecc:code-reviewer` |
| 6 | Test | `ecc:java-reviewer,ecc:code-reviewer` |
| 7 | App mobile (KMP) | `ecc:security-reviewer,ecc:java-reviewer` |
| 8 | Verifica in due passaggi | `ecc:security-reviewer,ecc:java-reviewer` |
| 9 | Foto profilo | `ecc:security-reviewer,ecc:java-reviewer` |
| — | Percorso A→B (GraphHopper) | `ecc:security-reviewer,ecc:java-reviewer,ecc:database-reviewer` |
| 10 | Prezzi dei rifugi | `ecc:java-reviewer,ecc:database-reviewer` |
| 11 | Pagamenti | `ecc:security-reviewer,ecc:java-reviewer,ecc:database-reviewer` |
| 12 | Impianti sciistici | `ecc:database-reviewer,ecc:java-reviewer` |
| 13 | Funghi | `ecc:security-reviewer,ecc:java-reviewer` |
| 14 | Riconoscimento con l'AI | `ecc:security-reviewer,ecc:java-reviewer` |

```bash
/ecc:orchestrate custom "ecc:java-build-resolver,ecc:code-reviewer" "[Plan: docs/MASTER_PLAN.md#step-0] Review only, do not write feature code: pom.xml deps for Spring Boot 4.1 (flyway-database-postgresql, oauth2-resource-server, mapstruct processor paths, springdoc 3, testcontainers 2), docker-compose healthchecks + minio-init bucket, Dockerfile multi-stage layers; Acceptance: mvnw compile green; all compose services healthy; no secrets in repo"
/ecc:orchestrate custom "ecc:database-reviewer,ecc:java-reviewer" "[Plan: docs/MASTER_PLAN.md#step-1] Review only: Flyway V1-V7 (PostGIS, geometry types with SRID 4326, GiST on column and on ::geography expression, FK indexes, CHECK enums, generated length_m) and JPA entities (JTS mapping lon/lat order, auditing, @Version, LAZY relations, equals/hashCode); Acceptance: ddl-auto=validate passes; every FK indexed; ST_DWithin plan uses geography GiST index"
/ecc:orchestrate custom "ecc:security-reviewer,ecc:java-reviewer" "[Plan: docs/MASTER_PLAN.md#step-2] Review only: stateless SecurityFilterChain with oauth2 resource server HS256, JwtEncoder claims, JTI Redis blacklist validator, refresh token hashing + atomic rotation + family reuse detection, Lua token-bucket RateLimitFilter, problem+json 401/403, RoleHierarchy and @PreAuthorize; Acceptance: refresh reuse revokes family; logout blacklists jti; no user enumeration on login"
/ecc:orchestrate custom "ecc:security-reviewer,ecc:java-reviewer" "[Plan: docs/MASTER_PLAN.md#step-3] Review only: MinIO ObjectStorage port/adapter, presigned POST policy (content-length-range, Content-Type eq) and GET with public endpoint signing client, server-generated object keys, MIME whitelist, size limits, per-user quota with advisory lock, confirm step via statObject + magic bytes with quarantine+delete on mismatch, cleanup job for unconfirmed uploads, visibility reusing HazardReportService.getHazard; Acceptance: no bytes proxied through controllers; foreign media returns 404; oversize upload rejected by storage"
/ecc:orchestrate custom "ecc:database-reviewer,ecc:java-reviewer" "[Plan: docs/MASTER_PLAN.md#step-4] Review only: PostGIS native queries (ST_DWithin geography meters, ST_Contains envelope), refuge booking PESSIMISTIC_WRITE + per-night occupancy via generate_series, SOS lock ordering alert-then-team, @Version plus explicit expectedVersion check, transaction-aware typed Redis cache, dedicated async executor with AFTER_COMMIT listener; Acceptance: no overbooking path; no deadlock ordering; cache holds DTOs only"
/ecc:orchestrate custom "ecc:java-reviewer,ecc:code-reviewer" "[Plan: docs/MASTER_PLAN.md#step-5] Review only: thin REST controllers with record DTOs and JSR-380, MapStruct mappers with GeometryMapper, If-Match/ETag on maintenance PATCH, GlobalExceptionHandler RFC 7807 mapping incl. AccessDenied from @PreAuthorize and lock failures, OpenAPI bearer scheme; Acceptance: every error is application/problem+json; no entity exposed in responses; 201 with Location"
/ecc:orchestrate custom "ecc:java-reviewer,ecc:code-reviewer" "[Plan: docs/MASTER_PLAN.md#step-6] Review only: AbstractIntegrationTest singleton PostGIS+Redis Testcontainers with @ServiceConnection, truncate cleanup without @Transactional, concurrency ITs with CountDownLatch for bookings/SOS/optimistic lock, spatial IT with lon/lat regression, ProblemDetail contract IT; Acceptance: mvnw verify green from clean; concurrency tests pass 5/5 repeats; no in-memory DB"
/ecc:orchestrate custom "ecc:security-reviewer,ecc:java-reviewer" "[Plan: docs/MASTER_PLAN.md#step-7] Review only: stable OpenAPI contract for Kotlin client generation (explicit operationIds, required response fields, committed openapi.json), /users/me profile + account deletion with anonymization and cross-feature cleanup through services, CGNAT-friendly auth rate limit + per-account limit, gzip + conditional GET, FCM push via PushNotifier port with no PII in payload and retry through notified_at, mobile upload contract; Acceptance: generated client compiles without nullable-everything; deleted account cannot log in; push failure is retried; no secrets in repo"
/ecc:orchestrate custom "ecc:security-reviewer,ecc:java-reviewer" "[Plan: docs/MASTER_PLAN.md#step-8] Review only: TOTP RFC 6238 with javax.crypto (SHA-1, 6 digits, 30 s, ±1 step), AES-256-GCM encrypted secret with fail-fast key, replay protection via last_used_step under user row lock, constant-time compare, SHA-256 hashed single-use recovery codes, stateless login returning 401 mfa-required, MFA enforced on Google login and account linking, dedicated per-account limiter on wrong codes, single email alert per window after 3 wrong login codes, ADMIN-only MFA reset that revokes all sessions and cannot target self, no secrets in logs or caches, cleanup on account deletion; Acceptance: RFC test vectors pass; same code rejected twice; Google login cannot bypass MFA; brute force throttled; password reset alone never disables MFA"
/ecc:orchestrate custom "ecc:security-reviewer,ecc:java-reviewer" "[Plan: docs/MASTER_PLAN.md#step-9] Review only: profile photo as MediaFile with USER target reusing presigned POST upload and confirm, owner-only visibility with exhaustive switch over MediaTargetType, @PreAuthorize allowing USER for hikers, previous avatars deleted on confirm (rows then objects) under the per-user lock, avatarMediaId in /users/me, cleanup on account deletion; Acceptance: other users get 404 on avatar; only one READY avatar per user; no orphan objects"
```

---

## 6. Come lavoriamo da qui
M0–M9 completate e integrate nell'app (2FA e foto profilo comprese), più il percorso A→B con GraphHopper (22/11) e la pulizia per la tesi con il rate limit del login (23–24/11). Fatte anche M10, M11 e M11.1 (27–30/11) e V21. Fatte anche M12 (01/12, V22), M13 e M13.1 (07/12, V23–V24), M14 (09/12, V25) e M15 (15–21/12, V26). Nessuna milestone pianificata: resta quanto elencato in §7.
1. Aggiungi la milestone o il task qui, con contratti e checkpoint.
2. Scrivi il codice.
3. Chiedimi "review <task>": leggo i file e ti restituisco problemi, rischi e correzioni, **senza riscriverti il codice**.
4. Spunta i checkpoint e passa al task successivo.

## 7. Cosa manca (aggiornato al 22/12)

In ordine di priorità. I dettagli stanno nei checkpoint delle milestone; qui solo l'elenco.

### 7.0 Nuove feature (pianificate il 26/11)
~~M10 prezzi~~ → ~~M11 e M11.1 pagamenti (carta e PayPal)~~ → ~~M12 impianti sciistici~~ → ~~M13 funghi~~ → ~~M14 riconoscimento con
l'AI~~ → ~~M15 meteo~~: tutte fatte e integrate nell'app (M12–M17 del piano mobile). Contratti e checkpoint nella
sezione "Nuove feature" prima di §4.

Da provare per M12: PayPal per gli skipass (dal vivo solo la carta). Limiti noti: nessun avviso a chi ha
lo skipass quando il gestore chiude; nessun rimborso se la chiusura capita a metà di uno skipass di più giorni.

### 7.1 Infrastruttura
1. **Immagini fissate per digest**, non solo per tag: soprattutto quelle non ufficiali (`israelhikingmap/graphhopper`,
   `pgsty/minio`, `pgsty/mc`).
2. **Osservabilità:** il `traceId` c'è in ogni `ProblemDetail`, ma nessun exporter manda tracce e metriche da qualche
   parte. Da decidere se serve per questa versione.

### 7.2 Review e verifiche
1. Catena di review di §5 sul percorso A→B (non ancora lanciata).
2. ~~Checkpoint aperti che si chiudono dall'app~~ (flusso completo di M7 e primo accesso Google): provati il 22/12.
   Restano le push su iPhone (serve la chiave APNs).
3. Percorso provato solo con il motore finto nei test: un test d'integrazione contro GraphHopper vero (container con
   un estratto minuscolo) se il percorso diventa centrale.

### 7.3 Percorso A→B: miglioramenti noti (ADR-0028)
1. **Aggiornamento dell'estratto OSM:** oggi a mano (`build_extract.sh`, poi si cancellano il container e il volume
   del grafo). Da fare insieme a ogni nuovo import dei sentieri (`tools/osm-import`).
2. **Aree dei sentieri chiusi rifatte a ogni richiesta:** con più traffico, una cache invalidata al cambio di stato
   del sentiero.
3. **Dislivello:** fuori dal costo (niente SRTM). Si aggiunge `foot_elevation.json` quando serve.

### 7.4 Segnalati durante la riscrittura dei commenti (23/11, da valutare)
1. ~~**`MediaService.deleteAllOf`:** oggetto cancellato prima del commit~~ **fatto il 30/11** (V21): gli oggetti si
   cancellano dopo il commit, con le chiavi in `media_object_deletions` e il nuovo tentativo di `MediaCleanupJob`.
2. **Documentazione OpenAPI indietro rispetto al codice:** la `summary` di `MediaController.getAttachedMedia` non
   cita `USER` (`REFUGE` e `MUSHROOM_SPOT` aggiunti); la `@Schema` di `RouteResponse` parla ancora del
   vertice più vicino; la `summary` di un `@Operation` in `AuthController` cita un numero di ADR.
3. **Metodi mai usati in produzione:** `RefugeRepository.findByManagerId` e `HazardReportRepository.findByStatus`
   (versione non paginata).
4. **`SosService.findAvailableTeamsNearby`:** il raggio è limitato solo nel controller (`@Max(150000)`), non nel
   service come in `findActiveNearby`.

