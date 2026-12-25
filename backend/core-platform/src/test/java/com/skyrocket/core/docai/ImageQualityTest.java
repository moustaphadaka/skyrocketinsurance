package com.skyrocket.core.docai;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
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
}
