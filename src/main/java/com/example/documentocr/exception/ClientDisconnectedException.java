package com.example.documentocr.exception;

public class ClientDisconnectedException extends RuntimeException {

    public ClientDisconnectedException() {
        super("Client disconnected");
    }
}