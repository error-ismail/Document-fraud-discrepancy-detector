package com.example.documentocr.service.pdf;

public interface PdfRenderer {

    PdfSession open(byte[] pdf);
    default int pageCount(byte[] pdf) {
        try (PdfSession session = open(pdf)) {
            return session.pageCount();
        }
    }
}