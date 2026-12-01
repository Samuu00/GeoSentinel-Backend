// Entità JPA di un impianto sciistico (tabella ski_resorts). Contiene i dati importati da OpenStreetMap e quelli
// impostati dal gestore (stagione, prezzo, capienza, apertura o chiusura manuale), e calcola se in un giorno è aperto.
package it.unical.geosentinel.ski.domain;

import it.unical.geosentinel.shared.domain.AuditableEntity;
import it.unical.geosentinel.shared.domain.exception.BusinessRuleViolationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Impianto sciistico. Gli impianti arrivano solo dall'import, quindi non c'è un costruttore pubblico.
 */
@Entity
@Table(name = "ski_resorts")
public class SkiResort extends AuditableEntity {
    /** Fuso degli impianti: "oggi" è il giorno in Italia, non in UTC. */
    public static final ZoneId ZONE = ZoneId.of("Europe/Rome");
    /** Prezzo massimo a persona al giorno, in centesimi (1000 €). */
    public static final int MAX_PRICE_PER_DAY_CENTS = 100_000;
    /** Capienza massima al giorno. */
    public static final int MAX_DAILY_CAPACITY = 100_000;
    /** Per quanti giorni al massimo vale una decisione del gestore. */
    public static final int MAX_OVERRIDE_DAYS = 365;

    @Column(name = "name", nullable = false, length = 120)
    private String name;
    @Column(name = "location", nullable = false, columnDefinition = "geometry(Point,4326)")
    private Point location;
    /** Inviluppo di impianti e piste, {@code null} se non si conosce. */
    @Column(name = "area", columnDefinition = "geometry(Polygon,4326)")
    private Polygon area;
    @Column(name = "altitude_min_m")
    private Integer altitudeMinM;
    @Column(name = "altitude_max_m")
    private Integer altitudeMaxM;
    @Column(name = "lifts_count")
    private Short liftsCount;
    @Column(name = "pistes_count")
    private Short pistesCount;
    /** Primo giorno della stagione, {@code MM-DD}; presente insieme a {@link #seasonEnd}. */
    @Column(name = "season_start", length = 5)
    private String seasonStart;
    /** Ultimo giorno della stagione, compreso; può essere prima dell'inizio (dicembre → marzo). */
    @Column(name = "season_end", length = 5)
    private String seasonEnd;
    @Enumerated(EnumType.STRING)
    @Column(name = "override_status", length = 10)
    private SkiResortStatus overrideStatus;
    /** Ultimo giorno in cui vale la decisione del gestore, compreso. */
    @Column(name = "override_until")
    private LocalDate overrideUntil;
    @Column(name = "price_per_day_cents")
    private Integer pricePerDayCents;
    /** Sciatori al giorno; {@code null} se gli skipass non sono in vendita. */
    @Column(name = "daily_capacity")
    private Integer dailyCapacity;
    @Column(name = "manager_id")
    private UUID managerId;
    @Version
    @Column(name = "version", nullable = false)
    private long version;

    /** Costruttore richiesto da JPA e usato dai test. */
    protected SkiResort() {}

    /**
     * Stato in un giorno: vale la decisione del gestore se è ancora valida, altrimenti la stagione.
     *
     * @param day giorno, da oggi in poi
     * @return stato e motivo
     */
    public ResortStatus statusOn(LocalDate day) {
        if (overrideStatus != null && !day.isAfter(overrideUntil)) {
            return new ResortStatus(overrideStatus, StatusReason.MANAGER);
        }
        if (seasonStart == null) {
            return new ResortStatus(SkiResortStatus.UNKNOWN, StatusReason.NOT_CONFIGURED);
        }
        MonthDay current = MonthDay.from(day);
        boolean afterStart = !current.isBefore(monthDay(seasonStart));
        boolean beforeEnd = !current.isAfter(monthDay(seasonEnd));
        boolean wraps = seasonStart.compareTo(seasonEnd) > 0;
        boolean open = wraps ? afterStart || beforeEnd : afterStart && beforeEnd;
        return new ResortStatus(open ? SkiResortStatus.OPEN : SkiResortStatus.CLOSED, StatusReason.SEASON);
    }

    /**
     * Sostituisce stagione, prezzo e capienza; {@code null} toglie il valore. Gli skipass già venduti non cambiano.
     *
     * @param seasonStart      primo giorno {@code MM-DD}, insieme all'ultimo
     * @param seasonEnd        ultimo giorno {@code MM-DD}
     * @param pricePerDayCents prezzo a persona al giorno in centesimi
     * @param dailyCapacity    sciatori al giorno; il confronto con i posti già venduti è nel service
     * @throws BusinessRuleViolationException se un valore non è valido
     */
    public void configure(String seasonStart, String seasonEnd, Integer pricePerDayCents, Integer dailyCapacity) {
        if ((seasonStart == null) != (seasonEnd == null)) {
            throw new BusinessRuleViolationException("Season start and end must be set together");
        }
        if (seasonStart != null) {
            monthDay(seasonStart);
            monthDay(seasonEnd);
        }
        if (pricePerDayCents != null && (pricePerDayCents < 0 || pricePerDayCents > MAX_PRICE_PER_DAY_CENTS)) {
            throw new BusinessRuleViolationException("Price per day must be between 0 and " + MAX_PRICE_PER_DAY_CENTS + " cents");
        }
        if (dailyCapacity != null && (dailyCapacity < 1 || dailyCapacity > MAX_DAILY_CAPACITY)) {
            throw new BusinessRuleViolationException("Daily capacity must be between 1 and " + MAX_DAILY_CAPACITY);
        }
        this.seasonStart = seasonStart;
        this.seasonEnd = seasonEnd;
        this.pricePerDayCents = pricePerDayCents;
        this.dailyCapacity = dailyCapacity;
    }

    /**
     * Apre o chiude l'impianto fino a un giorno, oppure toglie la decisione precedente.
     *
     * @param status {@code OPEN} o {@code CLOSED}; {@code null} per toglierla
     * @param until  ultimo giorno compreso, insieme allo stato
     * @param today  oggi
     * @throws BusinessRuleViolationException se lo stato o la data non sono validi
     */
    public void override(SkiResortStatus status, LocalDate until, LocalDate today) {
        if ((status == null) != (until == null)) {
            throw new BusinessRuleViolationException("Override status and end date must be set together");
        }
        if (status == SkiResortStatus.UNKNOWN) {
            throw new BusinessRuleViolationException("Override status must be OPEN or CLOSED");
        }
        if (until != null && (until.isBefore(today) || until.isAfter(today.plusDays(MAX_OVERRIDE_DAYS)))) {
            throw new BusinessRuleViolationException("Override end date must be within " + MAX_OVERRIDE_DAYS + " days from today");
        }
        this.overrideStatus = status;
        this.overrideUntil = until;
    }

    /**
     * @param days   giorni, positivo
     * @param skiers sciatori, positivo
     * @return prezzo attuale × giorni × sciatori in centesimi, {@code null} se non c'è un prezzo
     */
    public Integer totalPriceCents(long days, int skiers) {
        return pricePerDayCents == null ? null : Math.toIntExact(pricePerDayCents * days * skiers);
    }

    /**
     * @param userId utente
     * @return {@code true} se è il gestore di questo impianto
     */
    public boolean isManagedBy(UUID userId) { return userId.equals(managerId); }

    /** Converte {@code MM-DD}; il formato ISO di MonthDay è {@code --MM-DD}. */
    private static MonthDay monthDay(String value) {
        try {
            return MonthDay.parse("--" + value);
        } catch (DateTimeException e) {
            throw new BusinessRuleViolationException("'" + value + "' is not a valid MM-DD day");
        }
    }

    public String getName() { return name; }
    public Point getLocation() { return location; }
    public Polygon getArea() { return area; }
    public Integer getAltitudeMinM() { return altitudeMinM; }
    public Integer getAltitudeMaxM() { return altitudeMaxM; }
    public Short getLiftsCount() { return liftsCount; }
    public Short getPistesCount() { return pistesCount; }
    public String getSeasonStart() { return seasonStart; }
    public String getSeasonEnd() { return seasonEnd; }
    public SkiResortStatus getOverrideStatus() { return overrideStatus; }
    public LocalDate getOverrideUntil() { return overrideUntil; }
    public Integer getPricePerDayCents() { return pricePerDayCents; }
    public Integer getDailyCapacity() { return dailyCapacity; }
    public UUID getManagerId() { return managerId; }
    public long getVersion() { return version; }
}
