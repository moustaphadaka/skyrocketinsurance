package com.skyrocket.core.referential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.referential.internal.JurisdictionPackReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.node.ObjectNode;

class JurisdictionPacksTest {

    static final PathMatchingResourcePatternResolver RESOLVER = new PathMatchingResourcePatternResolver();

    static JurisdictionPacks testPacks() {
        return new JurisdictionPacks(
                JurisdictionPacks.load(List.of("classpath*:jurisdiction-packs-test/*/*.json"), RESOLVER));
    }

    static JurisdictionPack pack(String version, String effectiveFrom) {
        ObjectNode json = JurisdictionPackReaderTest.developmentPack();
        json.put("version", version);
        json.put("effectiveFrom", effectiveFrom);
        return JurisdictionPackReader.read("test", json);
    }

    @Test
    void le_pack_en_vigueur_est_celui_de_plus_grande_date_d_effet_passee() {
        JurisdictionPacks packs = testPacks();

        assertThat(packs.inForce("GN", LocalDate.of(2026, 12, 19))).get()
                .extracting(JurisdictionPack::version).isEqualTo("2000.1");
        assertThat(packs.inForce("GN", LocalDate.of(2999, 1, 1))).get()
                .extracting(JurisdictionPack::version).isEqualTo("2999.1");
        assertThat(packs.inForce("GN", LocalDate.of(2999, 6, 1))).get()
                .extracting(JurisdictionPack::version).isEqualTo("2999.1");
        assertThat(packs.inForce("GN", LocalDate.of(1999, 12, 31))).isEmpty();
        assertThat(packs.inForce("SN", LocalDate.of(2026, 12, 19))).isEmpty();
        assertThat(packs.all()).extracting(JurisdictionPack::id).containsExactly("GN 2000.1", "GN 2999.1");
    }

    @Test
    void deux_packs_de_meme_version_sont_refuses() {
        assertThatThrownBy(() -> new JurisdictionPacks(List.of(
                        pack("2026.1", "2026-01-01"), pack("2026.1", "2026-06-01"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GN 2026.1");
    }

    @Test
    void deux_packs_de_meme_date_d_effet_sont_refuses() {
        assertThatThrownBy(() -> new JurisdictionPacks(List.of(
                        pack("2026.1", "2026-01-01"), pack("2026.2", "2026-01-01"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("2026-01-01");
    }

    @Test
    void un_fichier_dont_le_nom_ne_correspond_pas_au_contenu_est_refuse(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("GN").resolve("2026.2.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, JurisdictionPackReaderTest.developmentPack().toString());

        assertThatThrownBy(() -> JurisdictionPacks.load(List.of("file:" + dir + "/*/*.json"), RESOLVER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("2026.2.json")
                .hasMessageContaining("GN/2026.1.json");
    }

    @Test
    void les_packs_de_production_se_chargent_tous() {
        List<JurisdictionPack> packs = JurisdictionPacks.load(List.of("classpath*:jurisdiction-packs/*/*.json"), RESOLVER);

        assertThat(packs).extracting(JurisdictionPack::id).contains("GN 2026.1");
        assertThat(new JurisdictionPacks(packs).inForce("GN", LocalDate.of(2026, 1, 1))).isPresent();
    }
}
