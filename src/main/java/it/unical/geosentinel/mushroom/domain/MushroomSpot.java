// Entità JPA di un posto dove un utente ha trovato dei funghi (tabella mushroom_spots). Chi lo segnala sceglie se
// tenerlo per sé o mostrarlo a tutti; un gestore del parco può nascondere un posto pubblico.
package it.unical.geosentinel.mushroom.domain;

import it.unical.geosentinel.shared.domain.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.locationtech.jts.geom.Point;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Posto dei funghi. Si salvano solo gli id dell'autore e del gestore, senza relazioni JPA verso gli utenti, come per
 * le segnalazioni di pericolo; le chiavi esterne esistono nel DDL. Visibilità e oscuramento non cambiano sull'entità ma
 * con UPDATE condizionali in {@code MushroomSpotRepository}: così il PATCH del proprietario e l'oscuramento del
 * gestore, se avvengono insieme, non si sovrascrivono a vicenda.
 */
@Entity
@Table(name = "mushroom_spots")
public class MushroomSpot extends AuditableEntity {
    /** Lunghezza massima della nota, uguale al DDL. */
    public static final int NOTE_MAX_LENGTH = 500;

    @Column(name = "reporter_id", nullable = false, updatable = false)
    private UUID reporterId;

    @Column(name = "location", nullable = false, columnDefinition = "geometry(Point,4326)")
    private Point location;

    /** Specie trovata, facoltativa: codice del catalogo. */
    @Column(name = "species_code", length = 60)
    private String speciesCode;

    @Column(name = "found_on", nullable = false)
    private LocalDate foundOn;

    @Column(name = "note", length = NOTE_MAX_LENGTH)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(name = "visibility", nullable = false, length = 10)
    private SpotVisibility visibility;

    /** Istante in cui un gestore l'ha nascosto; {@code null} se visibile. */
    @Column(name = "hidden_at")
    private Instant hiddenAt;

    @Column(name = "hidden_by")
    private UUID hiddenBy;

    /** Costruttore richiesto da JPA. */
    protected MushroomSpot() {}

    /**
     * @param reporterId  utente che segnala
     * @param location    posizione con SRID 4326
     * @param speciesCode specie, facoltativa
     * @param foundOn     giorno del ritrovamento
     * @param note        nota facoltativa
     * @param visibility  visibilità scelta
     * @throws IllegalArgumentException se la posizione non ha SRID 4326
     */
    public MushroomSpot(UUID reporterId, Point location, String speciesCode, LocalDate foundOn, String note,
                        SpotVisibility visibility) {
        this.reporterId = Objects.requireNonNull(reporterId, "reporterId cannot be null");
        Objects.requireNonNull(location, "location cannot be null");
        if (location.getSRID() != 4326) {
            throw new IllegalArgumentException("Spot location must have SRID 4326");
        }
        this.location = location;
        this.speciesCode = speciesCode;
        this.foundOn = Objects.requireNonNull(foundOn, "foundOn cannot be null");
        this.note = note;
        this.visibility = Objects.requireNonNull(visibility, "visibility cannot be null");
    }

    /**
     * Dice se un utente può vedere il posto: chi l'ha segnalato sempre, gli altri solo se è pubblico e non nascosto.
     *
     * @param userId utente che chiede
     * @return {@code true} se il posto è visibile
     */
    public boolean isVisibleTo(UUID userId) {
        return reporterId.equals(userId) || isShared();
    }

    /**
     * Dice se il posto è condiviso con gli altri, cioè pubblico e non nascosto. Se non lo è, il posto è il diario del
     * proprietario: i post degli altri restano salvati ma non si mostrano, e tornano se il posto torna condiviso.
     *
     * @return {@code true} se il posto è pubblico e non nascosto
     */
    public boolean isShared() {
        return visibility == SpotVisibility.PUBLIC && hiddenAt == null;
    }

    public boolean isHidden() { return hiddenAt != null; }
    public UUID getReporterId() { return reporterId; }
    public Point getLocation() { return location; }
    public String getSpeciesCode() { return speciesCode; }
    public LocalDate getFoundOn() { return foundOn; }
    public String getNote() { return note; }
    public SpotVisibility getVisibility() { return visibility; }
}
