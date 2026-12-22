# Documentazione di GeoSentinel Backend

| Documento | Per chi | Contenuto |
|---|---|---|
| [README](../README.md) | Tutti | Cos'è e indice dei documenti |
| [Architettura](architecture.md) | Sviluppatori | Modello arc42 con diagrammi C4: contesto, container, componenti, dati, runtime, qualità, rischi |
| [Decisioni (ADR)](adr/README.md) | Sviluppatori | Perché il sistema è fatto così, una decisione per file |
| [Guida all'API](api-guide.md) | Sviluppatori dell'app | Autenticazione, risorse, errori, retry, pagamenti, funghi, meteo, upload, push |
| [Contratto OpenAPI](openapi.json) | Generatore del client | Fonte di verità di ogni operazione, verificata da un test |
| [Runbook](operations.md) | Chi avvia e gestisce il sistema | Configurazione, avvio in locale, collegamento dell'app, mappe e percorsi, modello dei funghi, worker meteo, problemi noti |
| [Sicurezza](../SECURITY.md) | Tutti | Modello di sicurezza, controlli, limiti noti |
| [Audit di sicurezza 05/10](security-audit-2026-10.md) | Sviluppatori | 7 piste confermate e corrette il 06/10, ognuna con il suo test |
| [Disegno del worker meteo](superpowers/specs/2026-12-14-weather-worker-design.md) | Sviluppatori | Alternative e flusso di M15; le soglie definitive sono nell'[ADR-0031](adr/0031-meteo-e-rischio-sui-sentieri.md) |
| [Changelog](../CHANGELOG.md) | Tutti | Cosa è cambiato, per versione |
| [Piano di lavoro](MASTER_PLAN.md) | Sviluppatori | Milestone, task e checkpoint (storico dettagliato) |
