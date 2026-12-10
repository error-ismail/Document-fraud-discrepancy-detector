package com.example.documentocr.service.pdf;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

import com.example.documentocr.config.AppProperties;
import com.example.documentocr.exception.InvalidPdfException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class PdfBoxRenderer implements PdfRenderer {
    private static final Logger log = LoggerFactory.getLogger(PdfBoxRenderer.class);
    private final int dpi;
    private final int maxImageSide;
    private final int maxPages;
    private final boolean skipBlankPages;
    public PdfBoxRenderer(AppProperties props) {
        this.dpi = props.pdf().dpi();
        this.maxImageSide = props.pdf().maxImageSide();
        this.maxPages = props.pdf().maxPages();
        this.skipBlankPages = props.pdf().skipBlankPages();
    }
    @Override
    public int pageCount(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return document.getNumberOfPages();
        } catch (IOException e) {
            throw unreadable(e);
        }
    }
    @Override
    public List<RenderedPage> render(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            int count = Math.min(document.getNumberOfPages(), maxPages);
            if (count == 0) {
                throw new InvalidPdfException("PDF has no pages");
            }
            PDFRenderer renderer = new PDFRenderer(document);
            List<RenderedPage> pages = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                float scale = scaleFor(document.getPage(i).getMediaBox());
                BufferedImage image = renderer.renderImage(i, scale, ImageType.RGB);
                image.flush();
                if (skipBlankPages && isBlank(image)) {
                    pages.add(RenderedPage.blank(i + 1));
                } else {
                    pages.add(new RenderedPage(i + 1, toPng(image), false));
                }
            }
            return pages;
        } catch (IOException e) {
            throw unreadable(e);
        }
    }

    /** dpi onujayi scale, kintu longest side maxImageSide-er beshi hole choto kore (OOM theke bachte). */
    private float scaleFor(PDRectangle box) {
        float scale = dpi / 72f;
        float longestPoints = Math.max(box.getWidth(), box.getHeight());
        if (longestPoints * scale > maxImageSide) {
            scale = maxImageSide / longestPoints;
        }
        return scale;
    }

    /** 3px por por sample kore dekhe; prai shob pixel shada hole faka. */
    private static boolean isBlank(BufferedImage img) {
        long sampled = 0;
        long dark = 0;
        for (int y = 0; y < img.getHeight(); y += 3) {
            for (int x = 0; x < img.getWidth(); x += 3) {
                int rgb = img.getRGB(x, y);
                int avg = (((rgb >> 16) & 0xFF) + ((rgb >> 8) & 0xFF) + (rgb & 0xFF)) / 3;
                sampled++;
                if (avg < 240) {
                    dark++;
                }
            }
        }
        return dark * 10_000 < sampled;   // 0.01%-er kom non-white
    }

    private static byte[] toPng(BufferedImage image) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        }
    }

    private InvalidPdfException unreadable(IOException e) {
        // asol karon (password-protected, corrupt) server log-e, client-ke generic message
        log.warn("PDF could not be read: {}", e.getMessage());
        return new InvalidPdfException("PDF is unreadable, corrupted or password-protected", e);
    }
}