package com.skyrocket.core.docai.checks;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Zones des champs lus, bornées à l'image envoyée au modèle. */
class ExtractionTest {

    @Test
    void une_zone_hors_de_l_image_est_ignoree() {
        Extraction read = new Extraction(true, null, Map.of(
                "surname", new ExtractedField("DIALLO", 0.97, new ExtractedField.Box(380, 150, 300, 30)),
                "givenNames", new ExtractedField("MAMADOU", 0.95, new ExtractedField.Box(1000, 150, 300, 30)),
                "birthDate", new ExtractedField("1985-03-12", 0.9, new ExtractedField.Box(380, 740, 100, 30))),
                List.of(), "m", "p", "s", 0, 0);

        Extraction bounded = read.withinImage(1200, 760);

        assertThat(bounded.field("surname").box()).isEqualTo(new ExtractedField.Box(380, 150, 300, 30));
        assertThat(bounded.field("givenNames").box()).isNull();
        assertThat(bounded.field("givenNames").value()).isEqualTo("MAMADOU");
        assertThat(bounded.field("birthDate").box()).isNull();
        assertThat(bounded.model()).isEqualTo("m");
    }
}
