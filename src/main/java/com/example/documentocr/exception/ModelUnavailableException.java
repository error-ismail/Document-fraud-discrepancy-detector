package com.example.documentocr.exception;

import org.springframework.http.HttpStatus;
public class ModelUnavailableException extends ApiException {
    public ModelUnavailableException(String message, Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, message, cause);
    }
}