package com.skyrocket.core.billing;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.docai.DocaiFixtures;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.product.studio.Fixtures;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.quote.ClientContext;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteInput;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.OwnerDatabase;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Locataire avec un compte marchand Orange Money (et un compte bancaire), un client joignable, des devis prêts. Public :
 * le contrat (module policy) s'émet depuis ces devis payés.
 */
public final class BillingFixtures {

    public static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    public static final Actor BROKER = new Actor("sub-courtier", "courtier", Set.of("BROKER"));
    public static final Actor ADMIN = new Actor("sub-adm", "adm", Set.of("TENANT_ADMIN"));
    public static final Actor ADMIN2 = new Actor("sub-adm2", "adm2", Set.of("TENANT_ADMIN"));
    public static final LongConsumer ANY = version -> {};
    static final ClientContext CONTEXT = new ClientContext("203.0.113.9", "Mozilla/5.0");
    static final Pattern CODE = Pattern.compile("\\b(\\d{6})\\b");

    public final UUID tenant;
    public final UUID party;
    public final String phone;
    private final QuoteService quotes;
    private final MemoryMessageBox box;
    /** Réponses du questionnaire ; nul pour une version déclarée par ses variables. */
    private final Map<String, JsonNode> answers;

    private BillingFixtures(UUID tenant, UUID party, String phone, QuoteService quotes, MemoryMessageBox box,
            Map<String, JsonNode> answers) {
        this.tenant = tenant;
        this.party = party;
        this.phone = phone;
        this.quotes = quotes;
        this.box = box;
        this.answers = answers;
    }

    /** Locataire avec le compte marchand Orange Money du distributeur et Mamadou Diallo, téléphone principal. */
    public static BillingFixtures withMerchant(QuoteService quotes, MemoryMessageBox box) {
        BillingFixtures fixtures = withoutMerchant(quotes, box);
        merchant(fixtures.tenant);
        return fixtures;
    }

    /** Locataire avec le compte Orange Money et le compte bancaire du distributeur (espèces, virement, chèque). */
    public static BillingFixtures withBank(QuoteService quotes, MemoryMessageBox box) {
        BillingFixtures fixtures = withMerchant(quotes, box);
        bank(fixtures.tenant);
        return fixtures;
    }

    /** Locataire sans compte marchand. */
    static BillingFixtures withoutMerchant(QuoteService quotes, MemoryMessageBox box) {
        return reachable(QuoteFixtures.tenant(), quotes, box, null);
    }

    /**
     * Locataire dont « Auto Particulier Guinée » se déclare par son questionnaire, augmenté de la question facultative
     * {@code immatriculation} (texte, étape Véhicule) ; comptes Orange Money et bancaire. Les devis portent les réponses
     * complètes du questionnaire et, si {@code plate} n'est pas nul, cette immatriculation.
     */
    public static BillingFixtures withQuestionnaire(QuoteService quotes, MemoryMessageBox box, String plate) {
        UUID tenant = PublishedProducts.newTenant();
        ObjectNode definition = Fixtures.withQuestionnaire(Fixtures.autoParticulierWithPricing());
        ObjectNode question = ((ArrayNode) definition.get("questionnaire").get("questions")).addObject()
                .put("code", "immatriculation").put("step", "VEHICULE").put("type", "TEXT")
                .put("required", false).put("contractual", true).put("maxLength", 20);
        question.putObject("label").put("fr", "Immatriculation").put("en", "Registration number");
        PublishedProducts.auto(tenant, "PUBLISHED", definition);
        Map<String, JsonNode> answers = new LinkedHashMap<>();
        answers.put("usage", JsonNodeFactory.instance.stringNode("PRIVE"));
        answers.put("puissanceFiscale", JsonNodeFactory.instance.numberNode(7));
        answers.put("energie", JsonNodeFactory.instance.stringNode("ESSENCE"));
        answers.put("valeurVenale", JsonNodeFactory.instance.numberNode(5000000));
        answers.put("antivol", JsonNodeFactory.instance.booleanNode(false));
        answers.put("zone", JsonNodeFactory.instance.stringNode("CONAKRY"));
        answers.put("transportRemunere", JsonNodeFactory.instance.booleanNode(false));
        if (plate != null) {
            answers.put("immatriculation", JsonNodeFactory.instance.stringNode(plate));
        }
        BillingFixtures fixtures = reachable(tenant, quotes, box, answers);
        merchant(tenant);
        bank(tenant);
        return fixtures;
    }

    private static BillingFixtures reachable(UUID tenant, QuoteService quotes, MemoryMessageBox box,
            Map<String, JsonNode> answers) {
        UUID party = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
        String phone = "+22462" + String.valueOf(System.nanoTime()).substring(4, 11);
        QuoteFixtures.phone(tenant, party, phone, true, false);
        return new BillingFixtures(tenant, party, phone, quotes, box, answers);
    }

    static void merchant(UUID tenant) {
        OwnerDatabase.execute(
                """
                insert into billing.merchant_account (tenant_id, method, holder_kind, holder_name, account_code)
                values ('%s', 'ORANGE_MONEY', 'DISTRIBUTOR', 'SkyRocket Insurance', 'OM-MERCHANT-TEST-01')
                """.formatted(tenant));
    }

    static void bank(UUID tenant) {
        OwnerDatabase.execute(
                """
                insert into billing.merchant_account (tenant_id, method, holder_kind, holder_name, account_code)
                values ('%s', 'BANK', 'DISTRIBUTOR', 'SkyRocket Insurance', 'GN-ECOBANK-0001-000123456789')
                """.formatted(tenant));
    }

    public <T> T as(java.util.function.Supplier<T> work) {
        return callAs(tenant, work);
    }

    /** Devis établi, émis et accepté par code par l'agent, avec effet dans 10 jours. */
    public Quote accepted() {
        return accepted(LocalDate.now(ZoneOffset.UTC).plusDays(10));
    }

    /** Devis établi, émis et accepté par code par l'agent, avec effet à la date donnée. */
    public Quote accepted(LocalDate effectiveDate) {
        QuoteInput input = answers == null
                ? new QuoteInput(party, PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION, "TIERS", List.of(),
                        QuoteFixtures.tiersConakry(), effectiveDate)
                : new QuoteInput(party, PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION, "TIERS", List.of(),
                        Map.of(), answers, effectiveDate);
        Quote created = as(() -> quotes.create(AGENT, input));
        as(() -> quotes.price(AGENT, created.id(), ANY));
        Quote issued = as(() -> quotes.issue(AGENT, created.id(), ANY));
        as(() -> quotes.requestAcceptance(AGENT, issued.id(), MessageChannel.SMS, CONTEXT, ANY));
        Matcher matcher = CODE.matcher(box.to(phone).getFirst().text());
        assertThat(matcher.find()).isTrue();
        return as(() -> quotes.accept(AGENT, issued.id(), matcher.group(1), CONTEXT, ANY));
    }

    /** Devis accepté puis prêt à émettre par le contrôle final de l'agent. */
    public Quote ready() {
        return ready(LocalDate.now(ZoneOffset.UTC).plusDays(10));
    }

    /** Devis accepté avec effet à la date donnée, puis prêt à émettre, ses pièces obligatoires validées. */
    public Quote ready(LocalDate effectiveDate) {
        Quote accepted = accepted(effectiveDate);
        Quote ready = as(() -> quotes.finalCheck(AGENT, accepted.id(), ANY));
        DocaiFixtures.validateAll(tenant, ready);
        return ready;
    }

    /** Fait passer l'échéance de la demande. */
    static void expire(PaymentRequest request) {
        OwnerDatabase.execute("update billing.payment_request set expires_at = now() - interval '1 minute' where id = '"
                + request.id() + "'");
    }
}
