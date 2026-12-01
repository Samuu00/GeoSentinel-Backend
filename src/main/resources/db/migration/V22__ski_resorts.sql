-- Impianti sciistici e skipass giornalieri (M12). Gli impianti arrivano dall'import di OpenStreetMap, che non ha
-- prezzo, capienza e stagione: li imposta il gestore, quindi sono NULL finché non lo fa.
CREATE TABLE ski_resorts (
    id                  uuid PRIMARY KEY,
    name                varchar(120) NOT NULL,
    location            geometry(Point, 4326) NOT NULL,
    -- inviluppo di impianti e piste; NULL se non si conosce
    area                geometry(Polygon, 4326),
    altitude_min_m      integer,
    altitude_max_m      integer,
    lifts_count         smallint,
    pistes_count        smallint,
    -- MM-DD, anche a cavallo d'anno (12-01 → 03-31)
    season_start        varchar(5),
    season_end          varchar(5),
    -- stato deciso dal gestore, valido fino a override_until compreso
    override_status     varchar(10),
    override_until      date,
    -- a persona al giorno
    price_per_day_cents integer,
    -- sciatori al giorno; NULL = skipass non in vendita
    daily_capacity      integer,
    -- NULL = lo gestisce solo un ADMIN
    manager_id          uuid,
    version             bigint       NOT NULL DEFAULT 0,
    created_at          timestamptz  NOT NULL DEFAULT now(),
    created_by          uuid,
    updated_at          timestamptz  NOT NULL DEFAULT now(),
    updated_by          uuid,

    CONSTRAINT fk_ski_resorts_manager FOREIGN KEY (manager_id) REFERENCES users (id),
    CONSTRAINT chk_ski_resorts_altitude CHECK (altitude_min_m BETWEEN 0 AND 5000 AND altitude_max_m BETWEEN 0 AND 5000
        AND altitude_min_m <= altitude_max_m),
    CONSTRAINT chk_ski_resorts_counts CHECK (lifts_count >= 0 AND pistes_count >= 0),
    CONSTRAINT chk_ski_resorts_season CHECK ((season_start IS NULL) = (season_end IS NULL)
        AND season_start ~ '^(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])$'
        AND season_end ~ '^(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])$'),
    CONSTRAINT chk_ski_resorts_override CHECK ((override_status IS NULL) = (override_until IS NULL)
        AND override_status IN ('OPEN', 'CLOSED')),
    CONSTRAINT chk_ski_resorts_price CHECK (price_per_day_cents BETWEEN 0 AND 100000),
    CONSTRAINT chk_ski_resorts_capacity CHECK (daily_capacity BETWEEN 1 AND 100000)
);

CREATE INDEX idx_ski_resorts_location_geog ON ski_resorts USING GIST ((location::geography));
CREATE INDEX idx_ski_resorts_manager ON ski_resorts (manager_id);

CREATE TABLE ski_pass_bookings (
    id                uuid PRIMARY KEY,
    resort_id         uuid        NOT NULL,
    user_id           uuid        NOT NULL,
    first_day         date        NOT NULL,
    -- compreso
    last_day          date        NOT NULL,
    skiers            smallint    NOT NULL,
    status            varchar(20) NOT NULL,
    -- copiato dal prezzo dell'impianto alla prenotazione; NULL se non aveva un prezzo
    total_price_cents integer,
    idempotency_key   uuid        NOT NULL,
    created_at        timestamptz NOT NULL DEFAULT now(),
    created_by        uuid,
    updated_at        timestamptz NOT NULL DEFAULT now(),
    updated_by        uuid,

    CONSTRAINT fk_ski_pass_bookings_resort FOREIGN KEY (resort_id) REFERENCES ski_resorts (id),
    CONSTRAINT fk_ski_pass_bookings_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT chk_ski_pass_bookings_days CHECK (last_day >= first_day AND last_day - first_day < 7),
    CONSTRAINT chk_ski_pass_bookings_skiers CHECK (skiers BETWEEN 1 AND 10),
    CONSTRAINT chk_ski_pass_bookings_status CHECK (status IN ('PENDING_PAYMENT', 'CONFIRMED', 'CANCELLED')),
    CONSTRAINT chk_ski_pass_bookings_total CHECK (total_price_cents >= 0),
    -- copre anche l'indice sulla FK user_id (colonna iniziale)
    CONSTRAINT uk_ski_pass_bookings_user_idempotency UNIQUE (user_id, idempotency_key)
);

-- occupazione giorno per giorno; copre anche la FK resort_id
CREATE INDEX idx_ski_pass_bookings_resort_days ON ski_pass_bookings (resort_id, first_day, last_day);
