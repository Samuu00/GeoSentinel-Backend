# GeoSentinel Backend

Backend per la sicurezza dei sentieri montani: sentieri e POI, segnalazioni di pericolo, skipass, rifugi e prenotazioni,
pagamenti online in modalità di test, ticket di manutenzione, SOS con squadre di soccorso, foto, notifiche push, percorsi
a piedi, meteo e rischio sui sentieri, posti dei funghi e modello ml per riconoscerli. L'unico client è un'app Kotlin
Multiplatform (Android + iOS), che genera il suo client dal contratto [`docs/openapi.json`](docs/openapi.json).

Java 21, Spring Boot 4, PostgreSQL 16 + PostGIS, Redis, MinIO, GraphHopper; worker meteo in Go ([`weather-worker/`](weather-worker)).

## Documentazione

- [Architettura](docs/architecture.md) (arc42 con diagrammi C4) e [ADR](docs/adr/README.md) con il perché delle scelte.
- [Guida all'API](docs/api-guide.md) e [contratto OpenAPI](docs/openapi.json), per chi sviluppa l'app.
- [Runbook](docs/operations.md): configurazione, avvio in locale, problemi già incontrati.
- [SECURITY](SECURITY.md), [CHANGELOG](CHANGELOG.md).
