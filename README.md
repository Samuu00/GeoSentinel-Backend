# GeoSentinel Backend

Backend per la sicurezza dei sentieri montani: sentieri e POI, segnalazioni di pericolo, rifugi e prenotazioni,
ticket di manutenzione, SOS con squadre di soccorso, foto, notifiche push. L'unico client è un'app
Kotlin Multiplatform (Android + iOS), che genera il suo client dal contratto [`docs/openapi.json`](docs/openapi.json).

Java 21, Spring Boot 4, PostgreSQL 16 + PostGIS, Redis, MinIO.

## Documentazione

- [Architettura](docs/architecture.md) (arc42 con diagrammi C4) e [ADR](docs/adr/README.md) con il perché delle scelte.
- [Guida all'API](docs/api-guide.md) e [contratto OpenAPI](docs/openapi.json), per chi sviluppa l'app.
- [Runbook](docs/operations.md): configurazione, avvio in locale, problemi già incontrati.
- [CONTRIBUTING](CONTRIBUTING.md), [SECURITY](SECURITY.md), [CHANGELOG](CHANGELOG.md).
- [Piano di lavoro](docs/MASTER_PLAN.md), con milestone e checkpoint.
