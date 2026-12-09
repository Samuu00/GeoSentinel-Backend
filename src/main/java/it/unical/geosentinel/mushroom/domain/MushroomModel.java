// Entità JPA di una versione del modello di riconoscimento dei funghi (tabella mushroom_models, M14.4). Il file ONNX
// sta su MinIO; qui ci sono la sua impronta, le classi nell'ordine dell'uscita e i parametri che l'app usa per
// preparare la foto. Al massimo una versione è attiva (indice unico parziale in V25).
package it.unical.geosentinel.mushroom.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.domain.Persistable;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Versione registrata del modello. La chiave è la versione, scelta da chi addestra il modello: per questo implementa
 * {@link Persistable}, così {@code save} fa sempre un INSERT e una versione doppia viola la chiave primaria (409)
 * invece di sovrascrivere la riga esistente con un merge.
 */
@Entity
@Table(name = "mushroom_models")
@EntityListeners(AuditingEntityListener.class)
public class MushroomModel implements Persistable<String> {
    @Id
    @Column(name = "version", length = 40)
    private String version;

    @Column(name = "object_key", nullable = false, length = 200, updatable = false)
    private String objectKey;

    /** SHA-256 del file in esadecimale minuscolo: l'app usa il modello solo se torna. */
    @Column(name = "sha256", nullable = false, length = 64, updatable = false)
    private String sha256;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    /** Codici delle classi nell'ordine dell'uscita del modello. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "classes", nullable = false, updatable = false, columnDefinition = "varchar(60)[]")
    private String[] classes;

    @Column(name = "input_width", nullable = false, updatable = false)
    private short inputWidth;

    @Column(name = "input_height", nullable = false, updatable = false)
    private short inputHeight;

    /** Lato corto dopo il ridimensionamento, prima del ritaglio centrale. */
    @Column(name = "input_resize", nullable = false, updatable = false)
    private short inputResize;

    /** Media per canale RGB. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "input_mean", nullable = false, updatable = false, columnDefinition = "real[]")
    private Float[] inputMean;

    /** Deviazione standard per canale RGB. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "input_std", nullable = false, updatable = false, columnDefinition = "real[]")
    private Float[] inputStd;

    /** Probabilità minima della prima classe sotto cui l'app risponde "non riconosciuto". */
    @Column(name = "threshold", nullable = false, updatable = false)
    private float threshold;

    @Column(name = "active", nullable = false)
    private boolean active;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @CreatedBy
    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    /** {@code true} finché la riga non è stata salvata o letta: decide tra INSERT e merge. */
    @Transient
    private boolean isNew = true;

    /** Costruttore richiesto da JPA. */
    protected MushroomModel() {}

    /**
     * Crea una versione non attiva. I valori li ha già controllati il service.
     */
    public MushroomModel(String version, String objectKey, String sha256, long sizeBytes, List<String> classes,
                         int inputWidth, int inputHeight, int inputResize, List<Float> inputMean,
                         List<Float> inputStd, float threshold) {
        this.version = version;
        this.objectKey = objectKey;
        this.sha256 = sha256;
        this.sizeBytes = sizeBytes;
        this.classes = classes.toArray(String[]::new);
        this.inputWidth = (short) inputWidth;
        this.inputHeight = (short) inputHeight;
        this.inputResize = (short) inputResize;
        this.inputMean = inputMean.toArray(Float[]::new);
        this.inputStd = inputStd.toArray(Float[]::new);
        this.threshold = threshold;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    @Override
    public String getId() { return version; }

    @Override
    public boolean isNew() { return isNew; }

    public String getVersion() { return version; }
    public String getObjectKey() { return objectKey; }
    public String getSha256() { return sha256; }
    public long getSizeBytes() { return sizeBytes; }
    public List<String> getClasses() { return List.of(classes); }
    public int getInputWidth() { return inputWidth; }
    public int getInputHeight() { return inputHeight; }
    public int getInputResize() { return inputResize; }
    public List<Float> getInputMean() { return List.of(inputMean); }
    public List<Float> getInputStd() { return List.of(inputStd); }
    public float getThreshold() { return threshold; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
}
