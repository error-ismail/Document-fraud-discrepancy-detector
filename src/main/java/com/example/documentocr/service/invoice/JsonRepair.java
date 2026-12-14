package com.example.documentocr.service.invoice;

public final class JsonRepair {
    private JsonRepair() {
    }
    public static String closeAfterLastCompleteItem(String s) {
        if (s == null) {
            return null;
        }
        boolean inString = false;
        boolean escape = false;
        int depth = 0;
        int lastItemEnd = -1;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (escape) {
                    escape = false;
                } else if (c == '\\') {
                    escape = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> inString = true;
                case '{', '[' -> depth++;
                case '}', ']' -> {
                    depth--;
                    if (c == '}' && depth == 2) {
                        lastItemEnd = i + 1;
                    }
                }
                default -> {
                }
            }
        }
        return lastItemEnd < 0 ? null : s.substring(0, lastItemEnd) + "]}";
    }
}