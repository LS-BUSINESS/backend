package com.shop.application.telegram.repository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** telegram_updates: remembers processed update_ids so an update is never handled twice. */
@Slf4j
@Component
@RequiredArgsConstructor
public class TelegramUpdateStore {

    private final JdbcTemplate jdbc;

    /** @return true the first time this update id is seen. */
    public boolean markProcessed(long updateId) {
        return jdbc.update("INSERT INTO telegram_updates (update_id) VALUES (?) ON CONFLICT (update_id) DO NOTHING",
                updateId) == 1;
    }

    @Scheduled(cron = "0 30 3 * * *")
    public void cleanup() {
        int removed = jdbc.update("DELETE FROM telegram_updates WHERE received_at < now() - interval '30 days'");
        if (removed > 0) log.info("Removed {} old telegram update ids", removed);
    }
}
