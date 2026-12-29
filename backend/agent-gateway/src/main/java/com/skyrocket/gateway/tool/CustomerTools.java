package com.skyrocket.gateway.tool;

import com.skyrocket.gateway.core.CoreClient;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Outils clients : retrouver un client avant tout devis, le créer s'il n'existe pas, avec son consentement. */
@Configuration(proxyBeanMethods = false)
public class CustomerTools {

    static final String PARTIES = "/api/v1/parties";

    private final CoreClient core;
    private final ObjectMapper json;

    public CustomerTools(CoreClient core, ObjectMapper json) {
        this.core = core;
        this.json = json;
    }

    @Bean
    List<SyncToolSpecification> customerToolSpecifications() {
        Map<String, Object> create = new LinkedHashMap<>();
        create.put("kind", Schemas.enumeration("Personne (par défaut) ou organisation.", List.of("PERSON", "ORGANIZATION")));
        create.put("firstName", Schemas.string("Prénom, pour une personne."));
        create.put("lastName", Schemas.string("Nom de famille, pour une personne."));
        create.put("birthDate", Schemas.date("Date de naissance AAAA-MM-JJ, facultative."));
        create.put("gender", Schemas.enumeration("Sexe, facultatif.", List.of("F", "M")));
        create.put("legalName", Schemas.string("Raison sociale, pour une organisation."));
        create.put("legalForm", Schemas.string("Forme juridique (SARL, SA…), facultative."));
        create.put("phone", Schemas.string("Téléphone principal, par exemple +224622123456."));
        create.put("whatsapp", Schemas.bool("Vrai si le téléphone principal reçoit WhatsApp."));
        create.put("email", Schemas.string("Adresse électronique, facultative."));
        create.put("divisionCode", Schemas.string("Code de la division administrative (GN-C pour Conakry…), facultatif."));
        create.put("addressLine", Schemas.string("Adresse en une ligne (quartier, repère), facultative."));
        create.put("identifierType", Schemas.enumeration("Type de pièce d'identité, facultatif.",
                List.of("NATIONAL_ID", "PASSPORT", "DRIVING_LICENCE", "RCCM", "TAX_ID")));
        create.put("identifierCountry", Schemas.string("Pays de la pièce (GN, SN, CI…)."));
        create.put("identifierValue", Schemas.string("Numéro de la pièce."));
        create.put("preferredLanguage", Schemas.enumeration("Langue des messages au client.", List.of("fr", "en")));
        create.put("preferredChannel", Schemas.enumeration("Canal des messages au client.", List.of("WHATSAPP", "SMS")));
        create.put("dataProcessingConsent", Schemas.bool("Vrai seulement si le client a accepté le traitement de ses"
                + " données pour son assurance ; sans cet accord, le client n'est pas créé."));
        create.put("marketingConsent", Schemas.bool("Accord du client pour recevoir des offres commerciales, facultatif."));
        create.put("acknowledgedDuplicates", Schemas.strings("Identifiants de clients signalés comme doublons possibles,"
                + " vérifiés avec l'utilisateur et reconnus comme des personnes distinctes."));
        create.put("idempotencyKey", Schemas.idempotencyKey());
        return List.of(
                ToolSpec.read(
                                "find_customer",
                                "Retrouver un client",
                                "Cherche un client existant par nom, téléphone ou numéro de pièce, avec un score de"
                                        + " correspondance. À appeler avant de créer un client, pour éviter les doublons.",
                                Schemas.object(
                                        Map.of(
                                                "query", Schemas.string("Nom, téléphone (« 622 12 34 56 ») ou numéro de"
                                                        + " pièce ; 2 caractères au moins."),
                                                "kind", Schemas.enumeration("Limiter aux personnes ou aux organisations.",
                                                        List.of("PERSON", "ORGANIZATION"))),
                                        List.of("query")),
                                "searchParties")
                        .toSpecification(this::find),
                ToolSpec.low(
                                "create_customer",
                                "Créer un client",
                                "Crée la fiche d'un client qui n'existe pas encore (vérifiez d'abord avec find_customer)."
                                        + " Exige l'accord du client pour le traitement de ses données. Ne crée aucune"
                                        + " obligation pour le client. Un doublon possible est refusé avec les clients"
                                        + " qui ressemblent : vérifiez avec l'utilisateur avant de les reconnaître"
                                        + " distincts.",
                                Schemas.object(create, List.of("phone", "dataProcessingConsent")),
                                "createParty",
                                true)
                        .toSpecification(this::create));
    }

    McpSchema.CallToolResult find(CallContext call, Map<String, Object> arguments) {
        ObjectNode search = json.createObjectNode();
        search.put("text", Arguments.requiredString(arguments, "query"));
        String kind = Arguments.optionalString(arguments, "kind");
        if (kind != null) {
            search.put("kind", kind);
        }
        JsonNode found = core.post(call, PARTIES + "/search", search, UUID.randomUUID().toString()).body();
        ArrayNode customers = json.createArrayNode();
        List<String> names = new ArrayList<>();
        for (JsonNode item : found.path("items")) {
            ObjectNode customer = customers.addObject();
            for (String field : List.of("id", "kind", "displayName", "primaryPhone", "birthDate", "kycLevel")) {
                if (item.hasNonNull(field)) {
                    customer.set(field, item.get(field));
                }
            }
            customer.set("score", item.path("score"));
            customer.set("matchedOn", item.path("matchedOn"));
            List<String> facts = new ArrayList<>();
            if (item.hasNonNull("primaryPhone")) {
                facts.add(item.get("primaryPhone").asString());
            }
            if (item.hasNonNull("birthDate")) {
                facts.add("né(e) le " + item.get("birthDate").asString());
            }
            facts.add("id " + item.path("id").asString());
            names.add(item.path("displayName").asString() + " (" + String.join(" ; ", facts) + ")");
        }
        ObjectNode data = json.createObjectNode();
        data.set("customers", customers);
        String summary = names.isEmpty()
                ? "Aucun client trouvé pour « " + search.get("text").asString() + " »."
                : names.size() + (names.size() == 1 ? " client trouvé : " : " clients trouvés : ")
                        + String.join(", ", names) + ".";
        return ToolResults.success(summary, data);
    }

    McpSchema.CallToolResult create(CallContext call, Map<String, Object> arguments) {
        if (!Boolean.TRUE.equals(Arguments.optionalBoolean(arguments, "dataProcessingConsent"))) {
            return ToolResults.invalid("sans le consentement du client au traitement de ses données, il n'est pas créé."
                    + " Demandez-lui son accord, puis relancez avec dataProcessingConsent à vrai.");
        }
        String kind = Arguments.optionalString(arguments, "kind");
        ObjectNode party = json.createObjectNode();
        party.put("kind", kind == null ? "PERSON" : kind);
        if ("ORGANIZATION".equals(party.get("kind").asString())) {
            ObjectNode organization = party.putObject("organization");
            putIfPresent(organization, "legalName", Arguments.optionalString(arguments, "legalName"));
            putIfPresent(organization, "legalForm", Arguments.optionalString(arguments, "legalForm"));
        } else {
            ObjectNode person = party.putObject("person");
            putIfPresent(person, "firstName", Arguments.optionalString(arguments, "firstName"));
            putIfPresent(person, "lastName", Arguments.optionalString(arguments, "lastName"));
            putIfPresent(person, "birthDate", Arguments.optionalString(arguments, "birthDate"));
            putIfPresent(person, "gender", Arguments.optionalString(arguments, "gender"));
        }
        ArrayNode contacts = party.putArray("contacts");
        ObjectNode phone = contacts.addObject();
        phone.put("kind", "PHONE");
        phone.put("value", Arguments.requiredString(arguments, "phone"));
        phone.put("primary", true);
        if (Boolean.TRUE.equals(Arguments.optionalBoolean(arguments, "whatsapp"))) {
            phone.put("whatsapp", true);
        }
        String email = Arguments.optionalString(arguments, "email");
        if (email != null) {
            ObjectNode mail = contacts.addObject();
            mail.put("kind", "EMAIL");
            mail.put("value", email);
        }
        String division = Arguments.optionalString(arguments, "divisionCode");
        String line = Arguments.optionalString(arguments, "addressLine");
        if (division != null || line != null) {
            ObjectNode address = party.putObject("address");
            putIfPresent(address, "divisionCode", division);
            putIfPresent(address, "line", line);
        }
        String identifier = Arguments.optionalString(arguments, "identifierValue");
        if (identifier != null) {
            ObjectNode document = party.putArray("identifiers").addObject();
            putIfPresent(document, "type", Arguments.optionalString(arguments, "identifierType"));
            putIfPresent(document, "country", Arguments.optionalString(arguments, "identifierCountry"));
            document.put("value", identifier);
        }
        putIfPresent(party, "preferredLanguage", Arguments.optionalString(arguments, "preferredLanguage"));
        putIfPresent(party, "preferredChannel", Arguments.optionalString(arguments, "preferredChannel"));
        ArrayNode consents = party.putArray("consents");
        consent(consents, "DATA_PROCESSING", true);
        Boolean marketing = Arguments.optionalBoolean(arguments, "marketingConsent");
        if (marketing != null) {
            consent(consents, "MARKETING", marketing);
        }
        List<String> acknowledged = Arguments.optionalStrings(arguments, "acknowledgedDuplicates");
        if (acknowledged != null) {
            ArrayNode list = party.putArray("acknowledgedDuplicates");
            acknowledged.forEach(list::add);
        }
        JsonNode created = core.post(call, PARTIES, party, Arguments.idempotencyKey(arguments)).body();
        ObjectNode data = ((ObjectNode) created.deepCopy());
        data.remove("_links");
        return ToolResults.success(
                "Client créé : %s (id %s).".formatted(created.path("displayName").asString(), created.path("id").asString()),
                data);
    }

    private static void consent(ArrayNode consents, String purpose, boolean granted) {
        ObjectNode consent = consents.addObject();
        consent.put("purpose", purpose);
        consent.put("granted", granted);
        // Recueilli par l'intermédiaire qui assiste le client (l'agent agit pour l'utilisateur connecté).
        consent.put("channel", "ASSISTED");
    }

    private static void putIfPresent(ObjectNode node, String field, String value) {
        if (value != null) {
            node.put(field, value);
        }
    }
}
