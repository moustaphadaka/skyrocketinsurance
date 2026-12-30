package com.skyrocket.core.portal;

import com.skyrocket.core.attestation.Attestation;
import com.skyrocket.core.attestation.Attestations;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.policy.CustomerScope;
import com.skyrocket.core.policy.InvoiceFollowUp;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyDocument;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.policy.PolicySummary;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Lectures de l'espace client (§5.12) pour le client connecté : ses contrats (fiches dont son téléphone vérifié est le
 * téléphone principal), leur attestation, leurs documents, quittances et paiements confirmés. Aucun rôle du
 * back-office ; tout contrat hors de son périmètre se lit 404.
 */
@Service
class PortalService {

    private final PartyService parties;
    private final PolicyService policies;
    private final Attestations attestations;
    private final PaymentService payments;
    private final ProductOffers offers;

    PortalService(PartyService parties, PolicyService policies, Attestations attestations, PaymentService payments,
            ProductOffers offers) {
        this.parties = parties;
        this.policies = policies;
        this.attestations = attestations;
        this.payments = payments;
        this.offers = offers;
    }

    /** Périmètre du client connecté : ses fiches dans le locataire du jeton. */
    CustomerScope scope(PortalSession session) {
        return new CustomerScope(parties.byPrimaryPhone(session.phone()).stream()
                .map(Party::id)
                .collect(Collectors.toSet()));
    }

    /** Contrats du client, les plus récents d'abord (au plus {@code limit}, après le contrat {@code after}). */
    List<PolicySummary> policies(PortalSession session, int limit, String after) {
        return policies.listForCustomer(scope(session), limit, after);
    }

    PortalViews.PortalPolicy view(PolicySummary policy, String language, Map<String, String> names) {
        Optional<Attestation> attestation = attestations.forCustomerPolicy(policy.id());
        return new PortalViews.PortalPolicy(policy.id(), policy.number(),
                productName(policy.productCode(), policy.versionNumber(), language, names),
                policy.effectiveStatus(policies.today()).name(), policy.partyName(),
                attestation.map(Attestation::plate).orElse(null), policy.startsAt(), policy.endsOn(),
                PortalViews.amount(policy.total()), policy.currency(),
                attestation.map(found -> new PortalViews.AttestationRef(found.number(),
                        attestations.statusNow(found).name())).orElse(null),
                Map.of("self", new Link(PortalViews.policy(policy.id()))));
    }

    /** Contrat complet du client ; 404 pour un contrat inconnu ou d'un autre client. */
    PortalViews.PortalPolicyDetail policy(PortalSession session, UUID id, String language) {
        CustomerScope scope = scope(session);
        Policy policy = policies.findForCustomer(scope, id).orElseThrow(() -> unknown(id));
        Optional<Attestation> attestation = policies.attestationForCustomer(scope, id);
        return new PortalViews.PortalPolicyDetail(policy.id(), policy.number(),
                productName(policy.productCode(), policy.versionNumber(), language, new HashMap<>()), policy.plan(),
                policy.effectiveStatus(policies.today()).name(), policy.partyName(),
                attestation.map(Attestation::plate).orElse(null), policy.startsAt(), policy.term(),
                policy.termStartsOn(), policy.endsOn(), PortalViews.amount(policy.total()), policy.currency(),
                attestation.map(found -> new PortalViews.AttestationView(found.number(),
                        attestations.statusNow(found).name(), attestations.verificationUrl(found))).orElse(null),
                policies.documentsForCustomer(scope, id).stream()
                        .map(document -> PortalViews.DocumentView.of(policy.id(), document, language))
                        .toList(),
                invoices(scope, id),
                payments.confirmedForCustomer(policy.quoteId()).stream().map(PortalViews.PaymentView::of).toList());
    }

    private List<PortalViews.InvoiceView> invoices(CustomerScope scope, UUID id) {
        Map<UUID, InvoiceFollowUp> followUps = policies.invoiceFollowUpsForCustomer(scope, id);
        return policies.invoicesForCustomer(scope, id).stream()
                .map(invoice -> PortalViews.InvoiceView.of(invoice, policies.today(), followUps.get(invoice.id())))
                .toList();
    }

    /** Document d'un contrat du client, avec ses octets ; 404 pour un autre contrat ou un autre client. */
    PolicyDocument document(PortalSession session, UUID id, UUID documentId) {
        return policies.documentForCustomer(scope(session), id, documentId);
    }

    private String productName(String code, String version, String language, Map<String, String> names) {
        return names.computeIfAbsent(code + " " + version, ignored -> offers.productName(code, version)
                .map(text -> text.in(language))
                .orElse(code));
    }

    private static BusinessException unknown(UUID id) {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                "Aucun contrat " + id + " dans votre espace client.", "No policy " + id + " in your customer area."));
    }
}
