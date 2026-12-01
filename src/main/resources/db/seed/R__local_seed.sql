-- =============================================================================
-- Prezzi e impostazioni di prova, SOLO profilo local (spring.flyway.locations in application-local.properties).
-- Repeatable: Flyway lo riesegue quando il file cambia. Gli utenti stanno in R__base_users.sql; sentieri, rifugi, POI e
-- impianti veri arrivano da R__calabria_osm.sql (OpenStreetMap, tools/osm-import).
-- =============================================================================

-- Prezzo base di prova per notte (M10, solo sviluppo): da 25,00 a 60,00 € a persona, a passi di 0,50 €. È pseudo-casuale
-- ma stabile (ricavato dall'id), così a ogni riesecuzione del seed non cambia. Solo sui rifugi senza prezzo: quello
-- impostato da un gestore resta. Il seed OSM (R__calabria_osm.sql) non ha prezzi, che su rifugi veri sarebbero inventati.
UPDATE refuges
SET price_per_night_cents = 2500 + (abs(hashtext(id::text)) % 71) * 50
WHERE price_per_night_cents IS NULL;

-- Stagione, prezzo e capienza di prova degli impianti sciistici (M12, solo sviluppo): OpenStreetMap non li ha. Solo
-- sugli impianti mai configurati: quello che imposta un gestore resta.
UPDATE ski_resorts
SET season_start = '12-01', season_end = '03-31',
    price_per_day_cents = 2000 + (abs(hashtext(id::text)) % 21) * 100, daily_capacity = 300
WHERE season_start IS NULL AND price_per_day_cents IS NULL AND daily_capacity IS NULL AND version = 0;
