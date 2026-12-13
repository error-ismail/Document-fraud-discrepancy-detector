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
import org.apache.pdfbox.pdmodel.PDPage;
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
    private final int maxPixels;
    private final int maxPages;
    private final boolean skipBlankPages;
    private final boolean cropMargins;
    public PdfBoxRenderer(AppProperties props) {
        this.dpi = props.pdf().dpi();
        this.maxImageSide = props.pdf().maxImageSide();
        this.maxPixels = props.pdf().maxPixels();
        this.maxPages = props.pdf().maxPages();
        this.skipBlankPages = props.pdf().skipBlankPages();
        this.cropMargins = props.pdf().cropMargins();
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
                pages.add(renderPage(renderer, document.getPage(i), i));
            }
            return pages;
        } catch (IOException e) {
            throw unreadable(e);
        }
    }
    private RenderedPage renderPage(PDFRenderer renderer, PDPage page, int index) throws IOException {
        int number = index + 1;
        PDRectangle box = page.getCropBox();
        float longestPoints = Math.max(box.getWidth(), box.getHeight());
        if (longestPoints <= 0) {
            return RenderedPage.blank(number);
        }
        BufferedImage image;
        try {
            image = PageImages.toGray(renderer.renderImage(index, scaleFor(longestPoints), ImageType.GRAY));
        } catch (IllegalArgumentException e) {
            throw new InvalidPdfException("Page %d could not be rendered".formatted(number), e);
        }
        PageImages.Content content = PageImages.analyse(image);
        if (skipBlankPages && content.blank()) {
            return RenderedPage.blank(number);
        }
        BufferedImage result = cropMargins ? PageImages.cropToContent(image, content) : image;
        result = PageImages.fitPixelBudget(result, maxPixels);
        log.info("Page {} prepared: {}x{} (~{} image tokens)", number, result.getWidth(), result.getHeight(), PageImages.estimateImageTokens(result));
        return new RenderedPage(number, toPng(result), false);
    }

    private float scaleFor(float longestPoints) {
        float scale = dpi / 72f;
        if (longestPoints * scale > maxImageSide) {
            scale = maxImageSide / longestPoints;
        }
        return scale;
    }
    private static byte[] toPng(BufferedImage image) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        }
    }
    private InvalidPdfException unreadable(IOException e) {
        log.warn("PDF could not be read: {}", e.getMessage());
        return new InvalidPdfException("PDF is unreadable, corrupted or password-protected", e);
    }
}