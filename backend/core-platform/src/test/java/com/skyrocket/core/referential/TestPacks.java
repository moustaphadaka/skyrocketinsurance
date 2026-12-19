package com.skyrocket.core.referential;

import com.skyrocket.core.referential.internal.JurisdictionPackReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import tools.jackson.databind.json.JsonMapper;

/** Packs juridictionnels de test (valeurs fictives), lus par le même lecteur qu'au démarrage. */
public final class TestPacks {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private TestPacks() {}

    /** Pack GN 2000.1 en vigueur depuis le 2000-01-01 : taxe sur les contrats 10 %, FGA 2,5 %. */
    public static JurisdictionPack guinea() {
        return read("GN/2000.1.json");
    }

    /** Pack GN 2999.1 en vigueur depuis le 2999-01-01 : taxe sur les contrats 20 %. */
    public static JurisdictionPack guineaFuture() {
        return read("GN/2999.1.json");
    }

    private static JurisdictionPack read(String path) {
        try (InputStream in = TestPacks.class.getResourceAsStream("/jurisdiction-packs-test/" + path)) {
            return JurisdictionPackReader.read(path, JSON.readTree(in));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
