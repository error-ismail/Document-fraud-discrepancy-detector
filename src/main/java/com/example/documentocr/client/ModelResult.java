package com.example.documentocr.client;
public record ModelResult(String text, boolean truncated, int promptTokens, int outputTokens) {
}