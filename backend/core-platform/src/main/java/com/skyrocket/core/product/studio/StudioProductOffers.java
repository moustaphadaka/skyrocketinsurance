package com.skyrocket.core.product.studio;

import com.skyrocket.core.product.CommissionSchedule;
import com.skyrocket.core.product.CoverageTerm;
import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.SaleRequest;
import com.skyrocket.core.product.studio.definition.Coverage;
import com.skyrocket.core.product.studio.definition.Inclusion;
import com.skyrocket.core.product.studio.definition.PricingModel;
import com.skyrocket.core.product.studio.definition.PricingStep;
import com.skyrocket.core.product.studio.definition.PricingVariable;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.definition.Questionnaire;
import com.skyrocket.core.product.studio.definition.StepType;
import com.skyrocket.core.product.studio.pricing.Instalment;
import com.skyrocket.core.product.studio.pricing.PricingRequest;
import com.skyrocket.core.product.studio.pricing.PricingResult;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Vente des versions publiées ({@link ProductOffers}) : lecture de la définition et tarification de l'atelier. */
@Service
class StudioProductOffers implements ProductOffers {

    private final ProductStudioService studio;

    StudioProductOffers(ProductStudioService studio) {
        this.studio = studio;
    }

    @Override
    @Transactional(readOnly = true)
    public Offer offer(String code, String version) {
        return offer(studio.sellable(code, version));
    }

    @Override
    @Transactional(readOnly = true)
    public Offer reoffer(String code, String version) {
        return offer(studio.priceable(code, version));
    }

    @Override
    @Transactional(readOnly = true)
    public SalePrice price(String code, String version, SaleRequest request) {
        return price(studio.sellable(code, version), request);
    }

    @Override
    @Transactional(readOnly = true)
    public SalePrice reprice(String code, String version, SaleRequest request) {
        return price(studio.priceable(code, version), request);
    }

    @Override
    @Transactional(readOnly = true)
    public CommissionSchedule commissions(String code, String version) {
        return new CommissionSchedule(studio.priceable(code, version).definition().coverages().stream()
                .map(coverage -> {
                    Map<String, BigDecimal> rates = new LinkedHashMap<>();
                    coverage.commissions().forEach(rate -> rates.put(rate.channel().name(), rate.percent()));
                    return new CommissionSchedule.CoverageCommission(coverage.code(), coverage.taxCategory(), rates);
                })
                .toList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<CoverageTerm> coverageTerms(String code, String version) {
        return studio.priceable(code, version).definition().coverages().stream()
                .map(coverage -> new CoverageTerm(coverage.code(), coverage.name(), coverage.nature().name(),
                        coverage.limits().stream().map(CoverageTermFormats::limit).toList(),
                        coverage.deductibles().stream().map(CoverageTermFormats::deductible).toList()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public String renewalVersion(String code, String version) {
        return studio.renewalVersion(code, version);
    }

    private Offer offer(ProductStudioService.SaleVersion sale) {
        ProductDefinition definition = sale.definition();
        Map<String, Coverage> coverages =
                definition.coverages().stream().collect(Collectors.toMap(Coverage::code, Function.identity()));
        List<Offer.OfferPlan> plans = definition.plans().stream()
                .map(plan -> new Offer.OfferPlan(
                        plan.code(),
                        plan.name(),
                        plan.coverages().stream()
                                .filter(link -> coverages.containsKey(link.coverageCode()))
                                .map(link -> {
                                    Coverage coverage = coverages.get(link.coverageCode());
                                    return new Offer.OfferCoverage(
                                            coverage.code(),
                                            coverage.name(),
                                            link.inclusion() == Inclusion.INCLUDED,
                                            coverage.mandatoryByLaw());
                                })
                                .toList()))
                .toList();
        PricingModel pricing = definition.pricing();
        Set<String> adjustments = pricing == null
                ? Set.of()
                : pricing.coverages().stream()
                        .flatMap(coverage -> coverage.steps().stream())
                        .filter(step -> step.type() == StepType.ADJUSTMENT && step.variable() != null)
                        .map(PricingStep::variable)
                        .collect(Collectors.toSet());
        List<Offer.OfferVariable> variables = pricing == null
                ? List.of()
                : pricing.variables().stream()
                        .map(variable -> new Offer.OfferVariable(
                                variable.code(),
                                variable.label(),
                                variable.type().name(),
                                variable.values(),
                                variable.minimum(),
                                variable.maximum(),
                                adjustments.contains(variable.code())))
                        .toList();
        return new Offer(
                sale.row().code(),
                sale.row().productName(),
                sale.row().number(),
                sale.row().jurisdiction(),
                sale.row().currency().name(),
                plans,
                variables,
                pricing == null || pricing.term() == null ? null : pricing.term().variable(),
                pricing == null || pricing.instalments() == null ? null : pricing.instalments().variable(),
                questionnaire(definition),
                sale.fingerprint());
    }

    /** Questionnaire de l'offre : questions dans l'ordre d'affichage, bornes des variables liées reprises. */
    static Offer.OfferQuestionnaire questionnaire(ProductDefinition definition) {
        Questionnaire questionnaire = definition.questionnaire();
        if (questionnaire == null) {
            return null;
        }
        Map<String, PricingVariable> variables = definition.pricing() == null
                ? Map.of()
                : definition.pricing().variables().stream()
                        .collect(Collectors.toMap(PricingVariable::code, Function.identity(), (a, b) -> a));
        return new Offer.OfferQuestionnaire(
                questionnaire.steps().stream()
                        .map(step -> new Offer.OfferStep(step.code(), step.title(), step.purpose().name()))
                        .toList(),
                questionnaire.displayOrder().stream()
                        .map(question -> {
                            PricingVariable variable =
                                    question.variable() == null ? null : variables.get(question.variable());
                            boolean inherited = variable != null && question.type().numeric();
                            return new Offer.OfferQuestion(
                                    question.code(),
                                    question.step(),
                                    question.type().name(),
                                    question.label(),
                                    question.help(),
                                    question.required(),
                                    question.contractual(),
                                    question.variable(),
                                    question.options().stream()
                                            .map(option -> new Offer.OfferOption(option.value(), option.label()))
                                            .toList(),
                                    inherited ? variable.minimum() : question.minimum(),
                                    inherited ? variable.maximum() : question.maximum(),
                                    question.maxLength(),
                                    question.showIf().stream()
                                            .map(condition -> new Offer.OfferCondition(condition.question(),
                                                    condition.values(), condition.minimum(), condition.maximum()))
                                            .toList());
                        })
                        .toList());
    }

    private SalePrice price(ProductStudioService.SaleVersion sale, SaleRequest request) {
        PricingResult result = studio.sell(
                sale, new PricingRequest(request.plan(), request.options(), request.inputs(), request.effectiveDate()));
        if (result.invoice() == null) {
            throw new BusinessException(
                    ErrorCode.PRICING_FAILED,
                    LocalizedMessage.of(
                            "Aucun pack juridictionnel " + sale.row().jurisdiction() + " en " + sale.row().currency()
                                    + " n'est en vigueur au " + request.effectiveDate() + " : la prime TTC ne se calcule"
                                    + " pas.",
                            "No " + sale.row().jurisdiction() + " jurisdiction pack in " + sale.row().currency()
                                    + " is in force on " + request.effectiveDate() + ": the gross premium cannot be"
                                    + " computed."));
        }
        return new SalePrice(
                result.currency().name(),
                result.plan(),
                result.coverages().stream()
                        .map(coverage -> new SalePrice.SaleCoverage(coverage.coverage(), coverage.premium()))
                        .toList(),
                result.total(),
                new SalePrice.PackRef(
                        result.pack().jurisdiction(), result.pack().version(), result.pack().effectiveFrom()),
                new SalePrice.SaleInvoice(
                        result.invoice().netPremium(),
                        result.invoice().policyFee() == null ? BigDecimal.ZERO : result.invoice().policyFee(),
                        result.invoice().taxes().stream()
                                .map(tax -> new SalePrice.SaleTax(
                                        tax.code(), tax.label(), tax.rate(), tax.base(), tax.amount()))
                                .toList(),
                        result.invoice().rounding(),
                        result.invoice().total()),
                result.termMonths(),
                result.schedule().stream().map(StudioProductOffers::instalment).toList(),
                result.rules().stream()
                        .map(rule -> new SalePrice.SaleRule(
                                rule.code(), rule.effect().name(), rule.message(), rule.level()))
                        .toList());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<LocalizedText> productName(String code, String version) {
        return studio.versionRow(code, version).map(StudioRepository.VersionRow::productName);
    }

    private static SalePrice.SaleInstalment instalment(Instalment instalment) {
        return new SalePrice.SaleInstalment(
                instalment.number(),
                instalment.dueDate(),
                instalment.netPremium(),
                instalment.policyFee(),
                instalment.taxes(),
                instalment.rounding(),
                instalment.amount());
    }
}
