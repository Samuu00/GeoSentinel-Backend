-- Riconoscimento dei funghi (M14.4, ADR-0030): versioni del modello e schede ridotte delle classi.
--
-- mushroom_species ospita anche le schede ridotte (R__mushroom_model_classes.sql): le classi del modello che non sono
-- nel catalogo hanno solo nome scientifico, pericolosità (se una fonte la dà) e fonte. Le righe di oggi restano il
-- catalogo (in_catalogue = true) e restano complete.
ALTER TABLE mushroom_species
    ADD COLUMN in_catalogue boolean NOT NULL DEFAULT true,
    ALTER COLUMN common_name_it DROP NOT NULL,
    ALTER COLUMN edibility DROP NOT NULL,
    ALTER COLUMN season_from_month DROP NOT NULL,
    ALTER COLUMN season_to_month DROP NOT NULL,
    ADD CONSTRAINT chk_mushroom_species_season_pair CHECK ((season_from_month IS NULL) = (season_to_month IS NULL)),
    ADD CONSTRAINT chk_mushroom_species_catalogue_complete CHECK (NOT in_catalogue
        OR (common_name_it IS NOT NULL AND edibility IS NOT NULL AND season_from_month IS NOT NULL)),
    -- una scheda ridotta non dice mai "commestibile": solo tossica, mortale o non valutata (NULL)
    ADD CONSTRAINT chk_mushroom_species_reduced_danger CHECK (in_catalogue OR edibility IS NULL
        OR edibility IN ('TOXIC', 'DEADLY'));

-- Versioni del modello caricate a mano su MinIO (mushroom-models/<versione>/) e registrate da un ADMIN.
CREATE TABLE mushroom_models (
    version      varchar(40)   PRIMARY KEY,
    object_key   varchar(200)  NOT NULL,
    sha256       varchar(64)   NOT NULL,
    size_bytes   bigint        NOT NULL,
    -- codici delle classi nell'ordine dell'uscita del modello (nessuna FK sugli elementi di un array: li controlla
    -- la registrazione)
    classes      varchar(60)[] NOT NULL,
    -- preparazione dell'immagine: lato corto a input_resize, ritaglio centrale input_width × input_height,
    -- normalizzazione per canale RGB
    input_width  smallint      NOT NULL,
    input_height smallint      NOT NULL,
    input_resize smallint      NOT NULL,
    input_mean   real[]        NOT NULL,
    input_std    real[]        NOT NULL,
    threshold    real          NOT NULL,
    active       boolean       NOT NULL DEFAULT false,
    created_at   timestamptz   NOT NULL DEFAULT now(),
    created_by   uuid,

    CONSTRAINT fk_mushroom_models_created_by FOREIGN KEY (created_by) REFERENCES users (id),
    CONSTRAINT chk_mushroom_models_sha256 CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_mushroom_models_size CHECK (size_bytes > 0),
    CONSTRAINT chk_mushroom_models_classes CHECK (cardinality(classes) >= 2),
    CONSTRAINT chk_mushroom_models_input CHECK (input_width BETWEEN 32 AND 1024 AND input_height BETWEEN 32 AND 1024
        AND input_resize >= GREATEST(input_width, input_height) AND input_resize <= 2048
        AND cardinality(input_mean) = 3 AND cardinality(input_std) = 3),
    CONSTRAINT chk_mushroom_models_threshold CHECK (threshold BETWEEN 0 AND 1)
);

-- Un solo modello attivo
CREATE UNIQUE INDEX uk_mushroom_models_active ON mushroom_models (active) WHERE active;
CREATE INDEX idx_mushroom_models_created_by ON mushroom_models (created_by);
