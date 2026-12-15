-- Previsioni e rischio meteo dei sentieri, sovrascritti ogni ora dal worker
CREATE TABLE weather_cells (
    lat         numeric(4,1) NOT NULL,
    lon         numeric(4,1) NOT NULL,
    computed_at timestamptz  NOT NULL,
    hours       jsonb        NOT NULL,
    PRIMARY KEY (lat, lon)
);

CREATE TABLE trail_weather_risks (
    trail_id    uuid          NOT NULL REFERENCES trails (id) ON DELETE CASCADE,
    day         date          NOT NULL,
    level       varchar(10)   NOT NULL CHECK (level IN ('LOW', 'MEDIUM', 'HIGH')),
    reasons     varchar(20)[] NOT NULL,
    computed_at timestamptz   NOT NULL,
    PRIMARY KEY (trail_id, day)
);