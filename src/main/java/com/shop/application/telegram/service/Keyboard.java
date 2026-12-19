package com.shop.application.telegram.service;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Inline keyboard builders (reply_markup JSON). */
public final class Keyboard {

    private Keyboard() {
    }

    public static Map<String, String> callback(String text, String data) {
        return Map.of("text", text, "callback_data", data);
    }

    public static Map<String, String> url(String text, String url) {
        return Map.of("text", text, "url", url);
    }

    @SafeVarargs
    public static List<Map<String, String>> row(Map<String, String>... buttons) {
        return Arrays.stream(buttons).filter(b -> b != null).toList();
    }

    @SafeVarargs
    public static Map<String, Object> of(List<Map<String, String>>... rows) {
        return Map.of("inline_keyboard", Arrays.stream(rows).filter(r -> r != null && !r.isEmpty()).toList());
    }

    /** Removes the buttons of an edited message. */
    public static Map<String, Object> none() {
        return Map.of("inline_keyboard", List.of());
    }
}
