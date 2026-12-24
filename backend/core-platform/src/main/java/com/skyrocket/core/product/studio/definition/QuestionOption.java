package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;

/** Option d'une question {@code LIST} : valeur transmise (celle d'une variable liée) et libellé bilingue. */
public record QuestionOption(String value, LocalizedText label) {}
