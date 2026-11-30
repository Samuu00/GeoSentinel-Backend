-- Oggetti dello storage da cancellare. La chiave si registra nella stessa transazione che cancella la riga di
-- media_files, l'oggetto si cancella solo dopo il commit: se lo storage non risponde, MediaCleanupJob riprova
CREATE TABLE media_object_deletions (
    object_key varchar(64) PRIMARY KEY,
    created_at timestamptz NOT NULL DEFAULT now()
);
