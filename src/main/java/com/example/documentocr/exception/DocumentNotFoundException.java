package com.example.documentocr.exception;

import org.springframework.http.HttpStatus;

public class DocumentNotFoundException extends ApiException {
    public DocumentNotFoundException(String message) {
        super(HttpStatus.NOT_FOUND, message);
    }
}
