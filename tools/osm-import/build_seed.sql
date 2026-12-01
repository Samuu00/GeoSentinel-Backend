-- Trasforma i dati OSM caricati da import_calabria.sh nel database di appoggio osm_staging nel seed SQL
-- con i dati reali della Calabria. Viene eseguito con psql -At -q, quindi stampa soltanto istruzioni SQL:
-- il suo output diventa src/main/resources/db/seed/R__calabria_osm.sql.
-- Gli UUID sono deterministici, calcolati con md5 dall'id OSM: un nuovo import produce gli stessi id e
-- quindi aggiorna le stesse righe invece di duplicarle.

\set ON_ERROR_STOP on

-- Confine della regione: tutto ciò che non sta dentro viene scartato.
DROP TABLE IF EXISTS calabria;
CREATE TABLE calabria AS
SELECT ST_Union(geom) AS geom FROM osm_areas WHERE name = 'Calabria' AND admin_level = '4';

-- Punti e aree (i rifugi mappati come edificio) in un'unica tabella, con tutti i tag in una colonna hstore.
-- Le aree diventano un punto interno con ST_PointOnSurface; poi si tolgono gli elementi fuori dalla regione.
DROP TABLE IF EXISTS features;
CREATE TABLE features AS
SELECT 'node/' || p.osm_id AS osm_key, p.name, coalesce(p.other_tags, '')::hstore AS t, p.geom
FROM osm_points p
UNION ALL
SELECT CASE WHEN a.osm_way_id IS NOT NULL THEN 'way/' || a.osm_way_id ELSE 'relation/' || a.osm_id END,
       a.name,
       coalesce(a.other_tags, '')::hstore
           || CASE WHEN a.tourism IS NOT NULL THEN hstore('tourism', a.tourism) ELSE ''::hstore END
           || CASE WHEN a.amenity IS NOT NULL THEN hstore('amenity', a.amenity) ELSE ''::hstore END,
       ST_PointOnSurface(a.geom)
FROM osm_areas a
WHERE a.tourism IN ('alpine_hut', 'wilderness_hut') OR a.amenity = 'shelter';
DELETE FROM features f USING calabria c WHERE NOT ST_Within(f.geom, c.geom);
-- Lo stesso rifugio a volte è mappato due volte (come punto e come edificio): se due rifugi hanno lo
-- stesso nome e distano meno di 300 m se ne tiene uno solo.
DELETE FROM features a USING features b
WHERE a.t -> 'tourism' IN ('alpine_hut', 'wilderness_hut') AND b.t -> 'tourism' IN ('alpine_hut', 'wilderness_hut')
  AND lower(a.name) = lower(b.name) AND a.osm_key > b.osm_key AND ST_DWithin(a.geom::geography, b.geom::geography, 300);

-- Sentieri: le relazioni route=hiking che toccano la Calabria. Le vie della relazione vengono unite con
-- ST_LineMerge; dove restano pezzi staccati si tiene il più lungo, perché la tabella trails accetta una sola
-- LineString. Il tracciato è semplificato a circa 3 m e si scartano i sentieri senza nome né segnavia e
-- quelli più corti di 300 m.
DROP TABLE IF EXISTS trails_out;
CREATE TABLE trails_out AS
WITH r AS (
    SELECT o.osm_id, o.name, coalesce(o.other_tags, '')::hstore AS t, o.geom
    FROM osm_routes o, calabria c
    WHERE ST_Intersects(o.geom, c.geom)
),
parts AS (
    SELECT r.osm_id, (ST_Dump(ST_LineMerge(r.geom))).geom AS part FROM r
),
longest AS (
    SELECT DISTINCT ON (osm_id) osm_id, part FROM parts ORDER BY osm_id, ST_Length(part::geography) DESC
)
SELECT md5('osm/relation/' || r.osm_id)::uuid AS id,
       -- Se la relazione non ha un nome (per esempio le tappe del Sentiero Italia, tutte "SI") il nome si
       -- costruisce dal segnavia e, se ci sono, da partenza e arrivo.
       left(coalesce(r.name, r.t -> 'name:it',
                     'Sentiero ' || (r.t -> 'ref') || coalesce(': ' || (r.t -> 'from') || ' – ' || (r.t -> 'to'), '')), 150) AS name,
       r.t,
       ST_SimplifyPreserveTopology(l.part, 0.00003) AS path
FROM r JOIN longest l USING (osm_id)
WHERE coalesce(r.name, r.t -> 'name:it', r.t -> 'ref') IS NOT NULL
  AND ST_Length(l.part::geography) >= 300;

-- Difficoltà dalla scala CAI (T, E, EE, EEA) o, in mancanza, dalla scala SAC. Senza nessuna delle due la
-- difficoltà è "media" (MODERATE) e la colonna estimated fa scrivere nella descrizione che è una stima.
ALTER TABLE trails_out ADD COLUMN difficulty text, ADD COLUMN estimated boolean;
UPDATE trails_out SET
    difficulty = CASE
        WHEN upper(t -> 'cai_scale') = 'T' THEN 'EASY'
        WHEN upper(t -> 'cai_scale') = 'E' THEN 'MODERATE'
        WHEN upper(t -> 'cai_scale') = 'EE' THEN 'DIFFICULT'
        WHEN upper(t -> 'cai_scale') LIKE 'EEA%' THEN 'EXPERT'
        WHEN t -> 'sac_scale' = 'hiking' THEN 'EASY'
        WHEN t -> 'sac_scale' = 'mountain_hiking' THEN 'MODERATE'
        WHEN t -> 'sac_scale' = 'demanding_mountain_hiking' THEN 'DIFFICULT'
        WHEN t -> 'sac_scale' LIKE '%alpine_hiking' THEN 'EXPERT'
        ELSE 'MODERATE'
    END,
    estimated = NOT (t ? 'cai_scale' OR t ? 'sac_scale');

\echo '-- ============================================================================='
\echo '-- Dati veri della Calabria da OpenStreetMap: sentieri (relazioni route=hiking), rifugi e bivacchi,'
\echo '-- ripari, sorgenti, belvedere e impianti sciistici. GENERATO da tools/osm-import/import_calabria.sh: non modificare a mano.'
\echo '-- Dati © OpenStreetMap contributors, licenza ODbL (https://www.openstreetmap.org/copyright).'
\echo '-- Solo profilo local, come R__local_seed.sql. Idempotente: ON CONFLICT DO NOTHING.'
\echo '-- ============================================================================='

-- Una INSERT per ogni sentiero, con una descrizione composta dai tag disponibili e l'attribuzione di
-- OpenStreetMap.
SELECT format(
    'INSERT INTO trails (id, name, description, difficulty, status, path) VALUES (%L, %L, %L, %L, ''OPEN'', ST_GeomFromText(%L, 4326)) ON CONFLICT DO NOTHING;',
    id, name,
    concat_ws(E'\n',
        CASE WHEN t ? 'from' AND t ? 'to' THEN 'Da ' || (t -> 'from') || ' a ' || (t -> 'to') END,
        CASE WHEN t ? 'ref' THEN 'Segnavia ' || (t -> 'ref') END,
        CASE WHEN t ? 'cai_scale' THEN 'Scala CAI: ' || upper(t -> 'cai_scale') END,
        CASE WHEN estimated THEN 'Difficoltà non indicata su OpenStreetMap: stimata.' END,
        coalesce(t -> 'description:it', t -> 'description'),
        CASE WHEN t ? 'operator' THEN 'Gestione: ' || (t -> 'operator') END,
        'Dati © OpenStreetMap contributors (ODbL).'),
    difficulty,
    ST_AsText(path, 6))
FROM trails_out
ORDER BY name, id;

-- POI: ripari, sorgenti e belvedere. I rifugi con un nome vanno nella tabella refuges; quelli senza nome
-- non si possono prenotare e compaiono sulla mappa come ripari.
SELECT format(
    'INSERT INTO pois (id, name, type, location) VALUES (%L, %L, %L, ST_SetSRID(ST_MakePoint(%s, %s), 4326)) ON CONFLICT DO NOTHING;',
    md5('osm/' || osm_key)::uuid,
    left(coalesce(name, CASE type WHEN 'SHELTER' THEN 'Riparo' WHEN 'WATER_SOURCE' THEN 'Sorgente' ELSE 'Belvedere' END), 100),
    type,
    round(ST_X(geom)::numeric, 6), round(ST_Y(geom)::numeric, 6))
FROM (
    SELECT f.*,
           CASE
               WHEN t -> 'amenity' = 'shelter' OR t -> 'tourism' IN ('alpine_hut', 'wilderness_hut') THEN 'SHELTER'
               WHEN t -> 'natural' = 'spring' THEN 'WATER_SOURCE'
               WHEN t -> 'tourism' = 'viewpoint' THEN 'VIEWPOINT'
           END AS type
    FROM features f
    -- Esclude i rifugi con un nome, che finiscono fra i rifugi veri e propri.
    WHERE NOT coalesce(t -> 'tourism', '') IN ('alpine_hut', 'wilderness_hut') OR name IS NULL
) p
WHERE type IS NOT NULL
ORDER BY type, name, osm_key;

-- Rifugi e bivacchi con un nome, assegnati al gestore del parco dei dati di sviluppo. I posti letto
-- arrivano dal tag capacity; dove manca sono stimati (20 per un rifugio, 6 per un bivacco) e la
-- descrizione lo dice. Quota e capacità fuori dagli intervalli plausibili vengono ignorate.
SELECT format(
    'INSERT INTO refuges (id, name, location, capacity, manager_id, description, altitude_m, season, phone) VALUES (%L, %L, ST_SetSRID(ST_MakePoint(%s, %s), 4326), %s, ''00000000-0000-0000-0000-000000000002'', %L, %s, %L, %L) ON CONFLICT DO NOTHING;',
    md5('osm/' || osm_key)::uuid,
    left(name, 120),
    round(ST_X(geom)::numeric, 6), round(ST_Y(geom)::numeric, 6),
    coalesce(beds, CASE WHEN hut = 'wilderness_hut' THEN 6 ELSE 20 END),
    left(concat_ws(E'\n',
        coalesce(t -> 'description:it', t -> 'description'),
        CASE WHEN hut = 'wilderness_hut' THEN 'Bivacco incustodito.' END,
        CASE WHEN t ? 'operator' THEN 'Gestione: ' || (t -> 'operator') END,
        CASE WHEN beds IS NULL THEN 'Posti letto stimati: il numero non è indicato su OpenStreetMap.' END,
        'Dati © OpenStreetMap contributors (ODbL).'), 1900),
    coalesce(ele::text, 'NULL'),
    left(t -> 'opening_hours', 200),
    left(split_part(coalesce(t -> 'phone', t -> 'contact:phone'), ';', 1), 30))
FROM (
    SELECT f.*, t -> 'tourism' AS hut,
           -- Si usa CASE e non least(): in PostgreSQL least(NULL, 1000) vale 1000, e la stima dei posti non
           -- scatterebbe mai.
           CASE WHEN substring(t -> 'capacity' FROM '\d+')::int BETWEEN 1 AND 1000 THEN substring(t -> 'capacity' FROM '\d+')::int END AS beds,
           CASE WHEN substring(t -> 'ele' FROM '^\d+')::int BETWEEN 0 AND 5000 THEN substring(t -> 'ele' FROM '^\d+')::int END AS ele
    FROM features f
    WHERE t -> 'tourism' IN ('alpine_hut', 'wilderness_hut') AND name IS NOT NULL
) h
ORDER BY name, osm_key;

-- Servizi dei rifugi, ricavati dai tag che su OpenStreetMap vengono usati davvero.
SELECT format('INSERT INTO refuge_amenities (refuge_id, amenity) VALUES (%L, %L) ON CONFLICT DO NOTHING;', id, amenity)
FROM (
    SELECT md5('osm/' || osm_key)::uuid AS id, unnest(array_remove(ARRAY[
        CASE WHEN t -> 'drinking_water' = 'yes' THEN 'DRINKING_WATER' END,
        CASE WHEN t -> 'food' = 'yes' OR t -> 'amenity' = 'restaurant' THEN 'RESTAURANT' END,
        CASE WHEN t -> 'kitchen' = 'yes' THEN 'KITCHEN' END,
        CASE WHEN t -> 'fireplace' = 'yes' OR t -> 'heating' = 'yes' OR t ? 'stove' THEN 'HEATING' END,
        CASE WHEN t -> 'shower' IN ('yes', 'hot') THEN 'SHOWER' END,
        CASE WHEN t -> 'electricity' = 'yes' OR t -> 'power_supply' = 'yes' THEN 'ELECTRICITY' END,
        CASE WHEN t -> 'dog' = 'yes' THEN 'DOGS_ALLOWED' END
    ], NULL)) AS amenity
    FROM features
    WHERE t -> 'tourism' IN ('alpine_hut', 'wilderness_hut') AND name IS NOT NULL
) a
ORDER BY id, amenity;

-- Impianti sciistici. In OpenStreetMap non ci sono aree landuse=winter_sports e molti impianti non hanno nome: le
-- quattro località sono scritte a mano, e per ognuna si contano impianti e piste entro 3 km. L'area è l'inviluppo
-- convesso con 50 m di margine, così è sempre un poligono. Prezzo, capienza e stagione OSM non li ha: restano NULL.
CREATE TEMP TABLE ski_out AS
WITH resorts(key, name, lon, lat) AS (VALUES
    ('gambarie', 'Gambarie d''Aspromonte', 15.85, 38.16),
    ('lorica', 'Lorica', 16.475, 39.27),
    ('camigliatello', 'Camigliatello Silano – Monte Curcio', 16.42, 39.32),
    -- gli impianti non hanno nome: Villaggio Palumbo è il centro abitato più vicino, a 400 m
    ('palumbo', 'Villaggio Palumbo', 16.647, 39.187)
),
parts AS (
    SELECT aerialway IN ('cable_car', 'gondola', 'mixed_lift', 'chair_lift', 'drag_lift', 't-bar', 'j-bar', 'platter',
                         'rope_tow', 'magic_carpet') AS lift,
           coalesce(aerialway, '') = '' AS piste, coalesce(name, osm_id::text) AS label, geom
    FROM osm_ski_lines
    UNION ALL
    SELECT false, true, coalesce(name, osm_way_id::text, osm_id::text), geom FROM osm_ski_areas
)
SELECT md5('osm/ski/' || r.key)::uuid AS id, r.name, r.lon, r.lat,
       count(DISTINCT p.label) FILTER (WHERE p.lift) AS lifts,
       count(DISTINCT p.label) FILTER (WHERE p.piste) AS pistes,
       ST_ConvexHull(ST_Buffer(ST_Collect(p.geom)::geography, 50)::geometry) AS area
FROM resorts r
JOIN parts p ON (p.lift OR p.piste) AND ST_DWithin(p.geom::geography, ST_SetSRID(ST_MakePoint(r.lon, r.lat), 4326)::geography, 3000)
GROUP BY r.key, r.name, r.lon, r.lat;

-- La posizione è il centro dell'area. Il gestore è quello dei dati di sviluppo.
SELECT format(
    'INSERT INTO ski_resorts (id, name, location, area, lifts_count, pistes_count, manager_id) VALUES (%L, %L, ST_SetSRID(ST_MakePoint(%s, %s), 4326), ST_GeomFromText(%L, 4326), %s, %s, ''00000000-0000-0000-0000-000000000002'') ON CONFLICT DO NOTHING;',
    id, name, round(ST_X(ST_Centroid(area))::numeric, 6), round(ST_Y(ST_Centroid(area))::numeric, 6),
    ST_AsText(ST_SimplifyPreserveTopology(area, 0.0001), 6), lifts, pistes)
FROM ski_out
ORDER BY name;

-- In fondo al seed: ogni POI importato viene legato al sentiero più vicino entro 50 m, se c'è.
\echo '-- Ogni POI importato si lega al sentiero più vicino entro 50 m (se c''è)'
\echo 'UPDATE pois p SET trail_id = (SELECT t.id FROM trails t WHERE ST_DWithin(t.path::geography, p.location::geography, 50) ORDER BY ST_Distance(t.path::geography, p.location::geography) LIMIT 1) WHERE p.trail_id IS NULL;'
