package com.skyrocket.core.docai.checks;

import com.skyrocket.core.docai.DocumentType;
import com.skyrocket.core.docai.policy.DocumentRule;
import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Contrôles déterministes d'une pièce lue (§7.3) : la lecture et le type sont toujours contrôlés (une pièce illisible
 * ou d'un autre type arrête les contrôles), les autres selon la règle de la politique, dans l'ordre de
 * {@link CheckCode}. Une donnée absente de la pièce ou illisible rend le contrôle incertain (un champ obligatoire absent
 * fait de plus échouer {@link CheckCode#REQUIRED_FIELDS}) ; une comparaison sans donnée déclarée au dossier n'a pas
 * lieu.
 */
public final class PieceChecks {

    private static final DateTimeFormatter SLASHED = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final Pattern DIGITS = Pattern.compile("\\d+");

    private final NameMatcher names;

    public PieceChecks(NameMatcher names) {
        this.names = names;
    }

    /** Qualité de l'image : côté long et netteté minimaux de la règle. */
    public List<CheckResult> quality(DocumentRule rule, int width, int height, double sharpness) {
        List<CheckResult> results = new ArrayList<>();
        if (rule.checks().containsKey(CheckCode.IMAGE_SIZE)) {
            results.add(Math.max(width, height) >= rule.minLongSide() ? CheckResult.passed(CheckCode.IMAGE_SIZE)
                    : CheckResult.failed(CheckCode.IMAGE_SIZE, Instructions.imageSize(width, height)));
        }
        if (rule.checks().containsKey(CheckCode.SHARPNESS)) {
            results.add(sharpness >= rule.minSharpness() ? CheckResult.passed(CheckCode.SHARPNESS)
                    : CheckResult.failed(CheckCode.SHARPNESS, Instructions.sharpness()));
        }
        return results;
    }

    /** Contrôles de la lecture contre la règle et le dossier. */
    public List<CheckResult> run(DocumentRule rule, Extraction x, DossierContext dossier) {
        List<CheckResult> results = new ArrayList<>();
        if (!x.readable()) {
            results.add(CheckResult.failed(CheckCode.READABLE, Instructions.readable()));
            return results;
        }
        results.add(CheckResult.passed(CheckCode.READABLE));
        if (x.detectedType() != rule.type()) {
            results.add(CheckResult.failed(CheckCode.DOCUMENT_TYPE, Instructions.documentType(rule.type())));
            return results;
        }
        results.add(CheckResult.passed(CheckCode.DOCUMENT_TYPE));
        for (CheckCode code : rule.checks().keySet()) {
            CheckResult result = switch (code) {
                case REQUIRED_FIELDS -> requiredFields(rule.type(), x);
                case CONFIDENCE -> confidence(rule, x);
                case NOT_EXPIRED -> notExpired(x, dossier);
                case ADULT -> adult(x, dossier);
                case MRZ -> mrz(x);
                case NAME -> name(x, dossier);
                case LICENCE_CATEGORY -> licenceCategory(rule, x);
                case PLATE -> plate(x, dossier);
                case VIN -> vin(x);
                case FISCAL_POWER -> fiscalPower(x, dossier);
                case OWNER -> owner(x, dossier);
                default -> null;
            };
            if (result != null) {
                results.add(result);
            }
        }
        return results;
    }

    private static CheckResult requiredFields(DocumentType type, Extraction x) {
        List<String> missing = type.requiredFields().stream().filter(name -> !x.field(name).present()).toList();
        return missing.isEmpty() ? CheckResult.passed(CheckCode.REQUIRED_FIELDS)
                : CheckResult.failed(CheckCode.REQUIRED_FIELDS, Instructions.requiredFields(missing));
    }

    private static CheckResult confidence(DocumentRule rule, Extraction x) {
        List<String> doubtful = rule.type().requiredFields().stream()
                .filter(name -> x.field(name).present() && x.field(name).confidence() < rule.minConfidence())
                .toList();
        return doubtful.isEmpty() ? CheckResult.passed(CheckCode.CONFIDENCE)
                : CheckResult.uncertain(CheckCode.CONFIDENCE, Instructions.confidence(doubtful));
    }

    private static CheckResult notExpired(Extraction x, DossierContext dossier) {
        ExtractedField expiry = x.field("expiryDate");
        if (!expiry.present()) {
            return missing(CheckCode.NOT_EXPIRED, "expiryDate");
        }
        LocalDate date = date(expiry.value());
        if (date == null) {
            return CheckResult.uncertain(CheckCode.NOT_EXPIRED, Instructions.confidence(List.of("expiryDate")));
        }
        return date.isBefore(dossier.referenceDate()) ? CheckResult.failed(CheckCode.NOT_EXPIRED,
                Instructions.expired(date)) : CheckResult.passed(CheckCode.NOT_EXPIRED);
    }

    private static CheckResult adult(Extraction x, DossierContext dossier) {
        ExtractedField birth = x.field("birthDate");
        if (!birth.present()) {
            return missing(CheckCode.ADULT, "birthDate");
        }
        LocalDate date = date(birth.value());
        if (date == null) {
            return CheckResult.uncertain(CheckCode.ADULT, Instructions.confidence(List.of("birthDate")));
        }
        return Period.between(date, dossier.referenceDate()).getYears() < 18
                ? CheckResult.failed(CheckCode.ADULT, Instructions.minor()) : CheckResult.passed(CheckCode.ADULT);
    }

    private static CheckResult mrz(Extraction x) {
        if (x.mrz().isEmpty()) {
            return CheckResult.passed(CheckCode.MRZ);
        }
        MrzResult mrz;
        try {
            mrz = Mrz.read(x.mrz().stream().map(line -> line.replace(" ", "").toUpperCase(Locale.ROOT)).toList());
        } catch (IllegalArgumentException e) {
            return CheckResult.uncertain(CheckCode.MRZ, Instructions.confidence(List.of("mrz")));
        }
        ExtractedField number = x.field("documentNumber");
        boolean sameNumber = !number.present()
                || compact(number.value()).equals(compact(mrz.documentNumber()));
        return mrz.valid() && sameNumber ? CheckResult.passed(CheckCode.MRZ)
                : CheckResult.failed(CheckCode.MRZ, Instructions.mrz());
    }

    private CheckResult name(Extraction x, DossierContext dossier) {
        String read = (value(x, "surname") + " " + value(x, "givenNames")).trim();
        if (read.isEmpty()) {
            return missing(CheckCode.NAME, "surname");
        }
        return switch (names.match(dossier.partyName(), read).outcome()) {
            case MATCH -> CheckResult.passed(CheckCode.NAME);
            case AMBIGUOUS -> CheckResult.uncertain(CheckCode.NAME,
                    Instructions.nameAmbiguous(read, dossier.partyName()));
            case MISMATCH -> CheckResult.failed(CheckCode.NAME, Instructions.nameMismatch(read, dossier.partyName()));
        };
    }

    private static CheckResult licenceCategory(DocumentRule rule, Extraction x) {
        ExtractedField categories = x.field("categories");
        if (!categories.present()) {
            return missing(CheckCode.LICENCE_CATEGORY, "categories");
        }
        Set<String> held = Arrays.stream(categories.value().toUpperCase(Locale.ROOT).split("[,;/\\s]+"))
                .filter(token -> !token.isBlank()).collect(Collectors.toSet());
        return held.contains(rule.licenceCategory().toUpperCase(Locale.ROOT))
                ? CheckResult.passed(CheckCode.LICENCE_CATEGORY)
                : CheckResult.failed(CheckCode.LICENCE_CATEGORY, Instructions.licenceCategory(rule.licenceCategory()));
    }

    private static CheckResult plate(Extraction x, DossierContext dossier) {
        ExtractedField plate = x.field("plate");
        if (dossier.declaredPlate() == null || dossier.declaredPlate().isBlank()) {
            return null;
        }
        if (!plate.present()) {
            return missing(CheckCode.PLATE, "plate");
        }
        return compact(plate.value()).equals(compact(dossier.declaredPlate())) ? CheckResult.passed(CheckCode.PLATE)
                : CheckResult.failed(CheckCode.PLATE, Instructions.plate(plate.value(), dossier.declaredPlate()));
    }

    private static CheckResult vin(Extraction x) {
        ExtractedField vin = x.field("vin");
        if (!vin.present()) {
            return missing(CheckCode.VIN, "vin");
        }
        return Vin.structureValid(vin.value()) ? CheckResult.passed(CheckCode.VIN)
                : CheckResult.failed(CheckCode.VIN, Instructions.vin(vin.value()));
    }

    private static CheckResult fiscalPower(Extraction x, DossierContext dossier) {
        ExtractedField power = x.field("fiscalPower");
        if (dossier.declaredFiscalPower() == null) {
            return null;
        }
        if (!power.present()) {
            return missing(CheckCode.FISCAL_POWER, "fiscalPower");
        }
        Matcher digits = DIGITS.matcher(power.value());
        if (!digits.find()) {
            return CheckResult.uncertain(CheckCode.FISCAL_POWER, Instructions.confidence(List.of("fiscalPower")));
        }
        int read = Integer.parseInt(digits.group());
        return read > dossier.declaredFiscalPower()
                ? CheckResult.failed(CheckCode.FISCAL_POWER, Instructions.fiscalPower(read, dossier.declaredFiscalPower()))
                : CheckResult.passed(CheckCode.FISCAL_POWER);
    }

    private CheckResult owner(Extraction x, DossierContext dossier) {
        ExtractedField owner = x.field("ownerName");
        if (!owner.present()) {
            return missing(CheckCode.OWNER, "ownerName");
        }
        return switch (names.match(dossier.partyName(), owner.value()).outcome()) {
            case MATCH -> CheckResult.passed(CheckCode.OWNER);
            case AMBIGUOUS -> CheckResult.uncertain(CheckCode.OWNER,
                    Instructions.owner(owner.value(), dossier.partyName()));
            case MISMATCH -> CheckResult.failed(CheckCode.OWNER, Instructions.owner(owner.value(), dossier.partyName()));
        };
    }

    private static CheckResult missing(CheckCode code, String field) {
        return CheckResult.uncertain(code, Instructions.confidence(List.of(field)));
    }

    private static String value(Extraction x, String name) {
        ExtractedField field = x.field(name);
        return field.present() ? field.value().trim() : "";
    }

    /** Majuscules sans espaces ni tirets : plaques et numéros comparés. */
    static String compact(String value) {
        return value == null ? "" : value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    /** Date ISO (AAAA-MM-JJ) ou JJ/MM/AAAA ; nulle si illisible. */
    static LocalDate date(String value) {
        String text = value.trim();
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException iso) {
            try {
                return LocalDate.parse(text, SLASHED);
            } catch (DateTimeParseException slashed) {
                return null;
            }
        }
    }
}
