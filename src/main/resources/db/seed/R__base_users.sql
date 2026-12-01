-- =============================================================================
-- Utenti di sviluppo (UUID fissi 0...1-5), SOLO profilo local. File a parte perché Flyway esegue i repeatable in ordine di
-- nome: gli altri seed (calabria osm, local seed) hanno il gestore come chiave esterna, quindi gli utenti vengono prima.
-- Password di tutti gli utenti: Password123!  (hash del DelegatingPasswordEncoder: serve il prefisso {bcrypt})
-- =============================================================================

-- Utenti, uno per ruolo (+ un secondo escursionista). Email già in minuscolo (CHECK email = lower(email))
INSERT INTO users (id, email, password_hash, display_name, role, enabled)
VALUES ('00000000-0000-0000-0000-000000000001', 'admin@geosentinel.dev',
        '{bcrypt}$2a$10$bD.R59uzCn2e8vQXkjgBmOY74KBvcI58sdH0MOq4MHUnEeO5OpURK', 'Admin', 'ADMIN', TRUE),
       ('00000000-0000-0000-0000-000000000002', 'manager@geosentinel.dev',
        '{bcrypt}$2a$10$bD.R59uzCn2e8vQXkjgBmOY74KBvcI58sdH0MOq4MHUnEeO5OpURK', 'Gestore Parco Sila', 'PARK_MANAGER', TRUE),
       ('00000000-0000-0000-0000-000000000003', 'rescuer@geosentinel.dev',
        '{bcrypt}$2a$10$bD.R59uzCn2e8vQXkjgBmOY74KBvcI58sdH0MOq4MHUnEeO5OpURK', 'Operatore CNSAS', 'RESCUE_OPERATOR', TRUE),
       ('00000000-0000-0000-0000-000000000004', 'hiker@geosentinel.dev',
        '{bcrypt}$2a$10$bD.R59uzCn2e8vQXkjgBmOY74KBvcI58sdH0MOq4MHUnEeO5OpURK', 'Escursionista', 'HIKER', TRUE),
       ('00000000-0000-0000-0000-000000000005', 'hiker2@geosentinel.dev',
        '{bcrypt}$2a$10$bD.R59uzCn2e8vQXkjgBmOY74KBvcI58sdH0MOq4MHUnEeO5OpURK', 'Escursionista Due', 'HIKER', TRUE)
ON CONFLICT DO NOTHING;
