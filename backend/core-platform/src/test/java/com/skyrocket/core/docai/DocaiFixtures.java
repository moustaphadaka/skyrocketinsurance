package com.skyrocket.core.docai;

import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.support.OwnerDatabase;
import java.util.UUID;

/** Pièces du dossier écrites directement en base, pour les tests qui émettent un contrat. */
public final class DocaiFixtures {

    private DocaiFixtures() {
    }

    /** Pièce d'identité, permis et carte grise validés pour le dossier du devis (politique de test AUTO-TEST). */
    public static void validateAll(UUID tenant, Quote quote) {
        for (String type : new String[] {"IDENTITY", "DRIVING_LICENCE", "VEHICLE_REGISTRATION"}) {
            OwnerDatabase.execute(
                    """
                    insert into docai.piece (tenant_id, quote_number, quote_id, document_type, document_id, file_name,
                      media_type, size_bytes, sha256, status, policy_code, policy_version, uploaded_at, uploaded_by,
                      decided_at, decided_by, decision)
                    values ('%s', '%s', '%s', '%s', '%s', 'piece.jpg', 'image/jpeg', 1, repeat('0', 64), 'VALIDATED',
                      'AUTO-TEST', '2026.1', now(), 'fixture', now(), 'fixture', '{"checks": [], "latencyMs": 0,
                      "inputTokens": 0, "outputTokens": 0, "reason": "Pièce validée par le montage de test."}')
                    """.formatted(tenant, quote.number(), quote.id(), type, UUID.randomUUID()));
        }
    }
}
