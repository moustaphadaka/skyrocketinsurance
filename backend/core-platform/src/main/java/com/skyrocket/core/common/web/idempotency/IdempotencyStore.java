package com.skyrocket.core.common.web.idempotency;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Clés d'idempotence d'un locataire (table {@code common.idempotency_record}, sous RLS). Chaque
 * instruction s'exécute hors transaction : une réservation est visible des requêtes concurrentes dès
 * qu'elle est prise.
 */
@Repository
public class IdempotencyStore {

    /** Durée de conservation d'une réponse (§9.6). */
    static final String RETENTION = "72 hours";

    /**
     * Au-delà, une réservation encore ouverte est celle d'une requête interrompue (arrêt du serveur) :
     * une nouvelle requête la reprend plutôt que d'attendre la fin de la conservation.
     */
    static final String ABANDONED_AFTER = "5 minutes";

    sealed interface Reservation {}

    /** La clé est réservée pour cette requête : la traiter, puis {@link #complete} ou {@link #release}. */
    record Reserved() implements Reservation {}

    /** La même requête a déjà reçu cette réponse. */
    record Replay(StoredResponse response) implements Reservation {}

    /** La clé a servi pour une autre requête. */
    record Mismatch() implements Reservation {}

    /** La même clé est en cours de traitement par une autre requête. */
    record InProgress() implements Reservation {}

    private final JdbcClient jdbc;

    IdempotencyStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Reservation reserve(UUID tenant, String key, String requestHash) {
        // Passé la conservation, une clé est oubliée : elle vaut pour une nouvelle requête.
        jdbc.sql("delete from common.idempotency_record where tenant_id = :tenant"
                        + " and created_at < now() - cast(:retention as interval)")
                .param("tenant", tenant)
                .param("retention", RETENTION)
                .update();
        int reserved = jdbc.sql(
                        """
                        insert into common.idempotency_record (tenant_id, key, request_hash, status)
                        values (:tenant, :key, :hash, 0)
                        on conflict (tenant_id, key) do update
                          set request_hash = excluded.request_hash, created_at = now()
                          where idempotency_record.status = 0
                            and idempotency_record.created_at < now() - cast(:abandoned as interval)
                        """)
                .param("tenant", tenant)
                .param("key", key)
                .param("hash", requestHash)
                .param("abandoned", ABANDONED_AFTER)
                .update();
        if (reserved == 1) {
            return new Reserved();
        }
        return jdbc.sql(
                        """
                        select request_hash, status, content_type, content_language, body, location, etag
                        from common.idempotency_record where tenant_id = :tenant and key = :key
                        """)
                .param("tenant", tenant)
                .param("key", key)
                .query((row, n) -> {
                    if (!row.getString("request_hash").equals(requestHash)) {
                        return (Reservation) new Mismatch();
                    }
                    int status = row.getInt("status");
                    if (status == 0) {
                        return new InProgress();
                    }
                    return new Replay(new StoredResponse(
                            status,
                            row.getString("content_type"),
                            row.getString("content_language"),
                            row.getBytes("body"),
                            row.getString("location"),
                            row.getString("etag")));
                })
                .optional()
                // Réservation libérée entre-temps par une requête concurrente en échec : réessayer.
                .orElseGet(InProgress::new);
    }

    void complete(UUID tenant, String key, StoredResponse response) {
        jdbc.sql(
                        """
                        update common.idempotency_record
                        set status = :status, content_type = :contentType, content_language = :contentLanguage,
                            body = :body, location = :location, etag = :etag
                        where tenant_id = :tenant and key = :key
                        """)
                .param("status", response.status())
                .param("contentType", response.contentType())
                .param("contentLanguage", response.contentLanguage())
                .param("body", response.body())
                .param("location", response.location())
                .param("etag", response.etag())
                .param("tenant", tenant)
                .param("key", key)
                .update();
    }

    void release(UUID tenant, String key) {
        jdbc.sql("delete from common.idempotency_record where tenant_id = :tenant and key = :key and status = 0")
                .param("tenant", tenant)
                .param("key", key)
                .update();
    }
}
