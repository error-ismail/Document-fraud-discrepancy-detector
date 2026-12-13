package com.example.documentocr.service.pdf;

public interface PdfSession extends AutoCloseable {

    int pageCount();
    RenderedPage render(int index);
    @Override
    void close();
}