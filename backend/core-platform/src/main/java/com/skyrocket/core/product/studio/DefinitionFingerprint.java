package com.skyrocket.core.product.studio;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Empreinte d'une version de produit : SHA-256 hexadécimal du JSON canonique (clés triées à toute
 * profondeur) de {@code {code, number, definition}}. Les visas sont rattachés à cette empreinte : toute
 * modification de la définition après un visa se voit.
 */
public final class DefinitionFingerprint {

    private static final JsonMapper CANONICAL =
            JsonMapper.builder().enable(JsonNodeFeature.WRITE_PROPERTIES_SORTED).build();

    private DefinitionFingerprint() {}

    public static String of(String code, String number, JsonNode definition) {
        ObjectNode document = CANONICAL.createObjectNode();
        document.put("code", code);
        document.put("number", number);
        document.set("definition", definition);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(CANONICAL.writeValueAsString(document).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }
}
