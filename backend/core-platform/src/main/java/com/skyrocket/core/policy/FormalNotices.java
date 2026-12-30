package com.skyrocket.core.policy;

import static com.skyrocket.core.policy.PolicyService.OBJECT_TYPE;

import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.document.Documents;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.org.Branding;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyService;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/**
 * Mises en demeure PDF des échéances impayées (§5.8) : rendues dans la langue préférée du client, à la marque du
 * locataire, rangées parmi les documents du contrat, dans la transaction de l'étape de la procédure.
 */
@Component
class FormalNotices {

    private final Documents documents;
    private final PartyService parties;
    private final Branding branding;

    FormalNotices(Documents documents, PartyService parties, Branding branding) {
        this.documents = documents;
        this.parties = parties;
        this.branding = branding;
    }

    StoredDocument issue(Policy policy, Invoice invoice, LocalDate noticeOn, DunningSteps.Procedure procedure,
            Instant at) {
        String language = parties.recipient(policy.partyId()).map(Party::preferredLanguage).orElse("fr");
        return documents.generate(OBJECT_TYPE, policy.id(), PolicyDocuments.FORMAL_NOTICE,
                PolicyDocuments.formalNoticeFileName(invoice, language),
                PolicyDocuments.formalNotice(branding.current().displayName(), language, invoice, policy, noticeOn,
                        DunningSteps.suspensionOn(noticeOn, procedure), procedure.cancellationAfterDays()),
                at, PolicyReceivables.SYSTEM.username());
    }
}
