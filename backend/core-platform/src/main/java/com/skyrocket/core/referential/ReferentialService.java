package com.skyrocket.core.referential;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Export et import Excel des référentiels. L'export est public ; l'import, réservé à {@code PLATFORM_ADMIN},
 * remplace tous les éléments d'une liste pour une juridiction, à la révision lue ({@code If-Match}), et se journalise.
 */
@Service
class ReferentialService {

    static final String PLATFORM_ADMIN = "PLATFORM_ADMIN";
    static final String OBJECT_TYPE = "REFERENTIAL";
    static final String UPDATED = "referential.updated";

    private final ReferentialRepository referentials;
    private final AuditTrail audit;

    ReferentialService(ReferentialRepository referentials, AuditTrail audit) {
        this.referentials = referentials;
        this.audit = audit;
    }

    /** Classeur d'une portée et sa révision (0 si la juridiction n'a pas encore d'éléments). */
    record Export(byte[] workbook, long revision) {}

    Export export(String code, String jurisdiction, String language) {
        CodeList list = ReferentialController.find(referentials, code);
        ReferentialController.requireJurisdiction(jurisdiction, "/query/jurisdiction");
        List<CodeListItem> items = referentials.items(
                code, new ItemQuery(jurisdiction, null, false, null, 0, ReferentialWorkbook.MAX_ITEMS));
        return new Export(ReferentialWorkbook.write(list, jurisdiction, items, language), revision(code, jurisdiction));
    }

    /**
     * Remplace les éléments d'une portée par ceux d'un classeur.
     *
     * @param precondition reçoit la révision actuelle (0 pour une portée nouvelle) et lève 428 ou 412 si la requête
     *     ne la vise pas
     * @return la portée remplacée, avec sa nouvelle révision
     */
    @Transactional
    Scope importWorkbook(Actor actor, String code, String jurisdiction, byte[] workbook, LongConsumer precondition) {
        actor.requireAnyRole(PLATFORM_ADMIN);
        CodeList list = ReferentialController.find(referentials, code);
        ReferentialController.requireJurisdiction(jurisdiction, "/query/jurisdiction");
        long current = revision(code, jurisdiction);
        precondition.accept(current);
        Set<String> parents = list.parentList() == null || list.hierarchical()
                ? Set.of()
                : referentials.codes(list.parentList(), jurisdiction);
        ReferentialWorkbook.Sheet sheet = ReferentialWorkbook.read(list, jurisdiction, workbook, parents);
        Set<String> kept = sheet.items().stream().map(CodeListItem::code).collect(Collectors.toSet());
        List<String> inUse = referentials.referencedParents(code, jurisdiction).stream()
                .filter(parent -> !kept.contains(parent))
                .sorted()
                .toList();
        if (!inUse.isEmpty()) {
            throw inUse(code, jurisdiction, inUse);
        }
        long revision;
        try {
            revision = referentials.replace(
                    code, jurisdiction, sheet.items(), sheet.status(), sheet.source(), current);
        } catch (OptimisticLockingFailureException concurrent) {
            throw new BusinessException(
                    ErrorCode.PRECONDITION_FAILED,
                    LocalizedMessage.of(
                            "La liste " + code + " (" + jurisdiction + ") a été modifiée pendant l'import : relisez-la"
                                    + " puis importez à nouveau.",
                            "List " + code + " (" + jurisdiction + ") changed during the import: read it again, then"
                                    + " import again."));
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("jurisdiction", jurisdiction);
        details.put("revision", revision);
        details.put("itemCount", sheet.items().size());
        details.put("status", sheet.status().name());
        details.put("source", "XLSX");
        audit.record(new AuditRecord(UPDATED, OBJECT_TYPE, list.id(), code + " " + jurisdiction, actor, details));
        return referentials.scope(code, jurisdiction).orElseThrow();
    }

    private long revision(String code, String jurisdiction) {
        return referentials.scope(code, jurisdiction).map(Scope::revision).orElse(0L);
    }

    private static BusinessException inUse(String code, String jurisdiction, List<String> codes) {
        String listed = String.join(", ", codes);
        return new BusinessException(
                ErrorCode.RESOURCE_IN_USE,
                LocalizedMessage.of(
                        "Import refusé : des éléments retirés de " + code + " (" + jurisdiction + ") sont encore les"
                                + " parents d'éléments d'une autre liste.",
                        "Import refused: items removed from " + code + " (" + jurisdiction + ") are still the parents"
                                + " of items of another list."),
                List.of(new FieldViolation("/workbook/0", "IN_USE", LocalizedMessage.of(
                        "Codes encore utilisés comme parents : " + listed + ". Gardez-les, ou modifiez d'abord la liste"
                                + " qui les utilise.",
                        "Codes still used as parents: " + listed + ". Keep them, or first change the list that uses"
                                + " them."))),
                List.of());
    }
}
