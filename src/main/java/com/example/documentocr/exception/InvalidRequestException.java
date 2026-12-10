package com.example.documentocr.exception;

import org.springframework.http.HttpStatus;
public class InvalidRequestException extends ApiException {
    public InvalidRequestException(String message) {
        super(HttpStatus.BAD_REQUEST, message);
    }
}