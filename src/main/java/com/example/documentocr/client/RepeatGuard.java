package com.example.documentocr.client;

final class RepeatGuard {
    private static final int MIN_UNIT = 8;
    private static final int MAX_UNIT = 200;
    private static final int REPEATS = 6;
    private static final int MIN_DISTINCT = 4;
    private static final int CHECK_EVERY = 100;
    private int sinceCheck;
    boolean isLooping(CharSequence text, int appended) {
        sinceCheck += appended;
        if (sinceCheck < CHECK_EVERY) {
            return false;
        }
        sinceCheck = 0;
        int len = text.length();
        for (int unit = MIN_UNIT; unit <= MAX_UNIT && unit * REPEATS <= len; unit++) {
            if (repeats(text, len, unit) && distinctNonSpace(text, len - unit, len) >= MIN_DISTINCT) {
                return true;
            }
        }
        return false;
    }
    private static boolean repeats(CharSequence t, int len, int unit) {
        for (int i = len - unit * (REPEATS - 1); i < len; i++) {
            if (t.charAt(i) != t.charAt(i - unit)) {
                return false;
            }
        }
        return true;
    }
    private static int distinctNonSpace(CharSequence t, int from, int to) {
        java.util.Set<Character> seen = new java.util.HashSet<>();
        for (int i = from; i < to; i++) {
            char c = t.charAt(i);
            if (!Character.isWhitespace(c)) {
                seen.add(c);
            }
        }
        return seen.size();
    }
}