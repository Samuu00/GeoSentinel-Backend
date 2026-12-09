-- Catalogo delle specie di funghi (M13). Migrazione ripetibile: gira in tutti i profili e si riesegue quando il file
-- cambia, quindi i dati si possono correggere qui.
--
-- Entra solo una specie che ha ENTRAMBE le fonti, citate sulla sua riga:
-- - stagione e habitat in Calabria: schede "in Calabria da ... a ..." di Siniscalco C., Lavorato C., Rotella M. et al.
--   (Eds), 2018. Raccolta delle schede descrittive delle componenti micologiche liofilizzate del museo di Acri.
--   ISPRA, Manuali e linee guida n. 184/18 (vol. 1) e n. 185/18 (vol. 2);
-- - commestibilità: L.R. Calabria 26/11/2001 n. 30 (testo coordinato), art. 3 c. 1 (specie di cui è consentita la
--   raccolta, con la misura minima) e Allegato C (specie commercializzabili allo stato fresco in Calabria);
-- - tossicità e sosia: Ministero della Salute, "I funghi: guida alla prevenzione delle intossicazioni" (a cura di
--   F. Assisi, Centro Antiveleni di Milano), pagine delle specie responsabili delle sindromi.
--
-- Le schede ISPRA non indicano la quota: altitude_min_m e altitude_max_m restano NULL. Non si aggiungono specie o dati
-- a memoria: una specie senza una fonte per la commestibilità resta fuori.
INSERT INTO mushroom_species (code, scientific_name, common_name_it, edibility, season_from_month, season_to_month,
                              habitat, lookalike_codes, source)
VALUES
    ('boletus-edulis', 'Boletus edulis', 'Porcino', 'EDIBLE', 5, 12,
     'Castagneti, poi altre latifoglie e abeti',
     '{}',
     'ISPRA MLG 184/18, p. 23; L.R. Calabria 30/2001, art. 3 c. 1 (porcini)'),
    ('boletus-aereus', 'Boletus aereus', 'Porcino nero', 'EDIBLE', 5, 12,
     'Soprattutto sotto querce, anche castagno, leccio e altre latifoglie',
     '{}',
     'ISPRA MLG 184/18, p. 21; L.R. Calabria 30/2001, art. 3 c. 1 (porcini, gruppo di Boletus edulis)'),
    ('amanita-caesarea', 'Amanita caesarea', 'Ovolo buono', 'EDIBLE', 5, 11,
     'Latifoglie, soprattutto castagno',
     '{amanita-phalloides,amanita-muscaria}',
     'ISPRA MLG 184/18, p. 112; L.R. Calabria 30/2001, art. 3 c. 1 (vietato allo stato di ovolo chiuso, art. 2); sosia: Min. Salute, guida intossicazioni'),
    ('hygrophorus-russula', 'Hygrophorus russula', 'Igroforo porporino', 'EDIBLE', 9, 1,
     'Querce e lecci, anche altre latifoglie',
     '{}',
     'ISPRA MLG 184/18, p. 50; L.R. Calabria 30/2001, Allegato C'),
    ('hygrophorus-hypothejus', 'Hygrophorus hypothejus', 'Hygrophorus hypothejus', 'EDIBLE', 9, 1,
     'Sotto diverse specie di pino',
     '{}',
     'ISPRA MLG 184/18, p. 46; L.R. Calabria 30/2001, Allegato C'),
    ('russula-chloroides', 'Russula chloroides', 'Russula chloroides', 'EDIBLE', 8, 11,
     'Comune e ubiquitaria',
     '{}',
     'ISPRA MLG 185/18, p. 21; L.R. Calabria 30/2001, Allegato C'),
    ('tricholoma-stans', 'Tricholoma stans', 'Tricholoma stans', 'EDIBLE', 9, 12,
     'Sotto pino, su terreni acidi o calcarei',
     '{}',
     'ISPRA MLG 184/18, p. 78; L.R. Calabria 30/2001, Allegato C'),
    ('fistulina-hepatica', 'Fistulina hepatica', 'Lingua di bue', 'EDIBLE', 8, 12,
     'Su tronchi di latifoglie, soprattutto castagno',
     '{}',
     'ISPRA MLG 184/18, p. 144; L.R. Calabria 30/2001, Allegato C'),
    ('amanita-phalloides', 'Amanita phalloides', 'Tignosa verdognola', 'DEADLY', 8, 11,
     'Sotto latifoglie, raramente sotto conifere',
     '{amanita-caesarea}',
     'ISPRA MLG 184/18, p. 116; Min. Salute, guida intossicazioni: sindrome falloidea, specie mortale (ovolo simile a quello di A. caesarea)'),
    ('amanita-muscaria', 'Amanita muscaria', 'Ovolo malefico', 'TOXIC', 8, 11,
     'Sotto conifere e latifoglie',
     '{amanita-caesarea}',
     'ISPRA MLG 184/18, p. 114; Min. Salute, guida intossicazioni: sindrome panterinica; sosia di A. caesarea'),
    ('clitocybe-cerussata', 'Clitocybe cerussata', 'Clitocybe cerussata', 'TOXIC', 9, 12,
     'Sotto conifere e latifoglie',
     '{}',
     'ISPRA MLG 184/18, p. 60 (nome attuale Clitocybe phyllophila); Min. Salute, guida intossicazioni: sindrome muscarinica')
ON CONFLICT (code) DO UPDATE SET
    scientific_name   = EXCLUDED.scientific_name,
    common_name_it    = EXCLUDED.common_name_it,
    edibility         = EXCLUDED.edibility,
    season_from_month = EXCLUDED.season_from_month,
    season_to_month   = EXCLUDED.season_to_month,
    altitude_min_m    = EXCLUDED.altitude_min_m,
    altitude_max_m    = EXCLUDED.altitude_max_m,
    habitat           = EXCLUDED.habitat,
    lookalike_codes   = EXCLUDED.lookalike_codes,
    source            = EXCLUDED.source,
    -- una scheda ridotta (R__mushroom_model_classes.sql) promossa nel catalogo
    in_catalogue      = true;
