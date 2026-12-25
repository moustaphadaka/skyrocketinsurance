package com.skyrocket.core.docai;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/**
 * Mesure de la qualité d'une pièce avant toute lecture (§7.3) : décodage (JPEG, PNG, ou page 1 d'un PDF rendue à
 * 200 dpi), taille, netteté (variance du laplacien des niveaux de gris, sur l'image réduite à 1 000 px de côté long) et
 * image normalisée (JPEG, côté long de 2 500 px au plus) envoyée au modèle.
 */
public final class ImageQuality {

    static final int PDF_DPI = 200;
    static final int MAX_LONG_SIDE = 2500;
    static final int SHARPNESS_LONG_SIDE = 1000;
    private static final float JPEG_QUALITY = 0.9f;

    private ImageQuality() {
    }

    public static QualityReport assess(byte[] bytes, String mediaType) {
        BufferedImage image;
        try {
            image = "application/pdf".equals(mediaType) ? firstPage(bytes) : ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException e) {
            return QualityReport.undecodable();
        }
        if (image == null || image.getWidth() == 0 || image.getHeight() == 0) {
            return QualityReport.undecodable();
        }
        BufferedImage rgb = scaled(image, MAX_LONG_SIDE);
        return new QualityReport(true, image.getWidth(), image.getHeight(),
                sharpness(scaled(image, SHARPNESS_LONG_SIDE)), jpeg(rgb));
    }

    private static BufferedImage firstPage(byte[] bytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.getNumberOfPages() == 0) {
                return null;
            }
            return new PDFRenderer(document).renderImageWithDPI(0, PDF_DPI, ImageType.RGB);
        }
    }

    /** Copie RVB réduite pour que le côté long ne dépasse pas {@code longSide} (jamais agrandie). */
    static BufferedImage scaled(BufferedImage image, int longSide) {
        double factor = Math.min(1.0, (double) longSide / Math.max(image.getWidth(), image.getHeight()));
        int width = Math.max(1, (int) Math.round(image.getWidth() * factor));
        int height = Math.max(1, (int) Math.round(image.getHeight() * factor));
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = target.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(image, 0, 0, width, height, null);
        g.dispose();
        return target;
    }

    /** Variance du laplacien (noyau 4-voisins) des niveaux de gris. */
    static double sharpness(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        if (width < 3 || height < 3) {
            return 0;
        }
        double[] gray = new double[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int rgb = image.getRGB(x, y);
                gray[y * width + x] = 0.299 * ((rgb >> 16) & 0xFF) + 0.587 * ((rgb >> 8) & 0xFF) + 0.114 * (rgb & 0xFF);
            }
        }
        double sum = 0;
        double squares = 0;
        long count = 0;
        for (int y = 1; y < height - 1; y++) {
            for (int x = 1; x < width - 1; x++) {
                int i = y * width + x;
                double laplacian = gray[i - 1] + gray[i + 1] + gray[i - width] + gray[i + width] - 4 * gray[i];
                sum += laplacian;
                squares += laplacian * laplacian;
                count++;
            }
        }
        double mean = sum / count;
        return squares / count - mean * mean;
    }

    private static byte[] jpeg(BufferedImage image) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
                ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            writer.write(null, new IIOImage(image, null, null), param);
            stream.flush();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writer.dispose();
        }
    }
}
