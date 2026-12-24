package com.skyrocket.core.document;

import com.skyrocket.core.common.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Accès à {@code document.document} (sous RLS, en ajout seul). */
@Repository
class DocumentRepository {

    private static final String COLUMNS =
            "id, subject_type, subject_id, kind, file_name, media_type, size, sha256, created_at, created_by";

    private final JdbcClient jdbc;

    DocumentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    StoredDocument insert(StoredDocument document, byte[] content) {
        UUID id = jdbc.sql("""
                        insert into document.document (tenant_id, subject_type, subject_id, kind, file_name, media_type,
                          content, size, sha256, created_at, created_by)
                        values (:tenant, :subjectType, :subjectId, :kind, :fileName, :mediaType, :content, :size,
                          :sha256, :createdAt, :createdBy)
                        returning id
                        """)
                .param("tenant", TenantContext.require())
                .param("subjectType", document.subjectType())
                .param("subjectId", document.subjectId())
                .param("kind", document.kind())
                .param("fileName", document.fileName())
                .param("mediaType", document.mediaType())
                .param("content", content)
                .param("size", document.size())
                .param("sha256", document.sha256())
                .param("createdAt", OffsetDateTime.ofInstant(document.createdAt(), ZoneOffset.UTC))
                .param("createdBy", document.createdBy())
                .query(UUID.class)
                .single();
        return find(id).orElseThrow();
    }

    Optional<StoredDocument> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from document.document where id = :id")
                .param("id", id)
                .query(DocumentRepository::map)
                .optional();
    }

    Optional<byte[]> content(UUID id) {
        return jdbc.sql("select content from document.document where id = :id")
                .param("id", id)
                .query((row, n) -> row.getBytes("content"))
                .optional();
    }

    List<StoredDocument> list(String subjectType, UUID subjectId) {
        return jdbc.sql("select " + COLUMNS + " from document.document where subject_type = :subjectType"
                        + " and subject_id = :subjectId order by id")
                .param("subjectType", subjectType)
                .param("subjectId", subjectId)
                .query(DocumentRepository::map)
                .list();
    }

    private static StoredDocument map(ResultSet row, int n) throws SQLException {
        return new StoredDocument(
                row.getObject("id", UUID.class),
                row.getString("subject_type"),
                row.getObject("subject_id", UUID.class),
                row.getString("kind"),
                row.getString("file_name"),
                row.getString("media_type"),
                row.getInt("size"),
                row.getString("sha256"),
                row.getObject("created_at", OffsetDateTime.class).toInstant(),
                row.getString("created_by"));
    }
}
