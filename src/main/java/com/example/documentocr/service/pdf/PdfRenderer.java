package com.example.documentocr.service.pdf;

import java.nio.file.Path;

public interface PdfRenderer {

    PdfSession open(Path pdf);

    default int pageCount(Path pdf) {
        try (PdfSession session = open(pdf)) {
            return session.pageCount();
        }
    }
}