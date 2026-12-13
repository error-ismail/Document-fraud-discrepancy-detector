package com.example.documentocr.exception;

import org.springframework.http.HttpStatus;
public class ServiceBusyException extends ApiException {
    public ServiceBusyException(String message) {
        super(HttpStatus.SERVICE_UNAVAILABLE, message);
    }
}