package com.skyrocket.core.common.xlsx;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.zip.ZipInputStream;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

/**
 * Ouverture sûre d'un classeur Excel importé (tables de décision, référentiels) : taille du fichier, taille
 * décompressée, format. Les refus sont des {@code VALIDATION_FAILED} au pointeur {@code /workbook}.
 */
public final class WorkbookGuard {

    public static final String MEDIA_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    /** Taille maximale d'un classeur importé : 1 Mio. */
    public static final int MAX_BYTES = 1_048_576;

    /**
     * Taille décompressée maximale du classeur entier : 4 Mio. Apache POI lit chaque partie XML en DOM, pour 15 à
     * 20 fois sa taille en mémoire.
     */
    public static final int MAX_INFLATED_BYTES = 4 * 1_048_576;

    /** Taille décompressée maximale d'une entrée du classeur (défense contre les bombes zip). */
    static final long MAX_ENTRY_BYTES = 64L * 1024 * 1024;

    static {
        ZipSecureFile.setMaxEntrySize(MAX_ENTRY_BYTES);
    }

    private WorkbookGuard() {}

    /**
     * Ouvre un classeur importé ; l'appelant le ferme.
     *
     * @throws BusinessException {@code VALIDATION_FAILED} si le fichier dépasse {@link #MAX_BYTES}, se décompresse
     *     au-delà de {@link #MAX_INFLATED_BYTES} ou n'est pas un classeur lisible
     */
    public static Workbook open(byte[] bytes) {
        if (bytes.length > MAX_BYTES) {
            throw refused(List.of(new FieldViolation("/workbook", "TOO_LARGE", LocalizedMessage.of(
                    "Classeur trop volumineux : " + MAX_BYTES / 1024 + " Kio au plus.",
                    "Workbook too large: " + MAX_BYTES / 1024 + " KiB at most."))));
        }
        if (inflatesBeyond(bytes, MAX_INFLATED_BYTES)) {
            throw refused(List.of(new FieldViolation("/workbook", "TOO_LARGE", LocalizedMessage.of(
                    "Classeur trop volumineux une fois décompressé : " + MAX_INFLATED_BYTES / 1_048_576
                            + " Mio au plus.",
                    "Workbook too large once decompressed: " + MAX_INFLATED_BYTES / 1_048_576
                            + " MiB at most."))));
        }
        try {
            return WorkbookFactory.create(new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException unreadable) {
            throw refused(List.of(new FieldViolation("/workbook", "INVALID_FORMAT", LocalizedMessage.of(
                    "Ce fichier n'est pas un classeur Excel lisible (.xlsx).",
                    "This file is not a readable Excel workbook (.xlsx)."))));
        }
    }

    /** Refus d'un classeur, une violation par cellule en cause. */
    public static BusinessException refused(List<FieldViolation> violations) {
        return new BusinessException(
                ErrorCode.VALIDATION_FAILED,
                LocalizedMessage.of(
                        "Classeur illisible (" + violations.size() + " erreur(s)) : voir errors.",
                        "Unreadable workbook (" + violations.size() + " error(s)): see errors."),
                violations,
                List.of());
    }

    /**
     * Vrai si les entrées de l'archive dépassent {@code limit} octets une fois décompressées. La lecture s'arrête
     * dès la limite franchie. Un fichier que {@link ZipInputStream} ne sait pas lire est laissé à Apache POI, qui le
     * refuse ou le lit sous ses propres limites (un classeur .xls n'est pas compressé).
     */
    private static boolean inflatesBeyond(byte[] bytes, long limit) {
        byte[] buffer = new byte[8192];
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            while (zip.getNextEntry() != null) {
                for (int read; (read = zip.read(buffer)) > 0; ) {
                    total += read;
                    if (total > limit) {
                        return true;
                    }
                }
            }
        } catch (IOException | RuntimeException unreadable) {
            return false;
        }
        return false;
    }
}
