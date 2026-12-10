package com.example.documentocr.exception;

import org.springframework.http.HttpStatus;
public class ModelResponseException extends ApiException {
    public ModelResponseException(String message) {
        super(HttpStatus.BAD_GATEWAY, message);
    }
    public ModelResponseException(String message, Throwable cause) {
        super(HttpStatus.BAD_GATEWAY, message, cause);
    }
}