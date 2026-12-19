package com.skyrocket.core.referential;

import com.skyrocket.core.referential.internal.JurisdictionPackReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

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

    /** Pack de production GN 2026.1 (identité seule : taxes, coût de police et tarif minimum RC à saisir). */
    public static JurisdictionPack production() {
        try (InputStream in = TestPacks.class.getResourceAsStream("/jurisdiction-packs/GN/2026.1.json")) {
            return JurisdictionPackReader.read("GN/2026.1.json", JSON.readTree(in));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** JSON du pack de test {@code path} (par exemple {@code GN/2000.1.json}), à modifier avant {@link #read}. */
    public static ObjectNode json(String path) {
        try (InputStream in = TestPacks.class.getResourceAsStream("/jurisdiction-packs-test/" + path)) {
            return (ObjectNode) JSON.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static JurisdictionPack read(ObjectNode json) {
        return JurisdictionPackReader.read("test", json);
    }

    private static JurisdictionPack read(String path) {
        return JurisdictionPackReader.read(path, json(path));
    }
}
