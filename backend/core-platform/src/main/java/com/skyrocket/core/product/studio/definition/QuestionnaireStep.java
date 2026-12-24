package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;

/** Étape du questionnaire : code, titre bilingue et nature. */
public record QuestionnaireStep(String code, LocalizedText title, StepPurpose purpose) {}
