package com.skyrocket.core.billing;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.org.CommissionAcquisition;
import com.skyrocket.core.org.Intermediaries;
import com.skyrocket.core.org.Intermediary;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.JurisdictionPacks;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Commissions des intermédiaires (§5.8, ADR-0050). À l'émission, le contrat est rattaché à l'organisation du vendeur
 * si elle vend à la commission (agence, point de vente, agent général, courtier) ; chaque quittance a ensuite sa ligne,
 * au taux effectif du canal (barème de la version, plafonné par le pack du prix), acquise ou en attente d'encaissement
 * selon la règle de l'intermédiaire. Chaque création de lignes publie {@link CommissionComputed} et trace
 * {@code commission.computed} au journal du contrat.
 */
@Service
public class Commissions {

    static final String OBJECT_TYPE = "POLICY";

    private static final Actor SYSTEM = new Actor("system:billing", "system:billing", java.util.Set.of());

    private final CommissionRepository repository;
    private final Intermediaries intermediaries;
    private final ProductOffers offers;
    private final JurisdictionPacks packs;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final Clock clock = Clock.systemUTC();

    Commissions(CommissionRepository repository, Intermediaries intermediaries, ProductOffers offers,
            JurisdictionPacks packs, AuditTrail audit, ApplicationEventPublisher events) {
        this.repository = repository;
        this.intermediaries = intermediaries;
        this.offers = offers;
        this.packs = packs;
        this.audit = audit;
        this.events = events;
    }

    /** Taux, canal, règle et produit d'une création de lignes. */
    private record Basis(String channel, BigDecimal rate, CommissionAcquisition acquisition, String productCode) {}

    /**
     * Rattache l'objet à l'organisation du vendeur {@code seller}, dans la transaction de l'appelant, si elle vend à la
     * commission ; le rattachement ne change plus. Vide pour une vente du siège, d'une direction ou d'un vendeur sans
     * rattachement.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> assign(Actor actor, String subjectType, UUID subjectId, String seller) {
        TenantContext.require();
        Optional<String> intermediary = intermediaries.seller(seller).map(Intermediary::organization);
        intermediary.ifPresent(code -> repository.assign(subjectType, subjectId, code, clock.instant(),
                actor.username()));
        return intermediary;
    }

    /** Organisation intermédiaire à laquelle l'objet est rattaché ; vide pour une vente directe. */
    @Transactional(readOnly = true)
    public Optional<String> intermediary(UUID subjectId) {
        return repository.intermediary(subjectId);
    }

    /**
     * Lignes des quittances {@code invoices} de l'objet rattaché, dans la transaction de l'appelant. {@code terms} donne
     * le barème, le prix et la date de l'acte ; nul, le taux, le canal et la règle sont ceux de la dernière ligne de
     * l'objet. Aucune ligne pour un objet sans intermédiaire, un taux effectif nul ou une échéance déjà annulée. Une
     * quittance de remboursement donne une reprise négative acquise ; sinon la ligne est acquise sous la règle
     * {@code ISSUANCE} ou si la quittance est déjà payée, en attente d'encaissement sinon.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<CommissionLine> record(Actor actor, UUID subjectId, CommissionTermsOfSale terms, List<Invoice> invoices,
            Instant at) {
        TenantContext.require();
        Optional<String> intermediary = repository.intermediary(subjectId);
        if (intermediary.isEmpty() || invoices.isEmpty()) {
            return List.of();
        }
        Optional<Basis> basis = terms == null ? previous(subjectId) : basis(intermediary.get(), terms);
        if (basis.isEmpty() || basis.get().rate().signum() == 0) {
            return List.of();
        }
        LocalDate today = at.atZone(ZoneOffset.UTC).toLocalDate();
        List<CommissionLine> lines = new ArrayList<>();
        for (Invoice invoice : invoices) {
            if (invoice.kind() == InvoiceKind.PREMIUM && invoice.status() == InvoiceStatus.CANCELLED) {
                continue;
            }
            boolean refund = invoice.kind() == InvoiceKind.REFUND;
            BigDecimal base = refund ? invoice.netPremium().abs().negate() : invoice.netPremium();
            boolean acquired = refund || basis.get().acquisition() == CommissionAcquisition.ISSUANCE
                    || invoice.status() == InvoiceStatus.PAID;
            lines.add(repository.insert(new CommissionLine(null, invoice.subjectType(), subjectId,
                    invoice.subjectLabel(), invoice.id(), invoice.number(), intermediary.get(), basis.get().channel(),
                    basis.get().productCode(), base, basis.get().rate(),
                    CommissionRules.amount(base, basis.get().rate(), scale(invoice.currency())), invoice.currency(),
                    basis.get().acquisition(), acquired ? CommissionStatus.ACQUIRED : CommissionStatus.PENDING,
                    acquired ? today : null, null), at, actor.username()));
        }
        computed(actor, lines);
        return List.copyOf(lines);
    }

    /**
     * Acquiert, dans la transaction du lettrage, les lignes en attente de la quittance payée, à la date UTC du paiement
     * {@code at} ; publie {@link CommissionComputed} pour chacune et trace {@code commission.acquired}. Sans effet sur
     * une ligne déjà acquise ou annulée : un second appel ne change rien.
     *
     * @return les lignes acquises par cet appel
     */
    @Transactional(propagation = Propagation.MANDATORY)
    List<CommissionLine> paid(Invoice invoice, Instant at) {
        TenantContext.require();
        List<CommissionLine> acquired = repository.acquire(invoice.id(), at.atZone(ZoneOffset.UTC).toLocalDate());
        changed("commission.acquired", SYSTEM, invoice, acquired);
        return acquired;
    }

    /**
     * Suit, dans la transaction de l'annulation, une échéance annulée sans avoir été payée : ses lignes en attente sont
     * annulées ; ses lignes acquises à l'émission ont chacune leur reprise négative, acquise, qui renvoie à elles.
     *
     * @return les reprises créées
     */
    @Transactional(propagation = Propagation.MANDATORY)
    List<CommissionLine> cancelled(Invoice invoice, Actor actor, Instant at) {
        TenantContext.require();
        changed("commission.cancelled", actor, invoice, repository.cancelPending(invoice.id()));
        LocalDate today = at.atZone(ZoneOffset.UTC).toLocalDate();
        List<CommissionLine> reversals = new ArrayList<>();
        for (CommissionLine line : repository.forInvoice(invoice.id())) {
            if (line.status() != CommissionStatus.ACQUIRED || line.reverses() != null || line.amount().signum() <= 0
                    || repository.reversed(line.id())) {
                continue;
            }
            reversals.add(repository.insert(new CommissionLine(null, line.subjectType(), line.subjectId(),
                    line.subjectLabel(), line.invoiceId(), line.invoiceNumber(), line.intermediary(), line.channel(),
                    line.productCode(), line.base().negate(), line.rate(), line.amount().negate(), line.currency(),
                    line.acquisition(), CommissionStatus.ACQUIRED, today, line.id()), at, actor.username()));
        }
        computed(actor, reversals);
        return List.copyOf(reversals);
    }

    /** Lignes de l'objet, dans l'ordre de création. */
    @Transactional(readOnly = true)
    public List<CommissionLine> forSubject(UUID subjectId) {
        return repository.forSubject(subjectId);
    }

    /**
     * Lignes de l'objet visibles de l'acteur, dans l'ordre de création : toutes pour l'administrateur, celles de son
     * organisation pour un agent ou un courtier, aucune sans organisation.
     */
    @Transactional(readOnly = true)
    public List<CommissionLine> forSubject(Actor actor, UUID subjectId) {
        List<CommissionLine> lines = repository.forSubject(subjectId);
        if (actor.has("TENANT_ADMIN")) {
            return lines;
        }
        return intermediaries.organizationOf(actor.username())
                .map(own -> lines.stream().filter(line -> line.intermediary().equals(own)).toList())
                .orElse(List.of());
    }

    /** Noms des organisations intermédiaires des lignes, par code ; sans nom pour une organisation qui ne l'est plus. */
    @Transactional(readOnly = true)
    public Map<String, String> names(List<CommissionLine> lines) {
        Map<String, String> names = new LinkedHashMap<>();
        for (CommissionLine line : lines) {
            if (!names.containsKey(line.intermediary())) {
                names.put(line.intermediary(), intermediaries.organization(line.intermediary())
                        .map(Intermediary::name).orElse(line.intermediary()));
            }
        }
        return names;
    }

    private Optional<Basis> basis(String intermediary, CommissionTermsOfSale terms) {
        return intermediaries.organization(intermediary).map(organization -> {
            String channel = organization.kind().name();
            BigDecimal rate = CommissionRules.effectiveRate(terms.price().coverages(),
                    offers.commissions(terms.productCode(), terms.productVersion()), channel, caps(terms.price()));
            return new Basis(channel, rate, intermediaries.acquisition(intermediary, terms.on()), terms.productCode());
        });
    }

    private Optional<Basis> previous(UUID subjectId) {
        List<CommissionLine> lines = repository.forSubject(subjectId);
        if (lines.isEmpty()) {
            return Optional.empty();
        }
        CommissionLine last = lines.getLast();
        return Optional.of(new Basis(last.channel(), last.rate(), last.acquisition(), last.productCode()));
    }

    /** Plafonds du pack du prix par catégorie fiscale ; aucun sans pack ou pour un pack inconnu. */
    private Function<String, Optional<BigDecimal>> caps(SalePrice price) {
        if (price.pack() == null) {
            return category -> Optional.empty();
        }
        Optional<JurisdictionPack> pack = packs.find(price.pack().jurisdiction(), price.pack().version());
        return category -> pack.flatMap(found -> found.commissionCap(category));
    }

    /** Événement par ligne qui change d'état et entrée {@code action} au journal du contrat. */
    private void changed(String action, Actor actor, Invoice invoice, List<CommissionLine> lines) {
        if (lines.isEmpty()) {
            return;
        }
        for (CommissionLine line : lines) {
            events.publishEvent(new CommissionComputed(line.id(), line.subjectId(), line.subjectLabel(),
                    line.intermediary(), line.amount(), line.currency(), line.status()));
        }
        CommissionLine first = lines.getFirst();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("intermediary", first.intermediary());
        details.put("invoice", invoice.number());
        details.put("lines", lines.size());
        details.put("total", lines.stream().map(CommissionLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add)
                .toPlainString());
        details.put("currency", first.currency());
        audit.record(new AuditRecord(action, OBJECT_TYPE, first.subjectId(), first.subjectLabel(), actor, details));
    }

    /** Événement par ligne et entrée {@code commission.computed} au journal du contrat. */
    private void computed(Actor actor, List<CommissionLine> lines) {
        if (lines.isEmpty()) {
            return;
        }
        CommissionLine first = lines.getFirst();
        for (CommissionLine line : lines) {
            events.publishEvent(new CommissionComputed(line.id(), line.subjectId(), line.subjectLabel(),
                    line.intermediary(), line.amount(), line.currency(), line.status()));
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("intermediary", first.intermediary());
        details.put("channel", first.channel());
        details.put("rate", first.rate().toPlainString());
        details.put("acquisition", first.acquisition().name());
        details.put("lines", lines.size());
        details.put("invoices", lines.stream().map(CommissionLine::invoiceNumber).toList());
        details.put("total", lines.stream().map(CommissionLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add)
                .toPlainString());
        details.put("currency", first.currency());
        audit.record(new AuditRecord("commission.computed", OBJECT_TYPE, first.subjectId(), first.subjectLabel(), actor,
                details));
    }

    /** Précision de la devise (GNF, XOF : 0 décimale) ; 2 pour une devise inconnue. */
    static int scale(String currency) {
        try {
            int digits = Currency.getInstance(currency).getDefaultFractionDigits();
            return digits < 0 ? 2 : digits;
        } catch (IllegalArgumentException unknown) {
            return 2;
        }
    }
}
