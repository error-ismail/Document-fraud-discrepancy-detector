package com.example.documentocr.dto;

public record PageResult(int page, String status, String text, boolean truncated, boolean looped) {
    public static final String OK = "OK";
    public static final String BLANK = "BLANK";
    public static final String FAILED = "FAILED";
}
