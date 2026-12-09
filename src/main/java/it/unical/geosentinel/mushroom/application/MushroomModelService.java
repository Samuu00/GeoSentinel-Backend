// Service delle versioni del modello di riconoscimento dei funghi (M14.4, ADR-0030): registrazione e attivazione da
// parte di un ADMIN, modello attivo per l'app con l'URL firmato del file e le schede delle classi. Il backend non
// esegue mai il modello: lo distribuisce, e l'app lo usa sul telefono.
package it.unical.geosentinel.mushroom.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import it.unical.geosentinel.media.application.port.ObjectStorage;
import it.unical.geosentinel.media.application.port.ObjectStorage.StoredObject;
import it.unical.geosentinel.mushroom.application.dto.MushroomViews.CurrentModelView;
import it.unical.geosentinel.mushroom.application.dto.MushroomViews.ModelClassView;
import it.unical.geosentinel.mushroom.application.dto.MushroomViews.ModelInputView;
import it.unical.geosentinel.mushroom.application.dto.MushroomViews.ModelSummaryView;
import it.unical.geosentinel.mushroom.domain.MushroomModel;
import it.unical.geosentinel.mushroom.domain.MushroomSpecies;
import it.unical.geosentinel.mushroom.infrastructure.persistence.MushroomModelRepository;
import it.unical.geosentinel.mushroom.infrastructure.persistence.MushroomSpeciesRepository;
import it.unical.geosentinel.shared.domain.exception.BusinessRuleViolationException;
import it.unical.geosentinel.shared.domain.exception.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Logica dei modelli. I file li carica a mano chi amministra il sistema ({@code docs/operations.md}) sotto
 * {@code mushroom-models/<versione>/} del bucket privato: {@code mushrooms-<versione>.onnx} e {@code labels.json}.
 */
@Service
public class MushroomModelService {
    private static final Logger log = LoggerFactory.getLogger(MushroomModelService.class);

    /** Versione: lettere, cifre, punto, trattino e trattino basso; finisce nella chiave dell'oggetto. */
    public static final String VERSION_REGEX = "^[A-Za-z0-9][A-Za-z0-9._-]{0,39}$";
    /** Codice di una classe, come i codici del catalogo ({@code boletus-edulis}). */
    private static final Pattern CODE = Pattern.compile("^[a-z][a-z0-9-]{1,59}$");
    /** Dimensione massima del file del modello: il service lo legge tutto in memoria per l'impronta. */
    static final long MAX_MODEL_BYTES = 50L * 1024 * 1024;
    /** Dimensione massima di labels.json. */
    static final long MAX_LABELS_BYTES = 256L * 1024;
    /** Validità dell'URL firmato del modello. */
    static final Duration DOWNLOAD_URL_TTL = Duration.ofMinutes(15);
    private static final String MODEL_CONTENT_TYPE = "application/octet-stream";

    private final MushroomModelRepository modelRepository;
    private final MushroomSpeciesRepository speciesRepository;
    private final ObjectStorage storage;
    private final JsonMapper jsonMapper;

    public MushroomModelService(MushroomModelRepository modelRepository, MushroomSpeciesRepository speciesRepository,
                                ObjectStorage storage, JsonMapper jsonMapper) {
        this.modelRepository = modelRepository;
        this.speciesRepository = speciesRepository;
        this.storage = storage;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Registra una versione già caricata su MinIO, non attiva. Controlla che {@code labels.json} sia coerente e che
     * ogni classe abbia una specie (catalogo o scheda ridotta), poi calcola lo SHA-256 del file. Nessuna transazione
     * è aperta durante le letture da MinIO: l'unica scrittura è l'INSERT finale, e una versione già registrata viola
     * la chiave primaria (409) anche se due richieste arrivano insieme.
     *
     * @param version versione, uguale a quella di {@code labels.json}
     * @return la versione registrata
     * @throws DuplicateKeyException          se la versione esiste già (409)
     * @throws BusinessRuleViolationException se i file mancano o non sono coerenti (422)
     */
    @PreAuthorize("hasRole('ADMIN')")
    public ModelSummaryView register(String version) {
        if (version == null || !version.matches(VERSION_REGEX) || version.contains("..")) {
            throw new BusinessRuleViolationException("Invalid model version");
        }
        if (modelRepository.existsById(version)) {
            throw new DuplicateKeyException("Model version " + version + " is already registered");
        }
        String prefix = "mushroom-models/" + version + "/";
        String modelKey = prefix + "mushrooms-" + version + ".onnx";

        Labels labels = readLabels(prefix + "labels.json");
        validate(version, labels);

        StoredObject model = storage.stat(modelKey)
                .orElseThrow(() -> new BusinessRuleViolationException("Model file not found: " + modelKey));
        if (model.sizeBytes() <= 0 || model.sizeBytes() > MAX_MODEL_BYTES) {
            throw new BusinessRuleViolationException("Model file must be between 1 byte and "
                    + MAX_MODEL_BYTES / (1024 * 1024) + " MB");
        }
        // ponytail: il file passa tutto in memoria (al massimo 50 MB, una volta per versione); uno stream se il
        // modello crescesse. Se l'oggetto cambia durante la lettura l'impronta non torna e l'app rifiuta il file.
        byte[] bytes = storage.readHead(modelKey, (int) model.sizeBytes());
        if (bytes.length != model.sizeBytes()) {
            throw new BusinessRuleViolationException("Model file changed while it was being read");
        }

        MushroomModel saved = modelRepository.saveAndFlush(new MushroomModel(version, modelKey, sha256(bytes),
                model.sizeBytes(), labels.classes(), labels.input().width(), labels.input().height(),
                labels.input().resize(), labels.input().mean(), labels.input().std(), labels.threshold()));
        log.info("Mushroom model registered: version={}, classes={}", version, labels.classes().size());
        return ModelSummaryView.from(saved);
    }

    /**
     * Attiva una versione e spegne le altre nella stessa transazione. Serve anche per tornare a una versione
     * precedente. Con attivazioni simultanee di versioni diverse quella che arriva dopo viola l'indice unico o
     * trova la riga bloccata (409); resta sempre una sola versione attiva ({@code MushroomModelIT}).
     *
     * @param version versione da attivare
     * @return la versione, ora attiva
     * @throws ResourceNotFoundException se la versione non è registrata
     */
    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public ModelSummaryView activate(String version) {
        modelRepository.deactivateAllExcept(version);
        if (modelRepository.activate(version) == 0) {
            throw new ResourceNotFoundException("Mushroom model " + version + " not found");
        }
        log.info("Mushroom model activated: version={}", version);
        return modelRepository.findById(version).map(ModelSummaryView::from).orElseThrow();
    }

    /**
     * Modello attivo per l'app: URL firmato del file (la firma è un calcolo locale, nessuna chiamata a MinIO) e una
     * scheda per ogni classe, nell'ordine dell'uscita del modello.
     *
     * @return il modello attivo
     * @throws ResourceNotFoundException se nessun modello è attivo
     */
    @Transactional(readOnly = true)
    public CurrentModelView current() {
        MushroomModel m = modelRepository.findByActiveTrue()
                .orElseThrow(() -> new ResourceNotFoundException("No active mushroom model"));
        Map<String, MushroomSpecies> species = speciesRepository.findAllById(m.getClasses()).stream()
                .collect(Collectors.toMap(MushroomSpecies::getCode, Function.identity()));
        List<ModelClassView> classes = m.getClasses().stream().map(code -> {
            MushroomSpecies s = species.get(code);
            if (s == null) {
                // Le migrazioni ripetibili aggiornano e non cancellano: succede solo con una riga tolta a mano
                throw new IllegalStateException("Mushroom species " + code + " of model " + m.getVersion() + " is missing");
            }
            return ModelClassView.from(s);
        }).toList();
        return new CurrentModelView(m.getVersion(),
                storage.generatePresignedDownloadUrl(m.getObjectKey(), MODEL_CONTENT_TYPE, DOWNLOAD_URL_TTL),
                m.getSha256(), m.getSizeBytes(),
                new ModelInputView(m.getInputWidth(), m.getInputHeight(), m.getInputResize(), m.getInputMean(),
                        m.getInputStd()),
                m.getThreshold(), classes);
    }

    /**
     * @param key chiave di labels.json
     * @return il contenuto letto
     */
    private Labels readLabels(String key) {
        StoredObject stored = storage.stat(key)
                .orElseThrow(() -> new BusinessRuleViolationException("labels.json not found: " + key));
        if (stored.sizeBytes() <= 0 || stored.sizeBytes() > MAX_LABELS_BYTES) {
            throw new BusinessRuleViolationException("labels.json must be between 1 byte and "
                    + MAX_LABELS_BYTES / 1024 + " KB");
        }
        Labels labels;
        try {
            labels = jsonMapper.readValue(storage.readHead(key, (int) stored.sizeBytes()), Labels.class);
        } catch (JacksonException e) {
            throw new BusinessRuleViolationException("labels.json is not valid JSON");
        }
        if (labels == null) {
            throw new BusinessRuleViolationException("labels.json is empty");
        }
        return labels;
    }

    /**
     * Controlla labels.json: stessa versione, classi valide, senza doppioni e tutte presenti in mushroom_species,
     * preparazione dell'immagine e soglia nei limiti del DDL (un valore fuori darebbe un 409 generico dal CHECK).
     */
    private void validate(String version, Labels l) {
        if (!version.equals(l.version())) {
            throw new BusinessRuleViolationException("labels.json is for another version, not " + version);
        }
        List<String> classes = l.classes();
        if (classes == null || classes.size() < 2) {
            throw new BusinessRuleViolationException("labels.json must list at least two classes");
        }
        if (classes.stream().anyMatch(c -> c == null || !CODE.matcher(c).matches())) {
            throw new BusinessRuleViolationException("labels.json contains an invalid class code");
        }
        if (new HashSet<>(classes).size() != classes.size()) {
            throw new BusinessRuleViolationException("labels.json contains duplicate classes");
        }
        Input in = l.input();
        if (in == null || in.width() == null || in.height() == null || in.resize() == null
                || in.width() < 32 || in.width() > 1024 || in.height() < 32 || in.height() > 1024
                || in.resize() < Math.max(in.width(), in.height()) || in.resize() > 2048
                || !rgb(in.mean(), false) || !rgb(in.std(), true)) {
            throw new BusinessRuleViolationException("labels.json has an invalid input specification");
        }
        if (l.threshold() == null || !(l.threshold() >= 0 && l.threshold() <= 1)) {
            throw new BusinessRuleViolationException("labels.json threshold must be between 0 and 1");
        }
        Set<String> known = speciesRepository.findAllById(classes).stream().map(MushroomSpecies::getCode)
                .collect(Collectors.toSet());
        List<String> missing = classes.stream().filter(c -> !known.contains(c)).toList();
        if (!missing.isEmpty()) {
            throw new BusinessRuleViolationException("Classes without a mushroom species: "
                    + String.join(", ", missing.subList(0, Math.min(20, missing.size())))
                    + (missing.size() > 20 ? " and " + (missing.size() - 20) + " more" : ""));
        }
    }

    /**
     * @param values   tre valori per canale RGB, tra 0 e 1
     * @param positive {@code true} se devono essere maggiori di zero (deviazione standard)
     * @return {@code true} se sono tre numeri finiti nei limiti
     */
    private static boolean rgb(List<Float> values, boolean positive) {
        return values != null && values.size() == 3 && values.stream().allMatch(v -> v != null && Float.isFinite(v)
                && (positive ? v > 0 : v >= 0) && v <= 1);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /** Contenuto di labels.json scritto dal notebook di quantizzazione; i campi in più si ignorano. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Labels(String version, Input input, Float threshold, List<String> classes) {}

    /** Preparazione dell'immagine in labels.json. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Input(Integer width, Integer height, Integer resize, List<Float> mean, List<Float> std) {}
}
