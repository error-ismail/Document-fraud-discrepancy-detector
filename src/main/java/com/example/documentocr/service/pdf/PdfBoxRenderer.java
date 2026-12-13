package com.example.documentocr.service.pdf;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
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
    private final boolean skipBlankPages;
    private final boolean cropMargins;
    public PdfBoxRenderer(AppProperties props) {
        this.dpi = props.pdf().dpi();
        this.maxImageSide = props.pdf().maxImageSide();
        this.maxPixels = props.pdf().maxPixels();
        this.skipBlankPages = props.pdf().skipBlankPages();
        this.cropMargins = props.pdf().cropMargins();
    }
    @Override
    public PdfSession open(Path pdf) {
        try {
            return new Session(Loader.loadPDF(pdf.toFile()));
        } catch (IOException e) {
            throw unreadable(e);
        }
    }
    private final class Session implements PdfSession {
        private final PDDocument document;
        private final PDFRenderer renderer;

        Session(PDDocument document) {
            this.document = document;
            this.renderer = new PDFRenderer(document);
        }
        @Override
        public int pageCount() {
            return document.getNumberOfPages();
        }
        @Override
        public RenderedPage render(int index) {
            try {
                return renderPage(renderer, document.getPage(index), index);
            } catch (IOException e) {
                throw new InvalidPdfException("Page %d could not be rendered".formatted(index + 1), e);
            }
        }
        @Override
        public void close() {
            try {
                document.close();
            } catch (IOException e) {
                log.warn("Closing PDF failed: {}", e.getMessage());
            }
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
        return new InvalidPdfException("PDF is unreadable", e);
    }
}