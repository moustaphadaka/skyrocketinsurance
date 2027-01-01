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
    /** Variables saisies d'une version déclarée par ses variables. */
    private final Map<String, JsonNode> inputs;

    private BillingFixtures(UUID tenant, UUID party, String phone, QuoteService quotes, MemoryMessageBox box,
            Map<String, JsonNode> answers, Map<String, JsonNode> inputs) {
        this.tenant = tenant;
        this.party = party;
        this.phone = phone;
        this.quotes = quotes;
        this.box = box;
        this.answers = answers;
        this.inputs = inputs;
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
        return reachable(QuoteFixtures.tenant(), quotes, box, null, QuoteFixtures.tiersConakry());
    }

    /**
     * Locataire dont « Auto Particulier Guinée » porte la remise, la durée et le fractionnement (annuel, semestriel,
     * trimestriel, mensuel) et le barème de commission (RC 10 % agent général, 12 % courtier ; dommages 15 % et 18 %) ;
     * les devis sont de 12 mois, sans remise, au fractionnement donné ; comptes Orange Money et bancaire.
     */
    public static BillingFixtures withInstalments(QuoteService quotes, MemoryMessageBox box, String instalments) {
        return withTerm(quotes, box, 12, instalments);
    }

    /**
     * Comme {@link #withInstalments}, pour des devis de {@code months} mois (1 à 12) : un contrat de moins de 12 mois est
     * temporaire au renouvellement.
     */
    public static BillingFixtures withTerm(QuoteService quotes, MemoryMessageBox box, int months, String instalments) {
        UUID tenant = PublishedProducts.newTenant();
        PublishedProducts.auto(tenant, "PUBLISHED", Fixtures.withCommissions(Fixtures.autoParticulierWithTerm()));
        Map<String, JsonNode> inputs = new LinkedHashMap<>(QuoteFixtures.tiersConakry());
        inputs.put("remise", JsonNodeFactory.instance.numberNode(0));
        inputs.put("dureeMois", JsonNodeFactory.instance.numberNode(months));
        inputs.put("fractionnement", JsonNodeFactory.instance.stringNode(instalments));
        BillingFixtures fixtures = reachable(tenant, quotes, box, null, Map.copyOf(inputs));
        merchant(tenant);
        bank(tenant);
        return fixtures;
    }

    /**
     * Locataire dont « Auto Particulier Guinée » se déclare par son questionnaire, augmenté de la question facultative
     * {@code immatriculation} (texte, étape Véhicule) ; comptes Orange Money et bancaire. Les devis portent les réponses
     * complètes du questionnaire et, si {@code plate} n'est pas nul, cette immatriculation.
     */
    public static BillingFixtures withQuestionnaire(QuoteService quotes, MemoryMessageBox box, String plate) {
        return withQuestionnaire(quotes, box, plate, false);
    }

    /**
     * Comme {@link #withQuestionnaire(QuoteService, MemoryMessageBox, String)}, avec en plus, si {@code rules}, les
     * trois règles de souscription de {@link Fixtures#withRules} (aucune ne se déclenche sur les réponses des devis).
     */
    public static BillingFixtures withQuestionnaire(QuoteService quotes, MemoryMessageBox box, String plate,
            boolean rules) {
        UUID tenant = PublishedProducts.newTenant();
        PublishedProducts.auto(tenant, "PUBLISHED", questionnaireDefinition(rules));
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
        BillingFixtures fixtures = reachable(tenant, quotes, box, answers, null);
        merchant(tenant);
        bank(tenant);
        return fixtures;
    }

    /**
     * Définition d'« Auto Particulier Guinée » déclarée par son questionnaire, augmenté de la question facultative
     * {@code immatriculation} (texte, contractuelle), du barème de commission de {@link Fixtures#withCommissions} et, si
     * {@code rules}, des règles de {@link Fixtures#withRules}.
     */
    public static ObjectNode questionnaireDefinition(boolean rules) {
        ObjectNode definition = Fixtures.withCommissions(Fixtures.withQuestionnaire(Fixtures.autoParticulierWithPricing()));
        if (rules) {
            Fixtures.withRules(definition);
        }
        ObjectNode question = ((ArrayNode) definition.get("questionnaire").get("questions")).addObject()
                .put("code", "immatriculation").put("step", "VEHICULE").put("type", "TEXT")
                .put("required", false).put("contractual", true).put("maxLength", 20);
        question.putObject("label").put("fr", "Immatriculation").put("en", "Registration number");
        return definition;
    }

    private static BillingFixtures reachable(UUID tenant, QuoteService quotes, MemoryMessageBox box,
            Map<String, JsonNode> answers, Map<String, JsonNode> inputs) {
        UUID party = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
        String phone = "+22462" + String.valueOf(System.nanoTime()).substring(4, 11);
        QuoteFixtures.phone(tenant, party, phone, true, false);
        return new BillingFixtures(tenant, party, phone, quotes, box, answers, inputs);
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
                        inputs, effectiveDate)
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

    /**
     * Virement du total de la quittance (sujet {@code INVOICE}), enregistré tel quel : confirmé, de quoi lettrer une
     * échéance sans passer par la demande de paiement ; sinon en attente de validation, donc actif.
     */
    public PaymentRequest transferFor(PaymentService payments, Invoice invoice, boolean confirmed) {
        String reference = "PAI-" + java.util.stream.IntStream.range(0, 10)
                .mapToObj(i -> String.valueOf("0123456789ABCDEFGHJKMNPQRSTVWXYZ".charAt(
                        java.util.concurrent.ThreadLocalRandom.current().nextInt(32))))
                .collect(java.util.stream.Collectors.joining());
        UUID id;
        try (java.sql.Connection owner = OwnerDatabase.connect();
                java.sql.ResultSet rs = owner.createStatement().executeQuery(
                        """
                        insert into billing.payment_request (tenant_id, reference, subject_type, subject_id,
                          subject_label, method, provider, amount, currency, instalment, instalments,
                          merchant_holder_kind, merchant_holder_name, merchant_account_code, status, created_at,
                          created_by, confirmed_at, transaction_id, external_reference)
                        values ('%s', '%s', 'INVOICE', '%s', '%s', 'BANK_TRANSFER', 'bank', %s, '%s', %d, %d,
                          'DISTRIBUTOR', 'SkyRocket Insurance', 'GN-ECOBANK-0001-000123456789', '%s', now(),
                          'agent', %s, %s, 'VIR-%s')
                        returning id
                        """.formatted(tenant, reference, invoice.id(), invoice.number(),
                                invoice.total().toPlainString(), invoice.currency(), invoice.instalment(),
                                invoice.instalments(), confirmed ? "CONFIRMED" : "PENDING",
                                confirmed ? "now()" : "null",
                                confirmed ? "'VIR-" + reference.substring(4) + "'" : "null",
                                reference.substring(4)))) {
            rs.next();
            id = rs.getObject(1, UUID.class);
        } catch (java.sql.SQLException failure) {
            throw new IllegalStateException(failure);
        }
        return as(() -> payments.find(ADMIN, id));
    }

    /** Fait passer l'échéance de la demande. */
    static void expire(PaymentRequest request) {
        OwnerDatabase.execute("update billing.payment_request set expires_at = now() - interval '1 minute' where id = '"
                + request.id() + "'");
    }
}
