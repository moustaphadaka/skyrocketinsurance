package com.skyrocket.core.product.studio;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Numéro de version de produit {@code MAJEUR.MINEUR} (§4.4), ordonné numériquement : 0.9 précède 0.10. */
public record VersionNumber(int major, int minor) implements Comparable<VersionNumber> {

    private static final Pattern FORMAT = Pattern.compile("^(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})$");

    public VersionNumber {
        if (major < 0 || minor < 0) {
            throw new IllegalArgumentException("Numéro de version négatif : " + major + "." + minor);
        }
    }

    /** @throws IllegalArgumentException si le texte n'est pas de la forme {@code MAJEUR.MINEUR} */
    public static VersionNumber parse(String text) {
        Matcher matcher = FORMAT.matcher(text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Numéro de version MAJEUR.MINEUR attendu : « " + text + " »");
        }
        return new VersionNumber(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)));
    }

    public VersionNumber nextMajor() {
        return new VersionNumber(major + 1, 0);
    }

    public VersionNumber nextMinor() {
        return new VersionNumber(major, minor + 1);
    }

    @Override
    public int compareTo(VersionNumber other) {
        return major != other.major ? Integer.compare(major, other.major) : Integer.compare(minor, other.minor);
    }

    @Override
    public String toString() {
        return major + "." + minor;
    }
}
