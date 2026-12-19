package com.shop.common;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Runs side effects (Telegram messages) only after the surrounding transaction commits,
 * on a background executor, and never lets them break the order flow.
 */
@Slf4j
@Component
public class AfterCommit {

    private final TaskExecutor executor;

    public AfterCommit(TaskExecutor applicationTaskExecutor) {
        this.executor = applicationTaskExecutor;
    }

    public void run(String description, Runnable task) {
        Runnable safe = () -> {
            try {
                task.run();
            } catch (Exception e) {
                log.warn("Background task '{}' failed: {}", description, e.getMessage(), e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    executor.execute(safe);
                }
            });
        } else {
            executor.execute(safe);
        }
    }
}
