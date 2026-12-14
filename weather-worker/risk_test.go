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
		{"raffiche 50", []Hour{at("10:00", Hour{Temperature: 10, WindGust: 50})}, Medium},
		{"raffiche 70", []Hour{at("10:00", Hour{Temperature: 10, WindGust: 70})}, High},
		{"temporale", []Hour{at("10:00", Hour{Temperature: 10, WeatherCode: 95})}, High},
		{"neve sommata", []Hour{at("10:00", Hour{Temperature: 1, Snowfall: 2}), at("11:00", Hour{Temperature: 1, Snowfall: 3})}, High},
		{"gelo", []Hour{at("10:00", Hour{Temperature: 0})}, Medium},
		{"notte ignorata", []Hour{at("03:00", Hour{WindGust: 90}), at("10:00", calm)}, Low},
	}
	for _, c := range cases {
		got := assess(c.hours)
		if len(got) != 1 || got[0].Level != c.want {
			t.Errorf("%s: got %+v, want level %d", c.name, got, c.want)
		}
	}
}
