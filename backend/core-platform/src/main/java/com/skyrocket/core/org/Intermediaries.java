package com.skyrocket.core.org;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Organisations intermédiaires du locataire courant (§3.2, §5.8) : l'organisation d'un vendeur et la règle
 * d'acquisition de ses commissions. Le siège et les directions vendent en direct, sans commission.
 */
@Service
public class Intermediaries {

    /** Natures qui vendent à la commission. */
    static final Set<OrganizationKind> COMMISSIONED = EnumSet.of(
            OrganizationKind.AGENCY, OrganizationKind.POINT_OF_SALE, OrganizationKind.GENERAL_AGENT,
            OrganizationKind.BROKER);

    private final OrgRepository org;
    private final DelegationRepository delegations;

    Intermediaries(OrgRepository org, DelegationRepository delegations) {
        this.org = org;
        this.delegations = delegations;
    }

    /** Organisation intermédiaire du vendeur ; vide s'il vend en direct (siège, direction) ou n'est rattaché à rien. */
    @Transactional(readOnly = true)
    public Optional<Intermediary> seller(String username) {
        return org.attachment(username).flatMap(this::organization);
    }

    /** Organisation intermédiaire de ce code ; vide si elle est inconnue ou vend en direct. */
    @Transactional(readOnly = true)
    public Optional<Intermediary> organization(String code) {
        return org.organization(code)
                .filter(organization -> COMMISSIONED.contains(organization.kind()))
                .map(organization -> new Intermediary(organization.code(), organization.name(), organization.kind()));
    }

    /** Code de l'organisation de rattachement de l'utilisateur, quelle que soit sa nature. */
    @Transactional(readOnly = true)
    public Optional<String> organizationOf(String username) {
        return org.attachment(username);
    }

    /** Règle d'acquisition de la délégation approuvée en vigueur à la date ; à l'encaissement à défaut. */
    @Transactional(readOnly = true)
    public CommissionAcquisition acquisition(String organization, LocalDate on) {
        return delegations.effective(HolderType.ORGANIZATION, organization, on)
                .map(Delegation::commission)
                .map(CommissionTerms::acquisition)
                .orElse(CommissionAcquisition.COLLECTION);
    }
}
