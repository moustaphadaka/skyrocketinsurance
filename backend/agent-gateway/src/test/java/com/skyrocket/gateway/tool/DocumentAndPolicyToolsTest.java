package com.skyrocket.gateway.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.gateway.support.GatewayTest;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Pièces du dossier d'un devis, contrat émis et attestation, en lecture seule. */
class DocumentAndPolicyToolsTest extends GatewayTest {

    static final String QUOTE_ID = "0193f6d0-0000-7000-8000-00000000b001";
    static final String POLICY_ID = "0193f6d0-0000-7000-8000-00000000c001";

    static final String DOCUMENTS = """
            {"policy": {"code": "AUTO-GN", "version": "1"}, "complete": false,
             "requirements": [
               {"type": "IDENTITY", "label": "Pièce d'identité", "required": true,
                "piece": {"id": "0193f6d0-0000-7000-8000-00000000d001", "type": "IDENTITY", "label": "Pièce d'identité",
                          "status": "VALIDATED", "fileName": "cni.jpg", "mediaType": "image/jpeg", "size": 120000,
                          "uploadedAt": "2027-09-02T10:05:00Z", "uploadedBy": "agent", "decidedBy": "docai",
                          "checks": [{"code": "NAME", "outcome": "PASSED", "message": "Le nom correspond au client."}],
                          "fields": [{"name": "documentNumber", "value": "GN-123456789"}],
                          "version": 2, "_links": {"self": {"href": "/api/v1/documents/0193f6d0-0000-7000-8000-00000000d001"}}}},
               {"type": "VEHICLE_REGISTRATION", "label": "Carte grise", "required": true},
               {"type": "VEHICLE_PHOTO", "label": "Photo du véhicule", "required": false}]}""";

    static final String REJECTED = """
            {"policy": {"code": "AUTO-GN", "version": "1"}, "complete": false,
             "requirements": [
               {"type": "VEHICLE_REGISTRATION", "label": "Carte grise", "required": true,
                "piece": {"id": "0193f6d0-0000-7000-8000-00000000d002", "type": "VEHICLE_REGISTRATION", "label": "Carte grise",
                          "status": "REJECTED", "fileName": "carte.jpg", "mediaType": "image/jpeg", "size": 90000,
                          "uploadedAt": "2027-09-02T10:06:00Z", "uploadedBy": "agent", "decidedBy": "docai",
                          "instruction": "Reprenez la photo à plat, sans reflet.",
                          "checks": [{"code": "SHARPNESS", "outcome": "FAILED", "message": "Image floue."}],
                          "fields": [{"name": "owner", "value": "DIALLO Mamadou"}],
                          "version": 1, "_links": {"self": {"href": "/api/v1/documents/0193f6d0-0000-7000-8000-00000000d002"}}}}]}""";

    @Test
    void list_required_documents_dit_ce_qui_manque() {
        CORE.on("GET", "/api/v1/quotes/" + QUOTE_ID + "/documents", 200, DOCUMENTS);

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("list_required_documents", Map.of("quoteId", QUOTE_ID));
        }

        assertThat(summary(result))
                .contains("2 pièces exigées, 1 déposée (Pièce d'identité : Validée) ; il manque : Carte grise");
        assertThat(structured(result).path("missing").get(0).path("type").asString()).isEqualTo("VEHICLE_REGISTRATION");
        assertThat(structured(result).path("complete").asBoolean()).isFalse();
    }

    @Test
    void get_document_status_rend_la_consigne_sans_les_champs_lus() {
        CORE.on("GET", "/api/v1/quotes/" + QUOTE_ID + "/documents", 200, REJECTED);

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("get_document_status", Map.of("quoteId", QUOTE_ID, "type", "VEHICLE_REGISTRATION"));
        }

        assertThat(summary(result))
                .contains("Carte grise : Refusée")
                .contains("Reprenez la photo à plat, sans reflet.")
                .contains("Image floue.");
        assertThat(result.content().toString()).doesNotContain("DIALLO Mamadou");
        assertThat(structured(result).toString()).doesNotContain("DIALLO Mamadou");
    }

    @Test
    void get_policy_resume_le_contrat() {
        CORE.on("GET", "/api/v1/policies/" + POLICY_ID, 200, """
                {"id": "%s", "number": "POL-2027-000001", "status": "IN_FORCE",
                 "quote": {"id": "%s", "reference": "DEV-2027-000001 R1"},
                 "party": {"id": "0193f6d0-0000-7000-8000-00000000a001", "displayName": "Mamadou DIALLO"},
                 "product": {"code": "AUTO-PART-GN", "name": "Auto Particulier Guinée", "version": "0.1"},
                 "plan": "TIERS", "options": [], "inputs": {}, "startsAt": "2027-09-15T00:00:00Z", "endsOn": "2028-09-14",
                 "termMonths": 12, "total": {"amount": "1685000", "currency": "GNF"}, "premium": {},
                 "issuedAt": "2027-09-14T09:00:00Z", "issuedBy": "agent", "invoices": [],
                 "documents": [{"id": "0193f6d0-0000-7000-8000-00000000e001", "kind": "ATTESTATION",
                                "fileName": "attestation.pdf", "mediaType": "application/pdf", "size": 1000,
                                "sha256": "ab", "createdAt": "2027-09-14T09:00:00Z",
                                "_links": {"download": {"href": "/api/v1/documents/x/content"}}}],
                 "version": 1, "_links": {"self": {"href": "/api/v1/policies/%s"},
                 "quote": {"href": "/api/v1/quotes/%s"}, "party": {"href": "/api/v1/parties/x"}}}"""
                .formatted(POLICY_ID, QUOTE_ID, POLICY_ID, QUOTE_ID));

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("get_policy", Map.of("policyId", POLICY_ID));
        }

        assertThat(summary(result))
                .contains("POL-2027-000001")
                .contains("en vigueur")
                .contains("Mamadou DIALLO")
                .contains("1 685 000 GNF")
                .contains("attestation");
        assertThat(structured(result).path("premium").path("amount").asString()).isEqualTo("1685000");
    }

    @Test
    void get_attestation_rend_le_lien_de_verification() {
        CORE.on("GET", "/api/v1/policies/" + POLICY_ID + "/attestation", 200, """
                {"id": "0193f6d0-0000-7000-8000-00000000f001", "number": "ATT-2027-000001", "status": "VALID",
                 "policy": {"id": "%s", "number": "POL-2027-000001"}, "holder": "Mamadou DIALLO", "plate": "RC-1234-A",
                 "product": "Auto Particulier Guinée", "startsAt": "2027-09-15T00:00:00Z", "endsOn": "2028-09-14",
                 "insurer": "SkyRocket Assurances Guinée", "issuedAt": "2027-09-14T09:00:00Z", "issuedBy": "agent",
                 "verificationUrl": "https://verif.skyrocket.example/a/7Qx2", "version": 1,
                 "_links": {"self": {"href": "/api/v1/policies/%s/attestation"}, "policy": {"href": "/api/v1/policies/%s"},
                            "verification": {"href": "https://verif.skyrocket.example/a/7Qx2"}}}"""
                .formatted(POLICY_ID, POLICY_ID, POLICY_ID));

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("get_attestation", Map.of("policyId", POLICY_ID));
        }

        assertThat(summary(result))
                .contains("ATT-2027-000001")
                .contains("valide")
                .contains("RC-1234-A")
                .contains("https://verif.skyrocket.example/a/7Qx2");
        assertThat(structured(result).path("verificationUrl").asString())
                .isEqualTo("https://verif.skyrocket.example/a/7Qx2");
    }
}
