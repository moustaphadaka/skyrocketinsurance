package com.skyrocket.core.product.studio.lifecycle;

import com.skyrocket.core.common.web.HalFormsTemplate;
import com.skyrocket.core.common.web.HalFormsTemplate.Property;
import com.skyrocket.core.org.AdminValidation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Gabarits HAL-FORMS des actions permises (§9.3) : l'écran et les agents IA n'affichent ou n'appellent
 * que ce que le serveur propose, avec les champs à fournir.
 */
public final class ActionTemplates {

    static final int MAX_TEXT = 2000;

    private static final Property REQUIRED_COMMENT = new Property("comment", true, "textarea", MAX_TEXT);
    private static final Property OPTIONAL_COMMENT = new Property("comment", false, "textarea", MAX_TEXT);
    private static final Property REASON = new Property("reason", true, "textarea", MAX_TEXT);
    /** Motif et code de l'administrateur qui agit au nom du valideur attendu (ADR-0049). */
    private static final Property ON_BEHALF = new Property("onBehalf", true, "object", null);

    private record Form(LocalizedMessage title, List<Property> properties) {}

    private static final Map<StudioAction, Form> FORMS = new EnumMap<>(Map.ofEntries(
            Map.entry(
                    StudioAction.UPDATE_DEFINITION,
                    new Form(
                            LocalizedMessage.of("Modifier la définition", "Edit definition"),
                            List.of(new Property("definition", true, "object", null)))),
            Map.entry(
                    StudioAction.SUBMIT,
                    new Form(LocalizedMessage.of("Soumettre au juridique", "Submit for legal review"), List.of())),
            Map.entry(
                    StudioAction.REQUEST_LEGAL_CHANGES,
                    new Form(
                            LocalizedMessage.of("Demander des corrections", "Request changes"),
                            List.of(REQUIRED_COMMENT))),
            Map.entry(
                    StudioAction.APPROVE_LEGAL,
                    new Form(
                            LocalizedMessage.of("Donner le visa juridique", "Give legal approval"),
                            List.of(OPTIONAL_COMMENT))),
            Map.entry(StudioAction.REJECT, new Form(LocalizedMessage.of("Rejeter", "Reject"), List.of(REASON))),
            Map.entry(
                    StudioAction.APPROVE_CARRIER,
                    new Form(
                            LocalizedMessage.of("Donner le visa du porteur", "Give carrier approval"),
                            List.of(OPTIONAL_COMMENT))),
            Map.entry(
                    StudioAction.REQUEST_CARRIER_CHANGES,
                    new Form(
                            LocalizedMessage.of("Demander des corrections (porteur)", "Request changes (carrier)"),
                            List.of(REQUIRED_COMMENT))),
            Map.entry(
                    StudioAction.PUBLISH,
                    new Form(
                            LocalizedMessage.of("Publier", "Publish"),
                            List.of(new Property("commercialStart", true, "date", null)))),
            Map.entry(StudioAction.SUSPEND, new Form(LocalizedMessage.of("Suspendre", "Suspend"), List.of(REASON))),
            Map.entry(StudioAction.REACTIVATE, new Form(LocalizedMessage.of("Réactiver", "Reactivate"), List.of())),
            Map.entry(StudioAction.RETIRE, new Form(LocalizedMessage.of("Retirer", "Retire"), List.of(REASON)))));

    private ActionTemplates() {}

    /** Gabarits des seules actions permises, dans l'ordre des décisions, nommés comme les actions. */
    public static Map<String, HalFormsTemplate> forAllowed(
            List<Decision> decisions, String versionHref, String language) {
        return forAllowed(decisions, List.of(), versionHref, language);
    }

    /**
     * Gabarits des actions permises, puis ceux des recours permis à l'administrateur (ADR-0049) : nommés
     * {@code <action>OnBehalf}, même cible, mêmes champs et le champ {@code onBehalf}, titre « … au nom de la Direction
     * juridique… ».
     */
    public static Map<String, HalFormsTemplate> forAllowed(
            List<Decision> decisions, List<OnBehalfDecision> onBehalf, String versionHref, String language) {
        Map<String, HalFormsTemplate> templates = new LinkedHashMap<>();
        for (Decision decision : decisions) {
            if (!decision.allowed()) {
                continue;
            }
            StudioAction action = decision.action();
            Form form = FORMS.get(action);
            templates.put(
                    action.templateName(),
                    new HalFormsTemplate(
                            action.method(),
                            versionHref + "/" + action.relativePath(),
                            form.title().in(language),
                            form.properties()));
        }
        for (OnBehalfDecision decision : onBehalf) {
            if (!decision.allowed()) {
                continue;
            }
            StudioAction action = decision.action();
            Form form = FORMS.get(action);
            LocalizedMessage onBehalfOf = AdminValidation.onBehalfOf(decision.onBehalfOf());
            LocalizedMessage title = LocalizedMessage.of(
                    form.title().in("fr") + " " + onBehalfOf.in("fr") + "…",
                    form.title().in("en") + " " + onBehalfOf.in("en") + "…");
            List<Property> properties = new ArrayList<>(form.properties());
            properties.add(ON_BEHALF);
            templates.put(
                    action.templateName() + "OnBehalf",
                    new HalFormsTemplate(
                            action.method(),
                            versionHref + "/" + action.relativePath(),
                            title.in(language),
                            List.copyOf(properties)));
        }
        return templates;
    }
}
