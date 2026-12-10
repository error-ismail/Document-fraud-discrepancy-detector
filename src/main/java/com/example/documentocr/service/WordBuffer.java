package com.example.documentocr.service;

import java.util.function.Consumer;

final class WordBuffer {
    private static final int MAX_PENDING = 40;
    private final StringBuilder pending = new StringBuilder();
    private final Consumer<String> sink;
    WordBuffer(Consumer<String> sink) {
        this.sink = sink;
    }
    void accept(String piece) {
        pending.append(piece);
        int cut = lastWhitespace();
        if (cut > 0) {
            sink.accept(pending.substring(0, cut));
            pending.delete(0, cut);
        } else if (pending.length() >= MAX_PENDING) {
            flush();
        }
    }
    void flush() {
        if (!pending.isEmpty()) {
            String rest = pending.toString();
            pending.setLength(0);
            sink.accept(rest);
        }
    }
    private int lastWhitespace() {
        for (int i = pending.length() - 1; i >= 0; i--) {
            if (Character.isWhitespace(pending.charAt(i))) {
                return i;
            }
        }
        return -1;
    }
}