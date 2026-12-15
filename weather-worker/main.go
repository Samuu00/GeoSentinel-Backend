// Worker meteo vero e proprio, ogni ora legge i punti dal backend, scarica
// le previsioni e rimanda i rischi
package main

import (
	"cmp"
	"context"
	"log/slog"
	"maps"
	"os"
	"os/signal"
	"slices"
	"syscall"
	"time"
)

type Worker struct {
	BackendUrl, Token, MeteoUrl string
}

func (w Worker) runOnce(ctx context.Context) error {
	var targets []Target
	api := w.BackendUrl + "/api/v1/internal/weather"
	if err := doJson(ctx, "GET", api+"/targets", w.Token, nil, &targets); err != nil {
		return err
	}

	unique := map[Point]bool{}
	for _, target := range targets {
		for _, p := range target.Points {
			unique[cellOf(p)] = true
		}
	}
	// Open-Meteo gratis: 10.000 chiamate al giorno. Contando una chiamata per cella (caso peggiore, il costo delle
	// richieste con più coordinate non è documentato) un ciclo all'ora ne usa celle × 24
	if len(unique)*24 > 10_000 {
		slog.Warn("Celle oltre il limite giornaliero di Open-Meteo nel caso peggiore", "celle", len(unique))
	}
	forecasts, err := fetchForecasts(ctx, w.MeteoUrl, slices.Collect(maps.Keys(unique)))
	if err != nil {
		return err
	}

	snapshot := Snapshot{Cells: []Cell{}, Trails: []TrailRisk{}}
	for cell, hours := range forecasts {
		snapshot.Cells = append(snapshot.Cells, Cell{cell.Lat, cell.Lon, hours})
	}

	for _, target := range targets {
		if days, ok := trailRisk(target, forecasts); ok {
			snapshot.Trails = append(snapshot.Trails, TrailRisk{target.TrailId, days})
		}
	}
	if err := doJson(ctx, "PUT", api+"/snapshot", w.Token, snapshot, nil); err != nil {
		return err
	}

	slog.Info("Meteo aggiornato", "celle", len(snapshot.Cells), "sentieri", len(snapshot.Trails))
	return nil
}

func trailRisk(target Target, forecasts map[Point][]Hour) ([]DayRisk, bool) {
	points := [][]DayRisk{}
	for _, p := range target.Points {
		hours, found := forecasts[cellOf(p)]
		if !found {
			return nil, false
		}

		points = append(points, assess(hours))
	}
	return worst(points), len(points) > 0
}

func main() {
	worker := Worker{
		BackendUrl: cmp.Or(os.Getenv("BACKEND_URL"), "http://localhost:8080"),
		Token:      os.Getenv("WEATHER_SERVICE_TOKEN"),
		MeteoUrl:   "https://api.open-meteo.com/v1/forecast",
	}
	if worker.Token == "" {
		slog.Error("WEATHER_SERVICE_TOKEN mancante")
		os.Exit(1)
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	// Dopo un errore si riprova presto (il backend può partire dopo il worker nel compose), poi sempre più piano:
	// ogni ciclo fallito può aver già consumato le chiamate a Open-Meteo
	retry := 30 * time.Second
	for {
		wait := time.Hour
		if err := worker.runOnce(ctx); err != nil {
			wait = retry
			retry = min(retry*2, time.Hour)
			slog.Error("ciclo fallito", "error", err, "prossimo", wait)
		} else {
			retry = 30 * time.Second
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(wait):
		}
	}
}
