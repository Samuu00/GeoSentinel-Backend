package main

import (
	"context"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// Un ciclo intero contro un server finto che fa sia da backend sia da Open-Meteo.
func TestRunOnce(t *testing.T) {
	var sent string
	mux := http.NewServeMux()
	mux.HandleFunc("GET /api/v1/internal/weather/targets", func(w http.ResponseWriter, _ *http.Request) {
		io.WriteString(w, `[{"trailId":"t1","points":[{"lat":39.31,"lon":16.42},{"lat":39.29,"lon":16.38}]}]`)
	})
	mux.HandleFunc("GET /v1/forecast", func(w http.ResponseWriter, _ *http.Request) {
		io.WriteString(w, `{"hourly":{"time":["2026-12-14T08:00"],"temperature_2m":[5],"wind_speed_10m":[30],
			"wind_gusts_10m":[75],"snowfall":[0],"weather_code":[3]}}`)
	})
	mux.HandleFunc("PUT /api/v1/internal/weather/snapshot", func(_ http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		sent = string(body)
	})
	server := httptest.NewServer(mux)
	defer server.Close()

	worker := Worker{BackendUrl: server.URL, Token: "x", MeteoUrl: server.URL + "/v1/forecast"}
	if err := worker.runOnce(context.Background()); err != nil {
		t.Fatal(err)
	}
	if strings.Count(sent, `"hours"`) != 1 || !strings.Contains(sent, `"level":"HIGH","reasons":["WIND"]`) {
		t.Fatalf("snapshot inatteso: %s", sent)
	}
}
