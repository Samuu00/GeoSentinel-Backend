// Entità JPA di una specie dei funghi (tabella mushroom_species): una specie del catalogo o la scheda ridotta di una
// classe del modello di riconoscimento (M14.4). Le righe le scrivono le migrazioni ripetibili R__mushroom_species.sql e
// R__mushroom_model_classes.sql; l'applicazione le legge soltanto.
package it.unical.geosentinel.mushroom.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Month;
import java.util.List;

/**
 * Specie di funghi con la stagione, la fascia di quota, l'habitat e la fonte dei dati. Una specie del catalogo
 * ({@link #isInCatalogue()}) ha tutti i campi; una scheda ridotta ha solo nome scientifico, pericolosità (o
 * {@code null}, non valutata) e fonte: nome comune, commestibilità e stagione possono essere {@code null}, e
 * {@link #isInSeason} vale solo per il catalogo. {@code @Immutable}: Hibernate non la aggiorna mai, quindi nessun
 * service può cambiare le specie per errore.
 */
@Entity
@Immutable
@Table(name = "mushroom_species")
public class MushroomSpecies {
    /** Codice stabile in minuscolo, ad esempio {@code boletus-edulis}. */
    @Id
    @Column(name = "code", length = 60)
    private String code;

    @Column(name = "scientific_name", nullable = false, length = 120)
    private String scientificName;

    @Column(name = "common_name_it", length = 120)
    private String commonNameIt;

    @Enumerated(EnumType.STRING)
    @Column(name = "edibility", length = 20)
    private Edibility edibility;

    /** Primo mese della stagione, da 1 a 12. */
    @Column(name = "season_from_month")
    private Short seasonFromMonth;

    /** Ultimo mese della stagione, compreso; minore del primo se la stagione è a cavallo d'anno. */
    @Column(name = "season_to_month")
    private Short seasonToMonth;

    /** Quota minima in metri; {@code null} se la fonte non la indica. */
    @Column(name = "altitude_min_m")
    private Integer altitudeMinM;

    /** Quota massima in metri; {@code null} se la fonte non la indica. */
    @Column(name = "altitude_max_m")
    private Integer altitudeMaxM;

    @Column(name = "habitat", length = 200)
    private String habitat;

    /** Codici delle specie con cui si confonde. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "lookalike_codes", nullable = false, columnDefinition = "varchar(60)[]")
    private String[] lookalikeCodes;

    /** Fonte dei dati della riga. */
    @Column(name = "source", nullable = false, length = 300)
    private String source;

    /** {@code false} per una scheda ridotta, che non compare nel catalogo. */
    @Column(name = "in_catalogue", nullable = false)
    private boolean inCatalogue;

    /** Costruttore richiesto da JPA. */
    protected MushroomSpecies() {}

    /**
     * Costruttore per i test: le righe vere arrivano solo dalla migrazione.
     */
    public MushroomSpecies(String code, String scientificName, String commonNameIt, Edibility edibility,
                           int seasonFromMonth, int seasonToMonth, Integer altitudeMinM, Integer altitudeMaxM,
                           String habitat, List<String> lookalikeCodes, String source) {
        this.code = code;
        this.scientificName = scientificName;
        this.commonNameIt = commonNameIt;
        this.edibility = edibility;
        this.seasonFromMonth = (short) seasonFromMonth;
        this.seasonToMonth = (short) seasonToMonth;
        this.altitudeMinM = altitudeMinM;
        this.altitudeMaxM = altitudeMaxM;
        this.habitat = habitat;
        this.lookalikeCodes = lookalikeCodes.toArray(String[]::new);
        this.source = source;
        this.inCatalogue = true;
    }

    /**
     * Dice se la specie è in stagione in un mese e, se si conosce, a una quota. La stagione comprende il mese di
     * inizio e quello di fine; se l'inizio viene dopo la fine (settembre → gennaio) la stagione passa per dicembre.
     * La quota conta solo se è nota sia la quota sia il limite della specie da quel lato.
     *
     * @param month     mese del giorno richiesto
     * @param altitudeM quota in metri, {@code null} se non si conosce
     * @return {@code true} se la specie è in stagione
     */
    public boolean isInSeason(Month month, Integer altitudeM) {
        int m = month.getValue();
        boolean inMonths = seasonFromMonth <= seasonToMonth
                ? m >= seasonFromMonth && m <= seasonToMonth
                : m >= seasonFromMonth || m <= seasonToMonth;
        if (!inMonths || altitudeM == null) {
            return inMonths;
        }
        return (altitudeMinM == null || altitudeM >= altitudeMinM) && (altitudeMaxM == null || altitudeM <= altitudeMaxM);
    }

    public String getCode() { return code; }
    public String getScientificName() { return scientificName; }
    public String getCommonNameIt() { return commonNameIt; }
    public Edibility getEdibility() { return edibility; }
    public int getSeasonFromMonth() { return seasonFromMonth; }
    public int getSeasonToMonth() { return seasonToMonth; }
    public Integer getAltitudeMinM() { return altitudeMinM; }
    public Integer getAltitudeMaxM() { return altitudeMaxM; }
    public String getHabitat() { return habitat; }
    public List<String> getLookalikeCodes() { return List.of(lookalikeCodes); }
    public String getSource() { return source; }
    public boolean isInCatalogue() { return inCatalogue; }
}
