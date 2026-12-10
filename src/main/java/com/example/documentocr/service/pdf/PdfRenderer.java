package com.example.documentocr.service.pdf;

import java.util.List;

public interface PdfRenderer {
    int pageCount(byte[] pdf);
    List<RenderedPage> render(byte[] pdf);
}