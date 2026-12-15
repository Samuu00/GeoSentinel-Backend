// Client di openMeteo e griglia delle celle
package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"log/slog"
	"math"
	"net/url"
	"strings"
)

// Point rappresenta un punto in gradi
type Point struct {
	Lat float64 `json:"lat"`
	Lon float64 `json:"lon"`
}

// arrotonda un punto di 0,1 gradi
func cellOf(p Point) Point {
	return Point{
		Lat: math.Round(p.Lat*10) / 10,
		Lon: math.Round(p.Lon*10) / 10,
	}
}

const batchSize = 50

type Forecast struct {
	Hourly struct {
		Time        []string   `json:"time"`
		Temperature []*float64 `json:"temperature_2m"`
		WindSpeed   []*float64 `json:"wind_speed_10m"`
		WindGust    []*float64 `json:"wind_gusts_10m"`
		Snowfall    []*float64 `json:"snowfall"`
		WeatherCode []*int     `json:"weather_code"`
	} `json:"hourly"`
}

func (f Forecast) hours() []Hour {
	h := f.Hourly
	n := min(len(h.Time), len(h.Temperature),
		len(h.WindSpeed), len(h.WindGust), len(h.Snowfall), len(h.WeatherCode))

	result := []Hour{}
	for i := range n {
		if h.Temperature[i] == nil || h.WindSpeed[i] == nil || h.WindGust[i] == nil ||
			h.Snowfall[i] == nil || h.WeatherCode[i] == nil {
			continue
		}
		result = append(result, Hour{
			Time:        h.Time[i],
			Temperature: *h.Temperature[i],
			WindSpeed:   *h.WindSpeed[i],
			WindGust:    *h.WindGust[i],
			Snowfall:    *h.Snowfall[i],
			WeatherCode: *h.WeatherCode[i],
		})
	}
	return result
}

// fetchForecasts scarica le celle a gruppi
// Un gruppo fallito non ferma gli altri
func fetchForecasts(ctx context.Context, baseURL string, cells []Point) (map[Point][]Hour, error) {
	result := map[Point][]Hour{}
	var lastErr error
	for start := 0; start < len(cells); start += batchSize {
		batch := cells[start:min(start+batchSize, len(cells))]
		list, err := fetchBatch(ctx, baseURL, batch)
		if err != nil {
			slog.Warn("Gruppo di celle non scaricato", "error", err)
			lastErr = err
			continue
		}

		for i, f := range list {
			// Una cella senza ore valide resta fuori: il backend rifiuta "hours" vuoto e i suoi sentieri si saltano
			if hours := f.hours(); len(hours) > 0 {
				result[batch[i]] = hours
			}
		}
	}
	if len(result) == 0 && lastErr != nil {
		return nil, lastErr
	}
	return result, nil
}

func fetchBatch(ctx context.Context, baseURL string, batch []Point) ([]Forecast, error) {
	lats := make([]string, len(batch))
	lons := make([]string, len(batch))

	for i, p := range batch {
		lats[i] = fmt.Sprintf("%.1f", p.Lat)
		lons[i] = fmt.Sprintf("%.1f", p.Lon)
	}

	query := url.Values{
		"latitude":      {strings.Join(lats, ",")},
		"longitude":     {strings.Join(lons, ",")},
		"hourly":        {"temperature_2m,wind_speed_10m,wind_gusts_10m,snowfall,weather_code"},
		"forecast_days": {"2"},
		"timezone":      {"Europe/Rome"},
	}

	var raw json.RawMessage
	if err := doJson(ctx, "GET", baseURL+"?"+query.Encode(), "", nil, &raw); err != nil {
		return nil, err
	}

	if bytes.HasPrefix(bytes.TrimSpace(raw), []byte{'{'}) {
		raw = append(append([]byte{'['}, raw...), ']')
	}

	var list []Forecast
	if err := json.Unmarshal(raw, &list); err != nil {
		return nil, err
	}

	if len(list) != len(batch) {
		return nil, fmt.Errorf("attese %d previsioni, ricevute %d", len(batch), len(list))
	}
	return list, nil
}
