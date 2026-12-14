// Chiamate HTTP e tipi scambiati col backend, con possibile retry
package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"time"
)

type Target struct {
	TrailId string  `json:"trailId"`
	Points  []Point `json:"points"`
}

type Cell struct {
	Lat   float64 `json:"lat"`
	Lon   float64 `json:"lon"`
	Hours []Hour  `json:"hours"`
}

type TrailRisk struct {
	TrailId string    `json:"trailId"`
	Days    []DayRisk `json:"days"`
}

type Snapshot struct {
	ComputedAt time.Time   `json:"computedAt"`
	Cells      []Cell      `json:"cells"`
	Trails     []TrailRisk `json:"trails"`
}

func doJson(ctx context.Context, method, address, token string, body, out any) error {
	var payload []byte
	if body != nil {
		var err error
		if payload, err = json.Marshal(body); err != nil {
			return err
		}
	}

	for attempt, wait := 1, 2*time.Second; ; attempt, wait = attempt+1, wait*4 {
		err := doOnce(ctx, method, address, token, payload, out)
		if err == nil || attempt == 3 {
			return err
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(wait):
		}
	}
}

func doOnce(ctx context.Context, method, address, token string, payload []byte, out any) error {
	ctx, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	request, err := http.NewRequestWithContext(ctx, method, address, bytes.NewReader(payload))
	if err != nil {
		return err
	}
	if payload != nil {
		request.Header.Set("Content-Type", "application/json")
	}
	if token != "" {
		request.Header.Set("X-Service-Token", token)
	}

	response, err := http.DefaultClient.Do(request)
	if err != nil {
		return err
	}

	defer response.Body.Close()
	if response.StatusCode/100 != 2 {
		detail, _ := io.ReadAll(io.LimitReader(response.Body, 200))
		return fmt.Errorf("%s %s: %s %s", method, request.URL.Path, response.Status, detail)
	}

	if out == nil {
		return nil
	}

	return json.NewDecoder(response.Body).Decode(out)
}
