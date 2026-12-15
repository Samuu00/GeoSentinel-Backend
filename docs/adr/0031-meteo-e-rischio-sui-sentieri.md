# ADR-0031: Meteo della zona e rischio sui sentieri con un worker in Go

- **Stato:** Accettato
- **Data:** 2026-12-15

## Contesto

L'app deve mostrare il meteo della zona e un indice di rischio meteo di oggi e domani su ogni sentiero (M15). Le
previsioni arrivano da Open-Meteo (gratis per uso non commerciale, senza chiave, dati CC BY 4.0). Il worker è in Go
per impararlo: è una scelta didattica, non di prestazioni. Flyway e lo schema restano del backend. Disegno completo in
[`superpowers/specs/2026-12-14-weather-worker-design.md`](../superpowers/specs/2026-12-14-weather-worker-design.md).

## Decisione

- **Il worker è un client del backend.** Ogni ora (e all'avvio) legge i punti da `GET /api/v1/internal/weather/targets`
  (inizio, metà e fine di ogni sentiero), li raggruppa in celle di 0,1°, scarica le previsioni a gruppi di 50 celle,
  calcola il rischio e lo rimanda con `PUT /api/v1/internal/weather/snapshot` (upsert, ripetibile). Il worker non
  tocca il database: le tabelle `weather_cells` e `trail_weather_risks` sono della V26.
- **Rotte interne con un token di servizio.** Header `X-Service-Token`, valore `WEATHER_SERVICE_TOKEN` (almeno 32
  caratteri, altrimenti il backend non parte; vuoto = rotte interne spente, 404), confrontato a tempo costante, in
  una `SecurityFilterChain` separata (`@Order(1)`, senza JWT né rate limit) e fuori dal documento OpenAPI. Il client
  Go non segue i redirect, così il token non arriva mai a un altro host.
- **L'ora del dato la scrive il backend** con il suo `Clock`: un worker con l'orologio sbagliato non può rendere i
  dati eterni. Le rotte dell'app (`getLocalWeather`, `getTrailWeatherRisk`, pubbliche e `no-store`) rispondono 404
  senza dati più recenti di 6 ore o, per la zona, senza una cella entro 50 km. La posizione dell'utente non si salva.
- **Soglie con una fonte** (lette il 15/12/2026), commentate in `weather-worker/risk.go`:

  | Motivo | MEDIUM | HIGH | Ore | Fonte |
  |---|---|---|---|---|
  | `THUNDERSTORM` | | codice WMO 95–99 | 6–20 | tabella dei codici WMO di <https://open-meteo.com/en/docs> |
  | `WIND` (vento **medio** a 10 m) | ≥ 50 km/h (Beaufort 7: "inconvenience felt when walking against the wind") | ≥ 62 km/h (Beaufort 8: "generally impedes progress") | 6–20 | <https://www.rmets.org/metmatters/beaufort-wind-scale> |
  | `SNOW` (neve nuova) | ≥ 5 cm in 24 h (giallo in collina) | ≥ 15 cm in 24 h (giallo in montagna) | 0–24 | Regione Emilia-Romagna, DGR 1761/2020 all. 3 (`Tabella_Scenari_Neve.pdf`) |
  | `FROST` | minima < 0 °C (frost day) | | 0–24 | ETCCDI, indice FD, <https://etccdi.pacificclimate.org/list_27_indices.shtml> |

  Il vento si misura sulla media e non sulle raffiche perché la scala Beaufort è definita sul vento medio
  ("these are mean speeds [...] and do not capture the speed of wind gusts", RMetS). La prima versione usava le
  raffiche (50 e 70 km/h, senza fonte): nella prova del 15/12 un terzo dei giorni risultava `HIGH`. Le raffiche
  restano nella risposta di `getLocalWeather`.

## Conseguenze

- `LOW` vuol dire "nessun fenomeno rilevante previsto", mai "sicuro": l'app lo scrive così e cita Open-Meteo.
- Le celle non tengono conto della quota: in cima fa più freddo e c'è più vento di quanto risulti. Per la neve si usa
  la soglia più bassa (collina) proprio perché la quota non si conosce. Le soglie della neve vengono da un sistema
  di allerta pensato per strade e servizi, non per gli escursionisti: sono un riferimento citabile, non una misura
  del pericolo sul sentiero.
- Tre punti per sentiero non coprono i percorsi lunghi e tortuosi.
- **Consumo di Open-Meteo.** Il costo di una richiesta con più coordinate non è documentato: la pagina dei prezzi dice
  solo che oltre 10 variabili o 2 settimane una richiesta vale più chiamate (5 variabili per 2 giorni = 1 chiamata).
  Nel caso peggiore (una chiamata per cella) le 103 celle misurate il 15/12 costano 103 × 24 = 2.472 chiamate al
  giorno, sotto il limite di 10.000. Il worker scrive un avviso nel log oltre le 416 celle.
- Il worker aggiunge un linguaggio al progetto: CI (`go vet`, `go test`) e Dependabot (`gomod`).
