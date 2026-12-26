package com.skyrocket.core.docai;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/**
 * Spécimens de pièces pour les tests : image d'un document (texte noir sur fond clair), nette ou floue, avec le bloc PNG
 * {@code tEXt} {@code skyrocket-specimen} que lit l'adaptateur spécimen ; PDF d'une page.
 */
public final class Specimens {

    public static final String KEYWORD = "skyrocket-specimen";

    private Specimens() {
    }

    /** Pièce nette de la taille donnée, portant le JSON du spécimen (aucun bloc si {@code json} est nul). */
    public static byte[] png(int width, int height, String json) {
        return withText(encode(document(width, height)), json);
    }

    /** Même pièce, floutée au point d'être illisible. */
    public static byte[] blurredPng(int width, int height, String json) {
        BufferedImage image = document(width, height);
        int size = 15;
        float[] box = new float[size * size];
        Arrays.fill(box, 1f / box.length);
        ConvolveOp blur = new ConvolveOp(new Kernel(size, size, box), ConvolveOp.EDGE_NO_OP, null);
        for (int pass = 0; pass < 3; pass++) {
            image = blur.filter(image, null);
        }
        return withText(encode(image), json);
    }

    /** PDF d'une page A4 portant quelques lignes de texte. */
    public static byte[] pdf() {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 28);
                content.newLineAtOffset(60, 760);
                content.showText("REPUBLIQUE DE GUINEE - PERMIS DE CONDUIRE");
                content.endText();
            }
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** JSON d'un spécimen : type, champs (valeur et confiance 0,97) et bande MRZ facultative. */
    public static String json(String type, String... fieldValuePairs) {
        StringBuilder fields = new StringBuilder();
        for (int i = 0; i < fieldValuePairs.length; i += 2) {
            if (!fields.isEmpty()) {
                fields.append(", ");
            }
            fields.append('"').append(fieldValuePairs[i]).append("\": {\"value\": \"").append(fieldValuePairs[i + 1])
                    .append("\", \"confidence\": 0.97, \"box\": [380, ").append(150 + 26 * i).append(", 300, 30]}");
        }
        return "{\"type\": \"" + type + "\", \"fields\": {" + fields + "}}";
    }

    static BufferedImage document(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(245, 240, 225));
        g.fillRect(0, 0, width, height);
        g.setColor(new Color(20, 20, 20));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(12, height / 20)));
        int line = Math.max(14, height / 12);
        String[] text = {"REPUBLIQUE DE GUINEE", "CARTE NATIONALE D'IDENTITE", "NOM : DIALLO",
            "PRENOMS : MAMADOU", "NE LE : 12/03/1985", "N° GN1234567", "EXPIRE LE : 30/06/2031"};
        for (int i = 0; i < text.length; i++) {
            g.drawString(text[i], width / 20, line * (i + 1));
        }
        g.drawRect(width / 40, height / 40, width - width / 20, height - height / 20);
        g.dispose();
        return image;
    }

    static byte[] encode(BufferedImage image) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Insère un bloc {@code tEXt} (texte ASCII, les autres caractères échappés en \\uXXXX) avant le bloc IEND. */
    static byte[] withText(byte[] png, String json) {
        if (json == null) {
            return png;
        }
        StringBuilder ascii = new StringBuilder();
        json.chars().forEach(c -> ascii.append(c < 128 ? String.valueOf((char) c) : "\\u%04x".formatted(c)));
        byte[] data = (KEYWORD + "\0" + ascii).getBytes(StandardCharsets.ISO_8859_1);
        byte[] type = "tEXt".getBytes(StandardCharsets.ISO_8859_1);
        CRC32 crc = new CRC32();
        crc.update(type);
        crc.update(data);
        ByteBuffer chunk = ByteBuffer.allocate(12 + data.length);
        chunk.putInt(data.length).put(type).put(data).putInt((int) crc.getValue());
        int iend = png.length - 12;
        byte[] result = new byte[png.length + chunk.capacity()];
        System.arraycopy(png, 0, result, 0, iend);
        System.arraycopy(chunk.array(), 0, result, iend, chunk.capacity());
        System.arraycopy(png, iend, result, iend + chunk.capacity(), 12);
        return result;
    }
}
