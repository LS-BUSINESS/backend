package com.shop.application.telegram.service;

import java.util.Set;

/**
 * Who may press the owner buttons ([✔ Confirm paid] / [✖ Reject]) and use owner commands.
 * <ul>
 *   <li>the user who pressed (from.id) is listed in TELEGRAM_OWNER_CHAT_IDS, or</li>
 *   <li>the button was pressed inside an owner GROUP (negative chat id) listed in TELEGRAM_OWNER_CHAT_IDS
 *       — the owner controls who is a member of that group.</li>
 * </ul>
 * A private chat id equals the user id, so a non-owner can never pass by chatting privately with the bot.
 */
public final class TelegramPermissions {

    private TelegramPermissions() {
    }

    public static boolean isOwner(Long fromId, Long chatId, Set<Long> ownerIds) {
        if (ownerIds == null || ownerIds.isEmpty()) return false;
        if (fromId != null && ownerIds.contains(fromId)) return true;
        return chatId != null && chatId < 0 && ownerIds.contains(chatId);
    }
}
