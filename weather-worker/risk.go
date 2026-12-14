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
func (l Level) marshalText() ([]byte, error) {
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
	Level   Level    `json:"level" `
	Reasons []string `json:"reasons"`
}

// Calcola il rischio di ogni giorno guardando solo le ore dalle 6 alle 20
func assess(hours []Hour) []DayRisk {
	type totals struct {
		storm, frost bool
		gust, snow   float64
	}

	days := map[string]*totals{}
	for _, h := range hours {
		if len(h.Time) < 16 {
			continue
		}

		date, clock := h.Time[:10], h.Time[11:13]
		if clock < "06" || clock > "20" {
			continue
		}

		d := days[date]
		if d == nil {
			d = &totals{}
			days[date] = d
		}

		d.storm = d.storm || (h.WeatherCode >= 95 && h.WeatherCode <= 99)
		d.frost = d.frost || h.Temperature <= 0
		d.gust = max(d.gust, h.WindGust)
		d.snow += h.Snowfall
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
		add(d.gust >= 70, "WIND", High)
		add(d.gust >= 50 && d.gust < 70, "WIND", Medium)
		add(d.snow >= 5, "SNOW", High)
		add(d.snow > 0 && d.snow < 5, "SNOW", Medium)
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
