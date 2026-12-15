// Calcolo del rischio meteo
package main

import (
	"maps"
	"slices"
)

// Livello di rischio meteo
type Level int

const (
	Low Level = iota
	Medium
	High
)

// Scrive il livello in JSON come stringa
func (l Level) MarshalText() ([]byte, error) {
	return []byte([...]string{"LOW", "MEDIUM", "HIGH"}[l]), nil
}

// Hour, previsione di un'ora
type Hour struct {
	Time        string  `json:"time"`
	Temperature float64 `json:"temperature"`
	WindSpeed   float64 `json:"windSpeed"`
	WindGust    float64 `json:"windGust"`
	Snowfall    float64 `json:"snowfall"`
	WeatherCode int     `json:"weatherCode"`
}

// DayRisk, rischio giornaliero con i motivi che l'hanno causato
type DayRisk struct {
	Date    string   `json:"date"`
	Level   Level    `json:"level"`
	Reasons []string `json:"reasons"`
}

// Soglie del rischio, ognuna con la sua fonte (lette il 15/12/2026):
//   - temporale: codici WMO 95-99, "Thunderstorm" nella tabella di https://open-meteo.com/en/docs;
//   - vento medio a 10 m (non le raffiche: la scala Beaufort è definita sul vento medio),
//     https://www.rmets.org/metmatters/beaufort-wind-scale: forza 7 (50-61 km/h) "inconvenience felt when
//     walking against the wind" -> MEDIUM; forza 8 (da 62 km/h) "generally impedes progress" -> HIGH;
//   - neve nuova in 24 ore, Regione Emilia-Romagna, DGR 1761/2020 allegato 3 (Tabella_Scenari_Neve.pdf):
//     allerta gialla da 5 cm in collina -> MEDIUM, da 15 cm in montagna -> HIGH (la quota della cella non si conosce,
//     quindi si prende la soglia più bassa);
//   - gelo: minima del giorno sotto 0 °C, "frost day" dell'ETCCDI (FD, TN < 0 °C),
//     https://etccdi.pacificclimate.org/list_27_indices.shtml -> MEDIUM.
const (
	windMedium, windHigh = 50.0, 62.0 // km/h, vento medio
	snowMedium, snowHigh = 5.0, 15.0  // cm in 24 ore
)

// Calcola il rischio di ogni giorno. Temporali e vento contano solo dalle 6 alle 20 (quando si cammina),
// neve e gelo su tutte le 24 ore, come le definizioni delle fonti.
func assess(hours []Hour) []DayRisk {
	type totals struct {
		storm, frost bool
		wind, snow   float64
	}

	days := map[string]*totals{}
	for _, h := range hours {
		if len(h.Time) < 16 {
			continue
		}

		date, clock := h.Time[:10], h.Time[11:13]
		d := days[date]
		if d == nil {
			d = &totals{}
			days[date] = d
		}

		d.frost = d.frost || h.Temperature < 0
		d.snow += h.Snowfall
		if clock >= "06" && clock <= "20" {
			d.storm = d.storm || (h.WeatherCode >= 95 && h.WeatherCode <= 99)
			d.wind = max(d.wind, h.WindSpeed)
		}
	}

	result := []DayRisk{}
	for _, date := range slices.Sorted(maps.Keys(days)) {
		d := days[date]
		risk := DayRisk{Date: date, Reasons: []string{}}
		add := func(found bool, reason string, level Level) {
			if found {
				risk.Reasons = append(risk.Reasons, reason)
				risk.Level = max(risk.Level, level)
			}
		}
		add(d.storm, "THUNDERSTORM", High)
		add(d.wind >= windHigh, "WIND", High)
		add(d.wind >= windMedium && d.wind < windHigh, "WIND", Medium)
		add(d.snow >= snowHigh, "SNOW", High)
		add(d.snow >= snowMedium && d.snow < snowHigh, "SNOW", Medium)
		add(d.frost, "FROST", Medium)
		result = append(result, risk)
	}
	return result
}

// Worst unisce i rischi di piu punti, livello peggiore per ogni giorno
// e tutti i motivi
func worst(points [][]DayRisk) []DayRisk {
	merged := map[string]DayRisk{}
	for _, days := range points {
		for _, day := range days {
			m, found := merged[day.Date]
			if !found {
				m = DayRisk{Date: day.Date, Reasons: []string{}}
			}
			m.Level = max(m.Level, day.Level)
			for _, reason := range day.Reasons {
				if !slices.Contains(m.Reasons, reason) {
					m.Reasons = append(m.Reasons, reason)
				}
			}
			merged[day.Date] = m
		}
	}
	result := []DayRisk{}
	for _, date := range slices.Sorted(maps.Keys(merged)) {
		result = append(result, merged[date])
	}
	return result
}
