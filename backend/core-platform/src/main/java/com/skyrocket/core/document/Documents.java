package com.skyrocket.core.document;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Documents générés (rendu PDF d'un contenu structuré) et fichiers déposés (pièces du dossier), stockés dans le
 * locataire courant avec l'empreinte SHA-256 des octets. Un document n'est jamais modifié : un document corrigé est un
 * nouveau document.
 */
@Service
public class Documents {

    static final String PDF = "application/pdf";

    private final DocumentRepository repository;

    Documents(DocumentRepository repository) {
        this.repository = repository;
    }

    /** Rend le contenu en PDF et le stocke, dans la transaction de l'appelant s'il en a une. */
    @Transactional
    public StoredDocument generate(String subjectType, UUID subjectId, String kind, String fileName,
            DocumentContent content, Instant at, String createdBy) {
        byte[] pdf = PdfRenderer.render(content, at);
        return repository.insert(new StoredDocument(null, subjectType, subjectId, kind, fileName, PDF, pdf.length,
                sha256(pdf), at, createdBy), pdf);
    }

    /**
     * Stocke un fichier déposé (photo ou scan d'une pièce : JPEG, PNG ou PDF), dans la transaction de l'appelant s'il
     * en a une.
     */
    @Transactional
    public StoredDocument store(String subjectType, UUID subjectId, String kind, String fileName, String mediaType,
            byte[] bytes, Instant at, String createdBy) {
        return repository.insert(new StoredDocument(null, subjectType, subjectId, kind, fileName, mediaType,
                bytes.length, sha256(bytes), at, createdBy), bytes);
    }

    /** Octets d'un document du locataire courant ; vide pour un document inconnu ou d'un autre locataire. */
    @Transactional(readOnly = true)
    public Optional<byte[]> content(UUID id) {
        return repository.content(id);
    }

    /** Document du locataire courant, sans ses octets. */
    @Transactional(readOnly = true)
    public Optional<StoredDocument> find(UUID id) {
        return repository.find(id);
    }

    /** Documents d'un objet, du plus ancien au plus récent. */
    @Transactional(readOnly = true)
    public List<StoredDocument> list(String subjectType, UUID subjectId) {
        return repository.list(subjectType, subjectId);
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }
}
