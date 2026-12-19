package com.shop.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/** Cryptographically random, non-guessable identifiers. */
public final class Tokens {

    private static final SecureRandom RANDOM = new SecureRandom();
    /** Upper-case alphabet without look-alike characters (0/O, 1/I/L). */
    private static final String CODE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    /** URL-safe alphabet, allowed in Telegram /start payloads (A-Z a-z 0-9 _ -). */
    private static final String URL_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-";

    private Tokens() {
    }

    /** e.g. "7F3K9Q" */
    public static String code(int length) {
        return random(CODE_ALPHABET, length);
    }

    /** URL-safe random token, 6 bits of entropy per character. */
    public static String urlSafe(int length) {
        return random(URL_ALPHABET, length);
    }

    private static String random(String alphabet, int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    /** Constant-time string comparison (avoids timing attacks on secrets). */
    public static boolean safeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
