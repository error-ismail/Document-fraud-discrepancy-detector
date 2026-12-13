package com.example.documentocr.service.pdf;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;

final class PageImages {
    static final int INK_THRESHOLD = 250;
    private static final double EDGE_IGNORE = 0.015;
    private static final int CROP_PADDING = 16;
    private static final int MIN_SIDE = 112;
    record Content(boolean blank, int minX, int minY, int maxX, int maxY) {
    }
    private PageImages() {
    }
    static BufferedImage toGray(BufferedImage src) {
        if (src.getType() == BufferedImage.TYPE_BYTE_GRAY) {
            return src;
        }
        BufferedImage gray = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = gray.createGraphics();
        try {
            g.drawImage(src, 0, 0, null);
        } finally {
            g.dispose();
        }
        return gray;
    }
    static Content analyse(BufferedImage gray) {
        int w = gray.getWidth();
        int h = gray.getHeight();
        byte[] px = ((DataBufferByte) gray.getRaster().getDataBuffer()).getData();
        int bandX = Math.max(1, (int) (w * EDGE_IGNORE));
        int bandY = Math.max(1, (int) (h * EDGE_IGNORE));
        int minX = w;
        int minY = h;
        int maxX = -1;
        int maxY = -1;
        long ink = 0;
        for (int y = bandY; y < h - bandY; y++) {
            int row = y * w;
            for (int x = bandX; x < w - bandX; x++) {
                int i = row + x;
                if (!isInk(px, i) || !(isInk(px, i - 1) || isInk(px, i + 1) || isInk(px, i - w) || isInk(px, i + w))) {
                    continue;
                }
                ink++;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
            }
        }
        boolean blank = ink < Math.max(20, (long) w * h / 10_000);
        return new Content(blank, minX, minY, maxX, maxY);
    }
    static BufferedImage cropToContent(BufferedImage img, Content c) {
        if (c.blank() || c.maxX() < 0) {
            return img;
        }
        int w = img.getWidth();
        int h = img.getHeight();
        int[] xs = span(c.minX(), c.maxX(), w);
        int[] ys = span(c.minY(), c.maxY(), h);
        int cw = xs[1] - xs[0];
        int ch = ys[1] - ys[0];
        if ((long) cw * ch >= (long) w * h * 95 / 100) {
            return img;
        }
        return img.getSubimage(xs[0], ys[0], cw, ch);
    }
    static BufferedImage fitPixelBudget(BufferedImage img, int maxPixels) {
        long area = (long) img.getWidth() * img.getHeight();
        if (area <= maxPixels) {
            return img;
        }
        double factor = Math.sqrt((double) maxPixels / area);
        int tw = Math.max(1, (int) Math.round(img.getWidth() * factor));
        int th = Math.max(1, (int) Math.round(img.getHeight() * factor));
        BufferedImage current = img;
        while (current.getWidth() / 2 >= tw && current.getHeight() / 2 >= th) {
            current = draw(current, current.getWidth() / 2, current.getHeight() / 2);
        }
        return draw(current, tw, th);
    }
    static long estimateImageTokens(BufferedImage img) {
        return Math.round((img.getWidth() / 28.0) * (img.getHeight() / 28.0));
    }
    private static boolean isInk(byte[] px, int i) {
        return (px[i] & 0xFF) < INK_THRESHOLD;
    }
    private static int[] span(int min, int max, int limit) {
        int lo = Math.max(0, min - CROP_PADDING);
        int hi = Math.min(limit, max + 1 + CROP_PADDING);
        if (hi - lo < MIN_SIDE && limit >= MIN_SIDE) {
            lo = Math.max(0, Math.min((lo + hi) / 2 - MIN_SIDE / 2, limit - MIN_SIDE));
            hi = lo + MIN_SIDE;
        }
        return new int[] {lo, hi};
    }
    private static BufferedImage draw(BufferedImage src, int tw, int th) {
        BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, tw, th, null);
        } finally {
            g.dispose();
        }
        return out;
    }
}