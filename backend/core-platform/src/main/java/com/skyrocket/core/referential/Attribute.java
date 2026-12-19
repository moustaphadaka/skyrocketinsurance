package com.skyrocket.core.referential;

/** Attribut déclaré par une liste : chaque élément peut (ou doit, si {@code required}) en porter une valeur. */
public record Attribute(String code, AttributeType type, Labels label, boolean required) {}
