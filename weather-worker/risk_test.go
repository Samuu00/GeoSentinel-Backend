package main

import "testing"

func TestAssess(t *testing.T) {
	at := func(clock string, h Hour) Hour {
		h.Time = "2026-12-14T" + clock
		return h
	}
	calm := Hour{Temperature: 10}
	cases := []struct {
		name  string
		hours []Hour
		want  Level
	}{
		{"calmo", []Hour{at("10:00", calm)}, Low},
		{"raffiche forti ma vento medio debole", []Hour{at("10:00", Hour{Temperature: 10, WindSpeed: 20, WindGust: 90})}, Low},
		{"vento 49,9", []Hour{at("10:00", Hour{Temperature: 10, WindSpeed: 49.9})}, Low},
		{"vento 50", []Hour{at("10:00", Hour{Temperature: 10, WindSpeed: 50})}, Medium},
		{"vento 62", []Hour{at("10:00", Hour{Temperature: 10, WindSpeed: 62})}, High},
		{"vento di notte ignorato", []Hour{at("03:00", Hour{Temperature: 10, WindSpeed: 90}), at("10:00", calm)}, Low},
		{"temporale", []Hour{at("10:00", Hour{Temperature: 10, WeatherCode: 95})}, High},
		{"temporale di notte ignorato", []Hour{at("23:00", Hour{Temperature: 10, WeatherCode: 99})}, Low},
		{"neve 4,9", []Hour{at("10:00", Hour{Temperature: 1, Snowfall: 4.9})}, Low},
		{"neve 5", []Hour{at("10:00", Hour{Temperature: 1, Snowfall: 5})}, Medium},
		{"neve notturna sommata a 15", []Hour{at("02:00", Hour{Temperature: 1, Snowfall: 10}), at("10:00", Hour{Temperature: 1, Snowfall: 5})}, High},
		{"zero gradi non è gelo", []Hour{at("10:00", Hour{Temperature: 0})}, Low},
		{"gelo notturno", []Hour{at("04:00", Hour{Temperature: -0.5}), at("10:00", calm)}, Medium},
	}
	for _, c := range cases {
		got := assess(c.hours)
		if len(got) != 1 || got[0].Level != c.want {
			t.Errorf("%s: got %+v, want level %d", c.name, got, c.want)
		}
	}
}
