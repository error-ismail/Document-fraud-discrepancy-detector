package com.example.documentocr.exception;

import org.springframework.http.HttpStatus;
public class ProcessingAbortedException extends ApiException {
    public ProcessingAbortedException(String message) {
        super(HttpStatus.BAD_GATEWAY, message);
    }
}