// Repository Spring Data JPA dei metadati dei file. Oltre alle ricerche per proprietario ed entità
// contiene il calcolo della quota usata, il lock applicativo di PostgreSQL che serializza i caricamenti
// dello stesso utente e la cancellazione condizionale usata dal job di pulizia.
package it.unical.geosentinel.media.infrastructure.persistence;

import it.unical.geosentinel.media.domain.MediaFile;
import it.unical.geosentinel.media.domain.MediaStatus;
import it.unical.geosentinel.media.domain.MediaTargetType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Accesso ai dati della tabella media_files.
 */
public interface MediaFileRepository extends JpaRepository<MediaFile, UUID> {
    /**
     * @param id      identificativo del file
     * @param ownerId proprietario
     * @return il file, se esiste ed è dell'utente
     */
    Optional<MediaFile> findByIdAndOwnerId(UUID id, UUID ownerId);
    /**
     * @param entityType tipo dell'entità
     * @param entityId   id dell'entità
     * @param status     stato cercato
     * @return i file allegati all'entità in quello stato
     */
    List<MediaFile> findByEntityTypeAndEntityIdAndStatus(MediaTargetType entityType, UUID entityId, MediaStatus status);

    /**
     * @param entityType tipo dell'entità
     * @param entityId   id dell'entità
     * @return tutti i file allegati, in ogni stato (per cancellarli con l'entità)
     */
    List<MediaFile> findByEntityTypeAndEntityId(MediaTargetType entityType, UUID entityId);

    /**
     * @param entityType tipo delle entità
     * @param entityIds  id delle entità
     * @param status     stato dei file
     * @return i file delle entità, dal più vecchio
     */
    List<MediaFile> findByEntityTypeAndEntityIdInAndStatusOrderByCreatedAtAsc(MediaTargetType entityType, Collection<UUID> entityIds, MediaStatus status);
    /**
     * @param ownerId  proprietario
     * @param pageable paginazione e ordinamento
     * @return la pagina dei file dell'utente
     */
    Page<MediaFile> findByOwnerId(UUID ownerId, Pageable pageable);

    /**
     * Spazio occupato da un utente ai fini della quota: i file {@code READY} più quelli in attesa che si
     * possono ancora caricare (autorizzazione non scaduta). Senza questi ultimi, tanti caricamenti avviati
     * in parallelo e non ancora confermati aggirerebbero la quota.
     *
     * @param ownerId      proprietario
     * @param pendingSince istante dopo il quale un file in attesa conta ancora
     * @param ready        lo stato READY
     * @param pending      lo stato PENDING_UPLOAD
     * @return i byte occupati
     */
    @Query("""
            SELECT COALESCE(SUM(m.sizeBytes), 0) FROM MediaFile m
            WHERE m.ownerId = :ownerId
              AND (m.status = :ready OR (m.status = :pending AND m.createdAt > :pendingSince))
            """)
    long sumQuotaBytes(@Param("ownerId") UUID ownerId,
                       @Param("pendingSince") Instant pendingSince,
                       @Param("ready") MediaStatus ready,
                       @Param("pending") MediaStatus pending);

    /**
     * Prende un advisory lock transazionale di PostgreSQL che serializza le richieste di caricamento dello
     * stesso utente: senza, due richieste leggerebbero la stessa quota e potrebbero superarla insieme. Si
     * usa la forma a due chiavi intere (namespace e utente), che non collide con il lock a una chiave
     * bigint usato dagli SOS. Il lock si rilascia da solo al commit o al rollback.
     *
     * @param namespace chiave che identifica il tipo di lock
     * @param key       chiave ricavata dall'utente
     * @return sempre 1
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(:namespace, :key)", nativeQuery = true)
    Integer lockOwner(@Param("namespace") int namespace, @Param("key") int key);

    /**
     * Caricamenti mai confermati e ormai scaduti, che MediaCleanupJob cancella.
     *
     * @param status   lo stato PENDING_UPLOAD
     * @param cutoff   istante prima del quale il file è scaduto
     * @param pageable dimensione del blocco da trattare
     * @return i file scaduti
     */
    List<MediaFile> findByStatusAndCreatedAtBefore(MediaStatus status, Instant cutoff, Pageable pageable);

    /**
     * Cancella la riga solo se è ancora in attesa: se nel frattempo è arrivata una conferma, quella vince
     * e la riga resta.
     *
     * @param id      identificativo del file
     * @param pending lo stato PENDING_UPLOAD
     * @return 1 se la riga è stata cancellata, 0 altrimenti
     */
    @Modifying
    @Query("DELETE FROM MediaFile m WHERE m.id = :id AND m.status = :pending")
    int deleteIfPending(@Param("id") UUID id, @Param("pending") MediaStatus pending);

    /**
     * Registra un oggetto da cancellare dallo storage, nella stessa transazione che ne cancella la riga.
     *
     * @param objectKey chiave dell'oggetto
     */
    @Modifying
    @Query(value = "INSERT INTO media_object_deletions (object_key) VALUES (:key) ON CONFLICT DO NOTHING", nativeQuery = true)
    void scheduleObjectDeletion(@Param("key") String objectKey);

    /**
     * @param limit numero massimo di chiavi
     * @return le chiavi degli oggetti da cancellare, dalla più vecchia
     */
    @Query(value = "SELECT object_key FROM media_object_deletions ORDER BY created_at LIMIT :limit", nativeQuery = true)
    List<String> findObjectsToDelete(@Param("limit") int limit);

    /**
     * Toglie un oggetto dall'elenco, dopo che lo storage lo ha cancellato.
     *
     * @param objectKey chiave dell'oggetto
     */
    @Transactional
    @Modifying
    @Query(value = "DELETE FROM media_object_deletions WHERE object_key = :key", nativeQuery = true)
    void objectDeleted(@Param("key") String objectKey);

    /**
     * Foto di un utente su un'entità che contano per il tetto: pronte, o in attesa e non ancora scadute.
     *
     * @param entityType     tipo dell'entità
     * @param entityId       entità
     * @param ownerId        utente
     * @param pendingAfter   le attese più vecchie sono scadute e non contano
     * @return il numero di foto
     */
    @Query("""
            SELECT count(m) FROM MediaFile m
            WHERE m.entityType = :entityType AND m.entityId = :entityId AND m.ownerId = :ownerId
              AND (m.status = it.unical.geosentinel.media.domain.MediaStatus.READY
                   OR (m.status = it.unical.geosentinel.media.domain.MediaStatus.PENDING_UPLOAD AND m.createdAt > :pendingAfter))
            """)
    long countForLimit(@Param("entityType") MediaTargetType entityType, @Param("entityId") UUID entityId,
                       @Param("ownerId") UUID ownerId, @Param("pendingAfter") Instant pendingAfter);

    /**
     * @param entityType tipo dell'entità
     * @param entityId   entità
     * @param status     stato
     * @param pageable   pagina e ordinamento
     * @return i file dell'entità
     */
    Page<MediaFile> findByEntityTypeAndEntityIdAndStatus(MediaTargetType entityType, UUID entityId, MediaStatus status, Pageable pageable);

    /**
     * @param entityType tipo dell'entità
     * @param entityId   entità
     * @param ownerId    autore dei file
     * @param status     stato
     * @param pageable   pagina e ordinamento
     * @return i file dell'entità caricati da quell'utente
     */
    Page<MediaFile> findByEntityTypeAndEntityIdAndOwnerIdAndStatus(MediaTargetType entityType, UUID entityId, UUID ownerId, MediaStatus status, Pageable pageable);
}
