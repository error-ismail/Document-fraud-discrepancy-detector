package com.example.documentocr.exception;

import org.springframework.http.HttpStatus;
public class InvalidPdfException extends ApiException {
    public InvalidPdfException(String message) {
        super(HttpStatus.BAD_REQUEST, message);
    }
    public InvalidPdfException(String message, Throwable cause) {
        super(HttpStatus.BAD_REQUEST, message, cause);
    }
}