package com.skyrocket.core.common.xlsx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/** Ouverture sûre d'un classeur importé : taille, taille décompressée, format. */
class WorkbookGuardTest {

    static FieldViolation refusal(byte[] bytes) {
        FieldViolation[] found = new FieldViolation[1];
        assertThatThrownBy(() -> WorkbookGuard.open(bytes))
                .isInstanceOfSatisfying(BusinessException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(refused.violations()).hasSize(1);
                    found[0] = refused.violations().getFirst();
                });
        return found[0];
    }

    @Test
    void un_classeur_valide_s_ouvre() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (Workbook workbook = new XSSFWorkbook()) {
            workbook.createSheet("Éléments").createRow(0).createCell(0).setCellValue("Code");
            workbook.write(bytes);
        }
        try (Workbook opened = WorkbookGuard.open(bytes.toByteArray())) {
            assertThat(opened.getSheetAt(0).getSheetName()).isEqualTo("Éléments");
        }
    }

    @Test
    void un_fichier_de_plus_de_1_Mio_est_refuse() {
        FieldViolation violation = refusal(new byte[WorkbookGuard.MAX_BYTES + 1]);
        assertThat(violation.pointer()).isEqualTo("/workbook");
        assertThat(violation.code()).isEqualTo("TOO_LARGE");
    }

    @Test
    void un_fichier_qui_n_est_pas_un_classeur_est_refuse() {
        FieldViolation violation = refusal("pas un classeur".getBytes(StandardCharsets.UTF_8));
        assertThat(violation.pointer()).isEqualTo("/workbook");
        assertThat(violation.code()).isEqualTo("INVALID_FORMAT");
    }

    @Test
    void une_archive_qui_se_decompresse_au_dela_de_4_Mio_est_refusee() throws IOException {
        ByteArrayOutputStream bomb = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bomb)) {
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            byte[] spaces = new byte[1024 * 1024];
            Arrays.fill(spaces, (byte) ' ');
            for (int i = 0; i < 5; i++) {
                zip.write(spaces);
            }
        }
        assertThat(bomb.size()).isLessThan(WorkbookGuard.MAX_BYTES);

        FieldViolation violation = refusal(bomb.toByteArray());
        assertThat(violation.pointer()).isEqualTo("/workbook");
        assertThat(violation.code()).isEqualTo("TOO_LARGE");
        assertThat(violation.message().in("fr")).contains("4 Mio");
    }
}
