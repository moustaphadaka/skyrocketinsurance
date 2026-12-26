package com.skyrocket.core.docai;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;

class ImageQualityTest {

    @Test
    void mesure_une_image_nette() {
        QualityReport report = ImageQuality.assess(Specimens.png(1200, 760, null), "image/png");

        assertThat(report.decodable()).isTrue();
        assertThat(report.width()).isEqualTo(1200);
        assertThat(report.height()).isEqualTo(760);
        assertThat(report.sharpness()).isGreaterThan(100);
        assertThat(report.normalizedJpeg()).startsWith((byte) 0xFF, (byte) 0xD8);
    }

    @Test
    void une_image_floue_a_une_nettete_faible() {
        QualityReport report = ImageQuality.assess(Specimens.blurredPng(1200, 760, null), "image/png");

        assertThat(report.decodable()).isTrue();
        assertThat(report.sharpness()).isLessThan(30);
    }

    @Test
    void reduit_une_grande_image() throws Exception {
        QualityReport report = ImageQuality.assess(Specimens.png(4000, 3000, null), "image/png");

        BufferedImage normalized = ImageIO.read(new ByteArrayInputStream(report.normalizedJpeg()));
        assertThat(report.width()).isEqualTo(4000);
        assertThat(report.height()).isEqualTo(3000);
        assertThat(normalized.getWidth()).isEqualTo(2500);
        assertThat(normalized.getHeight()).isEqualTo(1875);
    }

    @Test
    void rend_la_premiere_page_d_un_pdf() {
        QualityReport report = ImageQuality.assess(Specimens.pdf(), "application/pdf");

        assertThat(report.decodable()).isTrue();
        assertThat(report.width()).isEqualTo(1653);
        assertThat(report.height()).isEqualTo(2338);
        assertThat(report.normalizedJpeg()).isNotEmpty();
    }

    @Test
    void un_fichier_corrompu_n_est_pas_decodable() {
        QualityReport image = ImageQuality.assess("pas une image".getBytes(StandardCharsets.UTF_8), "image/jpeg");
        QualityReport pdf = ImageQuality.assess("pas un pdf".getBytes(StandardCharsets.UTF_8), "application/pdf");

        assertThat(image.decodable()).isFalse();
        assertThat(image.normalizedJpeg()).isNull();
        assertThat(pdf.decodable()).isFalse();
    }

    @Test
    void une_image_demesuree_est_refusee_sans_etre_decodee() throws IOException {
        QualityReport report = ImageQuality.assess(pngHeader(8000, 8000), "image/png");

        assertThat(report.decodable()).isFalse();
        assertThat(report.width()).isEqualTo(8000);
        assertThat(report.height()).isEqualTo(8000);
        assertThat(report.normalizedJpeg()).isNull();
    }

    @Test
    void une_page_pdf_demesuree_est_refusee_sans_etre_rendue() throws IOException {
        byte[] pdf;
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage(new PDRectangle(3000, 3000)));
            document.save(out);
            pdf = out.toByteArray();
        }

        QualityReport report = ImageQuality.assess(pdf, "application/pdf");

        assertThat(report.decodable()).isFalse();
        assertThat(report.width()).isEqualTo(8334);
        assertThat(report.normalizedJpeg()).isNull();
    }

    /** Signature et en-tête IHDR d'un PNG RVB de {@code width} × {@code height}, sans données d'image. */
    private static byte[] pngHeader(int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataOutputStream data = new DataOutputStream(out);
        data.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
        ByteArrayOutputStream ihdr = new ByteArrayOutputStream();
        DataOutputStream header = new DataOutputStream(ihdr);
        header.writeBytes("IHDR");
        header.writeInt(width);
        header.writeInt(height);
        header.write(new byte[] {8, 2, 0, 0, 0});
        byte[] chunk = ihdr.toByteArray();
        data.writeInt(chunk.length - 4);
        data.write(chunk);
        CRC32 crc = new CRC32();
        crc.update(chunk);
        data.writeInt((int) crc.getValue());
        return out.toByteArray();
    }
}
