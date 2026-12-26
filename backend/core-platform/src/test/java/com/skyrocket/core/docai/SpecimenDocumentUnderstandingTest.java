package com.skyrocket.core.docai;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.docai.checks.ExtractedField;
import com.skyrocket.core.docai.checks.Extraction;
import org.junit.jupiter.api.Test;

class SpecimenDocumentUnderstandingTest {

    private final SpecimenDocumentUnderstanding reader = new SpecimenDocumentUnderstanding();

    @Test
    void lit_les_champs_du_specimen() {
        byte[] png = Specimens.png(1200, 760, """
                {"type": "IDENTITY", "fields": {"surname": {"value": "DIALLO", "confidence": 0.98},
                 "givenNames": {"value": "Aïssatou", "confidence": 0.91}},
                 "mrz": ["P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<"]}""");

        Extraction x = reader.read(new UnderstandingRequest(DocumentType.IDENTITY, new byte[] {1}, "image/jpeg", png,
                "image/png"));

        assertThat(x.readable()).isTrue();
        assertThat(x.detectedType()).isEqualTo(DocumentType.IDENTITY);
        assertThat(x.field("surname").value()).isEqualTo("DIALLO");
        assertThat(x.field("surname").confidence()).isEqualTo(0.98);
        assertThat(x.field("givenNames").value()).isEqualTo("Aïssatou");
        assertThat(x.mrz()).containsExactly("P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<");
        assertThat(x.model()).isEqualTo("specimen");
        assertThat(x.promptVersion()).isEqualTo("specimen-1");
        assertThat(x.schemaVersion()).isEqualTo("specimen-1");
    }

    @Test
    void lit_les_zones_du_specimen() {
        byte[] png = Specimens.png(1200, 760, """
                {"type": "IDENTITY", "fields": {"surname": {"value": "DIALLO", "confidence": 0.98,
                 "box": [380, 150, 300, 30]}, "givenNames": {"value": "MAMADOU", "confidence": 0.9}}}""");

        Extraction x = reader.read(new UnderstandingRequest(DocumentType.IDENTITY, new byte[] {1}, "image/jpeg", png,
                "image/png"));

        assertThat(x.field("surname").box()).isEqualTo(new ExtractedField.Box(380, 150, 300, 30));
        assertThat(x.field("givenNames").box()).isNull();
    }

    @Test
    void une_image_sans_bloc_est_illisible() {
        Extraction x = reader.read(new UnderstandingRequest(DocumentType.IDENTITY, new byte[] {1}, "image/jpeg",
                Specimens.png(1200, 760, null), "image/png"));

        assertThat(x.readable()).isFalse();
        assertThat(x.model()).isEqualTo("specimen");
    }
}
