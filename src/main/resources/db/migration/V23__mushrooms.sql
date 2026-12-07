-- Funghi (M13): catalogo delle specie e posti segnalati dagli utenti. La tabella delle specie la crea questa
-- migrazione; i dati li scrive la migrazione ripetibile R__mushroom_species.sql, che si può correggere.
CREATE TABLE mushroom_species (
    code              varchar(60)  PRIMARY KEY,
    scientific_name   varchar(120) NOT NULL,
    common_name_it    varchar(120) NOT NULL,
    edibility         varchar(20)  NOT NULL,
    -- mese di inizio e di fine compresi; se from > to la stagione è a cavallo d'anno (09 → 01)
    season_from_month smallint     NOT NULL,
    season_to_month   smallint     NOT NULL,
    -- fascia di quota; NULL se la fonte non la indica
    altitude_min_m    integer,
    altitude_max_m    integer,
    habitat           varchar(200),
    -- codici delle specie con cui si confonde (nessuna FK sugli elementi di un array)
    lookalike_codes   varchar(60)[] NOT NULL DEFAULT '{}',
    source            varchar(300) NOT NULL,

    CONSTRAINT uk_mushroom_species_scientific_name UNIQUE (scientific_name),
    CONSTRAINT chk_mushroom_species_edibility CHECK (edibility IN ('EDIBLE', 'NOT_EDIBLE', 'TOXIC', 'DEADLY')),
    CONSTRAINT chk_mushroom_species_season CHECK (season_from_month BETWEEN 1 AND 12 AND season_to_month BETWEEN 1 AND 12),
    CONSTRAINT chk_mushroom_species_altitude CHECK (altitude_min_m BETWEEN 0 AND 5000 AND altitude_max_m BETWEEN 0 AND 5000
        AND altitude_min_m <= altitude_max_m)
);

CREATE TABLE mushroom_spots (
    id           uuid PRIMARY KEY,
    reporter_id  uuid         NOT NULL,
    location     geometry(Point, 4326) NOT NULL,
    species_code varchar(60),
    found_on     date         NOT NULL,
    note         varchar(500),
    visibility   varchar(10)  NOT NULL,
    -- nascosto da un gestore del parco: lo vede solo chi l'ha segnalato
    hidden_at    timestamptz,
    hidden_by    uuid,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    created_by   uuid,
    updated_at   timestamptz  NOT NULL DEFAULT now(),
    updated_by   uuid,

    CONSTRAINT fk_mushroom_spots_reporter FOREIGN KEY (reporter_id) REFERENCES users (id),
    CONSTRAINT fk_mushroom_spots_species FOREIGN KEY (species_code) REFERENCES mushroom_species (code),
    CONSTRAINT fk_mushroom_spots_hidden_by FOREIGN KEY (hidden_by) REFERENCES users (id),
    CONSTRAINT chk_mushroom_spots_visibility CHECK (visibility IN ('PRIVATE', 'PUBLIC')),
    CONSTRAINT chk_mushroom_spots_hidden CHECK ((hidden_at IS NULL) = (hidden_by IS NULL))
);

-- Posti creati da un utente in un giorno (Europe/Rome). Conta le creazioni e non le righe vive: cancellare un posto non
-- libera un posto nel limite giornaliero. L'incremento è un upsert atomico (la riga fa da lock tra richieste simultanee).
CREATE TABLE mushroom_spot_daily_counts (
    user_id uuid     NOT NULL,
    day     date     NOT NULL,
    created smallint NOT NULL,

    CONSTRAINT pk_mushroom_spot_daily_counts PRIMARY KEY (user_id, day),
    CONSTRAINT fk_mushroom_spot_daily_counts_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT chk_mushroom_spot_daily_counts_created CHECK (created >= 1)
);

CREATE INDEX idx_mushroom_spots_location_geog ON mushroom_spots USING GIST ((location::geography));
-- "I miei posti"; copre anche la FK reporter_id (colonna iniziale)
CREATE INDEX idx_mushroom_spots_reporter_created ON mushroom_spots (reporter_id, created_at);
CREATE INDEX idx_mushroom_spots_species ON mushroom_spots (species_code);
CREATE INDEX idx_mushroom_spots_hidden_by ON mushroom_spots (hidden_by);
