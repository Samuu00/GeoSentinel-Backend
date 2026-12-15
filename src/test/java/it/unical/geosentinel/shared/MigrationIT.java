// Test di integrazione delle migrazioni Flyway su un PostGIS vero avviato con Testcontainers.
// Il profilo di test usa ddl-auto=validate: se il contesto Spring parte, lo schema creato dalle migrazioni
// coincide con le entità JPA. In più il test controlla quali migrazioni sono state applicate e che PostGIS
// calcoli le lunghezze in metri.
package it.unical.geosentinel.shared;

import it.unical.geosentinel.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica lo schema del database prodotto da Flyway e il funzionamento dell'estensione PostGIS.
 */
class MigrationIT extends AbstractIntegrationTest {

    /**
     * Legge lo storico di Flyway e si aspetta tutte e sole le migrazioni versionate, da 1 a 26, nell'ordine
     * di installazione, e tra le ripetibili solo le schede ridotte e il catalogo dei funghi. I dati di esempio non devono comparire.
     */
    @Test
    void allVersionedMigrationsAreAppliedAndTheSeedIsNot() {
        List<String> versions = jdbcTemplate.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank", String.class);
        assertThat(versions).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26");

        // Le migrazioni ripetibili con i dati di esempio (cartella db/seed) sono attive solo nel profilo
        // "local": nel profilo di test ci sono solo le specie dei funghi (db/migration), che serve in ogni profilo.
        List<String> repeatables = jdbcTemplate.queryForList(
                "SELECT script FROM flyway_schema_history WHERE success AND version IS NULL ORDER BY installed_rank", String.class);
        assertThat(repeatables).containsExactly("R__mushroom_model_classes.sql", "R__mushroom_species.sql");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM mushroom_species WHERE in_catalogue AND source <> ''", Integer.class)).isEqualTo(11);
        // 113 classi del modello 2026-12-08.1, 10 già nel catalogo; mai EDIBLE in una scheda ridotta
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM mushroom_species WHERE NOT in_catalogue AND source <> ''", Integer.class)).isEqualTo(103);
        assertThat(jdbcTemplate.queryForList(
                "SELECT code FROM mushroom_species WHERE edibility = 'DEADLY' ORDER BY code", String.class))
                .containsExactly("amanita-phalloides", "amanita-verna", "amanita-virosa", "cortinarius-orellanus",
                        "galerina-marginata", "gyromitra-esculenta", "lepiota-brunneoincarnata");
    }

    /**
     * Controlla la versione di PostGIS (3.4) e inserisce un sentiero lungo circa un chilometro: la colonna
     * {@code length_m}, calcolata dal database, deve valere circa 1000 metri.
     */
    @Test
    void postgisIsInstalledAndLengthIsComputedInMeters() {
        assertThat(jdbcTemplate.queryForObject("SELECT postgis_lib_version()", String.class)).startsWith("3.4");

        // A 39 gradi di latitudine, 0.0116 gradi di longitudine verso est corrispondono a circa un chilometro.
        insertTrail("Un chilometro", "LINESTRING(16.4800 39.3000, 16.4916 39.3000)");
        Double lengthM = jdbcTemplate.queryForObject("SELECT length_m FROM trails", Double.class);

        assertThat(lengthM).isBetween(950.0, 1050.0);
    }
}
