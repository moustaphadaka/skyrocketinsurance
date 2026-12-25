package com.skyrocket.core.docai.checks;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Rapprochement des noms (§7.5) : normalisation (majuscules, sans accents, apostrophes, tirets ni particules),
 * comparaison indépendante de l'ordre des mots, similarité de Jaro-Winkler et dictionnaire de variantes. Score :
 * moyenne, sur les mots du nom déclaré, de la meilleure similarité avec un mot distinct du nom lu (appariement glouton
 * des meilleures paires) ; un prénom supplémentaire sur la pièce ne pénalise pas. Concordance à partir de
 * {@value #MATCH}, cas ambigu à partir de {@value #AMBIGUOUS}.
 */
public final class NameMatcher {

    static final double MATCH = 0.92;
    static final double AMBIGUOUS = 0.80;

    private static final Set<String> PARTICLES = Set.of("DE", "DU", "DES", "LA", "LE", "DA", "DOS", "VAN", "VON");

    private final NameVariants variants;

    public NameMatcher(NameVariants variants) {
        this.variants = variants;
    }

    /** Forme normalisée d'un nom : mots en majuscules sans accents, séparés par une espace, particules retirées. */
    public static String normalize(String name) {
        if (name == null) {
            return "";
        }
        String folded = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT)
                .replaceAll("['’`ʼ]", "")
                .replaceAll("[^A-Z0-9]+", " ")
                .trim();
        if (folded.isEmpty()) {
            return "";
        }
        return String.join(" ", Arrays.stream(folded.split(" ")).filter(token -> !PARTICLES.contains(token)).toList());
    }

    /** Rapproche le nom déclaré du nom lu sur la pièce. */
    public NameMatch match(String declared, String extracted) {
        List<String> wanted = tokens(declared);
        List<String> found = tokens(extracted);
        if (wanted.isEmpty() || found.isEmpty()) {
            return new NameMatch(0, NameMatch.Outcome.MISMATCH);
        }
        record Pair(int wanted, int found, double similarity) {}
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < wanted.size(); i++) {
            for (int j = 0; j < found.size(); j++) {
                pairs.add(new Pair(i, j, jaroWinkler(wanted.get(i), found.get(j))));
            }
        }
        pairs.sort(Comparator.comparingDouble(Pair::similarity).reversed());
        boolean[] usedWanted = new boolean[wanted.size()];
        boolean[] usedFound = new boolean[found.size()];
        double total = 0;
        for (Pair pair : pairs) {
            if (!usedWanted[pair.wanted()] && !usedFound[pair.found()]) {
                usedWanted[pair.wanted()] = true;
                usedFound[pair.found()] = true;
                total += pair.similarity();
            }
        }
        double score = total / wanted.size();
        NameMatch.Outcome outcome = score >= MATCH ? NameMatch.Outcome.MATCH
                : score >= AMBIGUOUS ? NameMatch.Outcome.AMBIGUOUS : NameMatch.Outcome.MISMATCH;
        return new NameMatch(score, outcome);
    }

    private List<String> tokens(String name) {
        String normalized = normalize(name);
        if (normalized.isEmpty()) {
            return List.of();
        }
        return Arrays.stream(normalized.split(" ")).map(variants::canonical).toList();
    }

    /** Similarité de Jaro-Winkler (préfixe commun de 4 caractères au plus, facteur 0,1). */
    static double jaroWinkler(String a, String b) {
        if (a.equals(b)) {
            return 1.0;
        }
        int window = Math.max(0, Math.max(a.length(), b.length()) / 2 - 1);
        boolean[] matchedA = new boolean[a.length()];
        boolean[] matchedB = new boolean[b.length()];
        int matches = 0;
        for (int i = 0; i < a.length(); i++) {
            int from = Math.max(0, i - window);
            int to = Math.min(b.length() - 1, i + window);
            for (int j = from; j <= to; j++) {
                if (!matchedB[j] && a.charAt(i) == b.charAt(j)) {
                    matchedA[i] = true;
                    matchedB[j] = true;
                    matches++;
                    break;
                }
            }
        }
        if (matches == 0) {
            return 0;
        }
        int transpositions = 0;
        int k = 0;
        for (int i = 0; i < a.length(); i++) {
            if (matchedA[i]) {
                while (!matchedB[k]) {
                    k++;
                }
                if (a.charAt(i) != b.charAt(k)) {
                    transpositions++;
                }
                k++;
            }
        }
        double m = matches;
        double jaro = (m / a.length() + m / b.length() + (m - transpositions / 2.0) / m) / 3.0;
        int prefix = 0;
        while (prefix < Math.min(4, Math.min(a.length(), b.length())) && a.charAt(prefix) == b.charAt(prefix)) {
            prefix++;
        }
        return jaro + prefix * 0.1 * (1 - jaro);
    }
}
