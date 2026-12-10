package com.example.documentocr.service.pdf;

public record RenderedPage(int number, byte[] png, boolean blank) {
    public static RenderedPage blank(int number) {
        return new RenderedPage(number, null, true);
    }
}