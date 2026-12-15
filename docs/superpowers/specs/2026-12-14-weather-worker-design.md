# Meteo della zona e rischio sui sentieri (disegno, 14/12/2026)

## Scopo
L'app mostra il meteo della zona dell'utente e un indice di rischio meteo sui sentieri. Il worker è in Go per impararlo:
è una scelta didattica, non di prestazioni.

**Obiettivi:** previsioni aggiornate ogni ora; rischio di oggi e domani per ogni sentiero; l'app parla solo con il backend.

**Non obiettivi:** push; rischio su rifugi e impianti; storico; allerte ufficiali.

**Da evitare:** far passare l'indice per una garanzia di sicurezza.

**Vincoli:** gira in locale nel compose; Flyway e schema restano del backend; il codice lo scrive l'utente.

## Strade valutate
| Strada | Pro | Contro |
|---|---|---|
| **A. Worker client del backend (scelta)** | schema al backend, contratto esplicito, testabile | due rotte interne e un token |
| B. Worker con una sua API | in Go si impara anche il server | un job in più nel backend |
| C. Worker su Redis | niente rotte né migrazioni | contratto implicito, password di Redis condivisa, niente storico |

## Flusso (ogni ora, e all'avvio)
1. `GET /api/v1/internal/weather/targets` → `[{trailId, points:[{lat,lon}]}]`. Punti: inizio, metà e fine del percorso.
2. Arrotonda i punti a una griglia di 0,1° e toglie i doppioni (celle).
3. Chiede a Open-Meteo, per ogni cella: `temperature_2m`, `wind_speed_10m`, `wind_gusts_10m`, `snowfall`,
   `weather_code`; `forecast_days=2`, `timezone=Europe/Rome`.
4. Calcola il rischio di ogni sentiero: il peggiore fra i suoi punti.
5. `PUT /api/v1/internal/weather/snapshot` → `{computedAt, cells:[{lat, lon, hours[]}], trails:[{trailId, days:[{date, level, reasons[]}]}]}`.
   È un upsert: ripeterlo non fa danni.
   Ogni ora in `hours[]`: `time`, `temperature` (°C), `windSpeed` e `windGust` (km/h), `snowfall` (cm),
   `weatherCode` (WMO). `getLocalWeather` risponde solo con `computedAt` e l'ora in corso. "Oggi" è il giorno in Europe/Rome.

Errori: Open-Meteo o backend irraggiungibili → log, pochi retry con attesa crescente, poi il ciclo successivo.
Una cella mancante non ferma le altre; il sentiero che ne dipende si salta.

## Rischio
Enum definitivi (quelli del client generato sono rigidi): `LOW`, `MEDIUM`, `HIGH`; motivi `THUNDERSTORM`, `WIND`,
`SNOW`, `FROST`. Ore considerate: 6–20.

| Livello | Condizione (basta una) |
|---|---|
| HIGH | `weather_code` 95–99; raffiche ≥ 70 km/h; neve ≥ 5 cm nella giornata |
| MEDIUM | raffiche ≥ 50 km/h; neve > 0; temperatura ≤ 0 °C |
| LOW | tutto il resto |

**Aggiornato il 15/12:** le soglie di questa tabella sono state sostituite da quelle con una fonte in ADR-0031 (vento medio Beaufort 50/62 km/h, neve 5/15 cm in 24 ore, gelo con minima < 0 °C).

## Backend (feature `weather/`)
- **Migrazione `V26`:** `weather_cells(lat, lon, computed_at, hours jsonb)`, chiave `(lat, lon)`;
  `trail_weather_risks(trail_id FK ON DELETE CASCADE, day, level CHECK, reasons, computed_at)`, chiave `(trail_id, day)`.
- **Rotte interne:** header `X-Service-Token`, valore `WEATHER_SERVICE_TOKEN` nel `.env` (almeno 32 caratteri),
  confronto a tempo costante, `SecurityFilterChain` separata, fuori da JWT, rate limit e OpenAPI (`@Hidden`).
  Senza token configurato → 404.
- **Punti dei sentieri:** da un metodo di `TrailService`, non dal suo repository.
- **Rotte dell'app** (pubbliche come i sentieri, `no-store`):
  - `GET /api/v1/weather?lat&lon` (`getLocalWeather`): ora in corso della cella più vicina entro 50 km;
  - `GET /api/v1/weather/trails/{trailId}` (`getTrailWeatherRisk`): oggi e domani.
  Entrambe 404 se non ci sono dati o se `computed_at` è più vecchio di 6 ore.
- La posizione dell'utente non si salva. Nessun dato personale, quindi niente in `deleteAccount`.

## Worker (`weather-worker/`, Go, sola libreria standard)
- Cartella nel repository del backend; servizio `weather-worker` nel compose.
- Configurazione: `BACKEND_URL` (default `http://host.docker.internal:8080`, cambiabile), `WEATHER_SERVICE_TOKEN`.
- Pezzi: client del backend, client di Open-Meteo, calcolo del rischio (funzioni pure), ciclo con `time.Ticker`.
- Timeout su ogni richiesta con `context`; log con `log/slog`.
- CI: `go test ./...`; Dependabot per `gomod`.

## App
- **Meteo della zona:** un mini chip accanto a quello di tramonto e ore di luce in testata (`DaylightChip`,
  `core/ui/Sky.kt`): icona del tempo e temperatura. Nessun riquadro a parte e nessun dettaglio. Usa lo stesso punto
  del chip della luce (posizione, o l'area predefinita); senza dati il chip non compare.
- Nel dettaglio del sentiero, il rischio di oggi e domani. `LOW` si scrive "Nessun fenomeno rilevante previsto", mai
  "sicuro".
- Attribuzione obbligatoria: "Dati meteo: Open-Meteo.com (CC BY 4.0)", nel dettaglio del sentiero e nei crediti
  dell'app (nel mini chip non ci sta).

## Open-Meteo (letto il 14/12/2026)
- Gratis solo per uso non commerciale: 600 chiamate al minuto, 5.000 l'ora, 10.000 al giorno. Il progetto è una tesi in
  locale con pagamenti di prova: la considero non commerciale.
- Il costo di una richiesta con più coordinate non è documentato: si stima una chiamata per cella. Con 150 celle sono
  3.600 al giorno (il numero di celle va misurato).
- Fonti: <https://open-meteo.com/en/terms>, <https://open-meteo.com/en/pricing>, <https://open-meteo.com/en/docs>.

## Limiti accettati
- Le celle non tengono conto della quota: su una cima fa più freddo di quanto risulti.
- Tre punti per sentiero non coprono i percorsi lunghi e tortuosi.

## Test
- Go: test a tabella sul rischio, soglie comprese; client provati con `httptest`.
- Backend: token mancante o errato, upsert ripetuto, cella più vicina, oltre 50 km, dato vecchio, `openapi.json`
  rigenerato senza le rotte interne.

## Ordine
1. Backend: `V26`, rotte interne, rotte dell'app. 2. Worker in Go. 3. App. 4. ADR-0031, `CHANGELOG.md`, `operations.md`.
