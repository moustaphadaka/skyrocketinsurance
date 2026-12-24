package com.skyrocket.core.document;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.skyrocket.core.document.DocumentBlock.Fact;
import com.skyrocket.core.document.DocumentBlock.Facts;
import com.skyrocket.core.document.DocumentBlock.Heading;
import com.skyrocket.core.document.DocumentBlock.Paragraph;
import com.skyrocket.core.document.DocumentBlock.QrCode;
import com.skyrocket.core.document.DocumentBlock.Table;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/**
 * Rendu PDF d'un {@link DocumentContent} : A4, marges de 40 points, en-tête (marque et référence) et pied de page
 * (« Page n / total ») sur chaque page, titres, paragraphes et faits renvoyés à la ligne, tableaux continués sur la page
 * suivante avec leur ligne d'en-tête. Police standard Helvetica (codage WinAnsi, sans police embarquée) : un caractère
 * qu'elle ne sait pas écrire devient « ? » et les espaces fines deviennent des espaces insécables.
 */
final class PdfRenderer {

    private static final PDRectangle PAGE = PDRectangle.A4;
    private static final float MARGIN = 40;
    private static final float WIDTH = PAGE.getWidth() - 2 * MARGIN;
    private static final float TOP = PAGE.getHeight() - MARGIN;
    private static final float BOTTOM = MARGIN + 24;
    private static final float CELL_PADDING = 4;
    /** 40 mm en points. */
    private static final float QR_SIDE = 40 / 25.4f * 72;
    private static final Color RULE = new Color(0xC8, 0xCD, 0xD3);
    private static final Color HEADER_FILL = new Color(0xEE, 0xF1, 0xF4);
    private static final Map<String, Boolean> ENCODABLE = new ConcurrentHashMap<>();

    private PdfRenderer() {}

    static byte[] render(DocumentContent content, Instant at) {
        try (PDDocument document = new PDDocument()) {
            PDFont regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDFont bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            describe(document, content, at);
            Layout layout = new Layout(document, content, regular, bold);
            layout.title(content.title());
            for (DocumentBlock block : content.blocks()) {
                switch (block) {
                    case Heading heading -> layout.heading(heading.text());
                    case Paragraph paragraph -> layout.paragraph(paragraph.text());
                    case Facts facts -> layout.facts(facts.facts());
                    case Table table -> layout.table(table);
                    case QrCode qr -> layout.qrCode(qr);
                }
            }
            layout.finish();
            footers(document, content, regular);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Rendu PDF impossible : " + content.reference(), e);
        }
    }

    private static void describe(PDDocument document, DocumentContent content, Instant at) {
        PDDocumentInformation info = document.getDocumentInformation();
        info.setTitle(content.title() + " " + content.reference());
        info.setAuthor(content.brand());
        info.setCreator("SkyRocket");
        info.setProducer("SkyRocket");
        GregorianCalendar created = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        created.setTimeInMillis(at.toEpochMilli());
        info.setCreationDate(created);
        document.getDocumentCatalog().setLanguage(content.language());
    }

    private static void footers(PDDocument document, DocumentContent content, PDFont font) throws IOException {
        int total = document.getNumberOfPages();
        for (int index = 0; index < total; index++) {
            PDPage page = document.getPage(index);
            try (PDPageContentStream stream = new PDPageContentStream(document, page, AppendMode.APPEND, true, true)) {
                String footer = clean(content.reference() + " — Page " + (index + 1) + " / " + total, font);
                float width = width(footer, font, 8);
                write(stream, footer, font, 8, MARGIN + (WIDTH - width) / 2, MARGIN);
            }
        }
    }

    /** Texte que la police sait écrire : espaces fines en espaces insécables, caractère inconnu en « ? ». */
    static String clean(String text, PDFont font) {
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints().forEach(codePoint -> {
            if (codePoint == '\t' || codePoint == '\r') {
                out.append(' ');
            } else if (codePoint == 0x202F || codePoint == 0x2009 || codePoint == 0x2007 || codePoint == 0x00A0) {
                out.append('\u00A0');
            } else if (Character.isISOControl(codePoint)) {
                return;
            } else {
                String character = Character.toString(codePoint);
                out.append(encodable(character, font) ? character : "?");
            }
        });
        return out.toString();
    }

    private static boolean encodable(String character, PDFont font) {
        return ENCODABLE.computeIfAbsent(font.getName() + ":" + character, key -> {
            try {
                font.encode(character);
                return true;
            } catch (IllegalArgumentException | IOException e) {
                return false;
            }
        });
    }

    private static BitMatrix qrMatrix(String payload) {
        try {
            return new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 0, 0, Map.of(
                    EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M,
                    EncodeHintType.MARGIN, 4,
                    EncodeHintType.CHARACTER_SET, "UTF-8"));
        } catch (WriterException e) {
            throw new IllegalArgumentException("Contenu trop long pour un QR code (" + payload.length() + " caractères).",
                    e);
        }
    }

    private static float width(String cleaned, PDFont font, float size) throws IOException {
        return font.getStringWidth(cleaned) / 1000f * size;
    }

    private static void write(PDPageContentStream stream, String cleaned, PDFont font, float size, float x, float y)
            throws IOException {
        stream.beginText();
        stream.setFont(font, size);
        stream.newLineAtOffset(x, y);
        stream.showText(cleaned);
        stream.endText();
    }

    /** Lignes d'au plus {@code width} points ; un mot trop long se coupe. Les sauts de ligne sont respectés. */
    static List<String> wrap(String text, PDFont font, float size, float width) throws IOException {
        List<String> lines = new ArrayList<>();
        for (String paragraph : clean(text.replace("\r\n", "\n"), font).split("\n", -1)) {
            StringBuilder line = new StringBuilder();
            for (String word : paragraph.split(" ")) {
                String candidate = line.isEmpty() ? word : line + " " + word;
                if (width(candidate, font, size) <= width) {
                    line.setLength(0);
                    line.append(candidate);
                    continue;
                }
                if (!line.isEmpty()) {
                    lines.add(line.toString());
                    line.setLength(0);
                }
                String rest = word;
                while (width(rest, font, size) > width && rest.length() > 1) {
                    int cut = rest.length() - 1;
                    while (cut > 1 && width(rest.substring(0, cut), font, size) > width) {
                        cut--;
                    }
                    lines.add(rest.substring(0, cut));
                    rest = rest.substring(cut);
                }
                line.append(rest);
            }
            lines.add(line.toString());
        }
        return lines;
    }

    /** Mise en page : page courante, flux de dessin et position verticale. */
    private static final class Layout {

        private final PDDocument document;
        private final DocumentContent content;
        private final PDFont regular;
        private final PDFont bold;
        private PDPageContentStream stream;
        private float y;

        Layout(PDDocument document, DocumentContent content, PDFont regular, PDFont bold) throws IOException {
            this.document = document;
            this.content = content;
            this.regular = regular;
            this.bold = bold;
            newPage();
        }

        private void newPage() throws IOException {
            if (stream != null) {
                stream.close();
            }
            PDPage page = new PDPage(PAGE);
            document.addPage(page);
            stream = new PDPageContentStream(document, page);
            String brand = clean(content.brand(), bold);
            String reference = clean(content.reference(), regular);
            write(stream, brand, bold, 9, MARGIN, TOP - 9);
            write(stream, reference, regular, 9, MARGIN + WIDTH - width(reference, regular, 9), TOP - 9);
            rule(TOP - 15);
            y = TOP - 30;
        }

        private void ensure(float height) throws IOException {
            if (y - height < BOTTOM) {
                newPage();
            }
        }

        private void rule(float at) throws IOException {
            stream.setStrokingColor(RULE);
            stream.setLineWidth(0.5f);
            stream.moveTo(MARGIN, at);
            stream.lineTo(MARGIN + WIDTH, at);
            stream.stroke();
        }

        void title(String text) throws IOException {
            for (String line : wrap(text, bold, 16, WIDTH)) {
                ensure(20);
                write(stream, line, bold, 16, MARGIN, y - 16);
                y -= 20;
            }
            y -= 6;
        }

        void heading(String text) throws IOException {
            ensure(30);
            y -= 10;
            for (String line : wrap(text, bold, 12, WIDTH)) {
                ensure(16);
                write(stream, line, bold, 12, MARGIN, y - 12);
                y -= 16;
            }
            rule(y + 2);
            y -= 4;
        }

        void paragraph(String text) throws IOException {
            for (String line : wrap(text, regular, 10, WIDTH)) {
                ensure(13);
                write(stream, line, regular, 10, MARGIN, y - 10);
                y -= 13;
            }
            y -= 4;
        }

        /** QR code de 40 mm de côté, aligné à gauche, correction d'erreur M, marge de quatre modules. */
        void qrCode(QrCode qr) throws IOException {
            BitMatrix matrix = qrMatrix(qr.payload());
            float side = QR_SIDE;
            List<String> caption = qr.caption().isEmpty() ? List.of() : wrap(qr.caption(), regular, 9, WIDTH);
            ensure(side + 8 + caption.size() * 12);
            float module = side / matrix.getWidth();
            float top = y - 4;
            stream.setNonStrokingColor(Color.BLACK);
            for (int row = 0; row < matrix.getHeight(); row++) {
                for (int column = 0; column < matrix.getWidth(); column++) {
                    if (matrix.get(column, row)) {
                        stream.addRect(MARGIN + column * module, top - (row + 1) * module, module, module);
                    }
                }
            }
            stream.fill();
            y = top - side - 4;
            for (String line : caption) {
                write(stream, line, regular, 9, MARGIN, y - 9);
                y -= 12;
            }
            y -= 4;
        }

        void facts(List<Fact> facts) throws IOException {
            float labelWidth = WIDTH * 0.35f;
            float valueWidth = WIDTH - labelWidth - 8;
            for (Fact fact : facts) {
                List<String> labels = wrap(fact.label(), bold, 10, labelWidth);
                List<String> values = wrap(fact.value(), regular, 10, valueWidth);
                float height = Math.max(labels.size(), values.size()) * 13;
                ensure(height);
                for (int index = 0; index < labels.size(); index++) {
                    write(stream, labels.get(index), bold, 10, MARGIN, y - 10 - index * 13);
                }
                for (int index = 0; index < values.size(); index++) {
                    write(stream, values.get(index), regular, 10, MARGIN + labelWidth + 8, y - 10 - index * 13);
                }
                y -= height + 2;
            }
            y -= 4;
        }

        void table(Table table) throws IOException {
            float column = WIDTH / table.columns().size();
            ensure(cellsHeight(table.columns(), bold, column) + (table.rows().isEmpty() ? 0
                    : cellsHeight(table.rows().getFirst(), regular, column)));
            row(table.columns(), bold, column, true);
            for (List<String> cells : table.rows()) {
                float height = cellsHeight(cells, regular, column);
                if (y - height < BOTTOM) {
                    newPage();
                    row(table.columns(), bold, column, true);
                }
                row(cells, regular, column, false);
            }
            y -= 8;
        }

        private float cellsHeight(List<String> cells, PDFont font, float column) throws IOException {
            int lines = 1;
            for (String cell : cells) {
                lines = Math.max(lines, wrap(cell, font, 9, column - 2 * CELL_PADDING).size());
            }
            return lines * 11.5f + 2 * CELL_PADDING;
        }

        private void row(List<String> cells, PDFont font, float column, boolean header) throws IOException {
            float height = cellsHeight(cells, font, column);
            if (header) {
                stream.setNonStrokingColor(HEADER_FILL);
                stream.addRect(MARGIN, y - height, WIDTH, height);
                stream.fill();
                stream.setNonStrokingColor(Color.BLACK);
            }
            for (int index = 0; index < cells.size(); index++) {
                List<String> lines = wrap(cells.get(index), font, 9, column - 2 * CELL_PADDING);
                for (int line = 0; line < lines.size(); line++) {
                    write(stream, lines.get(line), font, 9, MARGIN + index * column + CELL_PADDING,
                            y - CELL_PADDING - 9 - line * 11.5f);
                }
            }
            y -= height;
            rule(y);
        }

        void finish() throws IOException {
            stream.close();
        }
    }
}
