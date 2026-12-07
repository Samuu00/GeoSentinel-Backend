-- Foto dei posti dei funghi (M13.1): nuovo tipo di entità per gli allegati. Le foto seguono la visibilità del posto.
ALTER TABLE media_files DROP CONSTRAINT chk_media_files_entity_type;
ALTER TABLE media_files
    ADD CONSTRAINT chk_media_files_entity_type CHECK (entity_type IN ('TRAIL', 'HAZARD_REPORT', 'REFUGE', 'USER', 'MUSHROOM_SPOT'));
