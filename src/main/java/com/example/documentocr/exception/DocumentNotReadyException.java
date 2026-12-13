package com.example.documentocr.exception;

import org.springframework.http.HttpStatus;

public class DocumentNotReadyException extends ApiException {
    public DocumentNotReadyException(String message) {
        super(HttpStatus.CONFLICT, message);
    }
}
