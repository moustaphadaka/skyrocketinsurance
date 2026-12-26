package com.skyrocket.core.docai.checks;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Bande de lecture automatique des documents de voyage (OACI 9303) : passeport TD3 (2 lignes de 44 caractères) et
 * carte TD1 (3 lignes de 30). Chiffres de contrôle à pondérations 7-3-1 ; une bande mal formée est refusée
 * ({@link IllegalArgumentException}), une bande bien formée dont un chiffre ne concorde pas est lue invalide.
 */
public final class Mrz {

    private static final Pattern CHARSET = Pattern.compile("[A-Z0-9<]+");
    private static final int[] WEIGHTS = {7, 3, 1};

    private Mrz() {
    }

    /** Chiffre de contrôle d'un champ : chiffres à leur valeur, lettres A=10 à Z=35, « < » à 0. */
    public static int checkDigit(String field) {
        int sum = 0;
        for (int i = 0; i < field.length(); i++) {
            sum += value(field.charAt(i)) * WEIGHTS[i % 3];
        }
        return sum % 10;
    }

    /** Lit une bande TD3 ou TD1. */
    public static MrzResult read(List<String> lines) {
        if (lines.stream().anyMatch(line -> line == null || !CHARSET.matcher(line).matches())) {
            throw new IllegalArgumentException("Bande de lecture automatique : caractères inattendus.");
        }
        if (lines.size() == 2 && lines.get(0).length() == 44 && lines.get(1).length() == 44) {
            return td3(lines.get(0), lines.get(1));
        }
        if (lines.size() == 3 && lines.stream().allMatch(line -> line.length() == 30)) {
            return td1(lines.get(0), lines.get(1), lines.get(2));
        }
        throw new IllegalArgumentException("Bande de lecture automatique : format TD3 (2 × 44) ou TD1 (3 × 30) attendu.");
    }

    private static MrzResult td3(String first, String second) {
        boolean valid = checks(second, 0, 9, 9)
                && checks(second, 13, 19, 19)
                && checks(second, 21, 27, 27)
                && checks(second, 28, 42, 42)
                && digit(second.charAt(43)) == checkDigit(second.substring(0, 10) + second.substring(13, 20)
                        + second.substring(21, 43));
        String[] names = names(first.substring(5));
        LocalDate birth = date(second.substring(13, 19), true);
        LocalDate expiry = date(second.substring(21, 27), false);
        return new MrzResult(valid && birth != null && expiry != null, field(second.substring(0, 9)), birth, expiry,
                names[0], names[1]);
    }

    private static MrzResult td1(String first, String second, String third) {
        boolean valid = checks(first, 5, 14, 14)
                && checks(second, 0, 6, 6)
                && checks(second, 8, 14, 14)
                && digit(second.charAt(29)) == checkDigit(first.substring(5, 30) + second.substring(0, 7)
                        + second.substring(8, 15) + second.substring(18, 29));
        String[] names = names(third);
        LocalDate birth = date(second.substring(0, 6), true);
        LocalDate expiry = date(second.substring(8, 14), false);
        return new MrzResult(valid && birth != null && expiry != null, field(first.substring(5, 14)), birth, expiry,
                names[0], names[1]);
    }

    /** Vrai si le chiffre en {@code check} contrôle {@code line[from, to)}. */
    private static boolean checks(String line, int from, int to, int check) {
        return digit(line.charAt(check)) == checkDigit(line.substring(from, to));
    }

    private static int digit(char c) {
        return c == '<' ? 0 : Character.isDigit(c) ? c - '0' : -1;
    }

    private static int value(char c) {
        if (c == '<') {
            return 0;
        }
        if (Character.isDigit(c)) {
            return c - '0';
        }
        return c - 'A' + 10;
    }

    private static String field(String raw) {
        return raw.replace("<", "").trim();
    }

    private static String[] names(String raw) {
        int separator = raw.indexOf("<<");
        String surname = separator < 0 ? raw : raw.substring(0, separator);
        String given = separator < 0 ? "" : raw.substring(separator + 2);
        return new String[] {spaced(surname), spaced(given)};
    }

    private static String spaced(String raw) {
        return raw.replace('<', ' ').trim().replaceAll(" +", " ");
    }

    /** Date AAMMJJ : naissance au siècle passé si l'année dépasse l'année courante, expiration au siècle courant. */
    private static LocalDate date(String yymmdd, boolean birth) {
        if (!yymmdd.chars().allMatch(Character::isDigit)) {
            return null;
        }
        int yy = Integer.parseInt(yymmdd.substring(0, 2));
        int currentYy = LocalDate.now(ZoneOffset.UTC).getYear() % 100;
        int year = birth && yy > currentYy ? 1900 + yy : 2000 + yy;
        try {
            return LocalDate.of(year, Integer.parseInt(yymmdd.substring(2, 4)), Integer.parseInt(yymmdd.substring(4, 6)));
        } catch (DateTimeException e) {
            return null;
        }
    }
}
