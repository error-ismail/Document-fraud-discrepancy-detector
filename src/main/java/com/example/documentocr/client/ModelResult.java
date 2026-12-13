package com.example.documentocr.client;

public record ModelResult(String text, boolean truncated, boolean looped, int promptTokens, int outputTokens, long elapsedMs) {
}