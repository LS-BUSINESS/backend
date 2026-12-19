package com.shop.application.auth.service;

import com.shop.application.auth.entity.Admin;
import com.shop.application.auth.repository.AdminRepository;

import com.shop.config.AppProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Safety net for the seed migration: if the admin from ADMIN_EMAIL does not exist yet
 * (e.g. migrations were run without the ADMIN_* variables), create it from env.
 * An existing admin is never modified, so password/PIN changes made in the panel are kept.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminBootstrap implements ApplicationRunner {

    private final AdminRepository adminRepository;
    private final PasswordEncoder passwordEncoder;
    private final AppProperties props;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        var cfg = props.getAdmin();
        if (cfg.getEmail() == null || cfg.getEmail().isBlank()) {
            if (adminRepository.count() == 0) {
                log.warn("No admin account exists and ADMIN_EMAIL is not set: the admin panel is unusable");
            }
            return;
        }
        String email = cfg.getEmail().trim().toLowerCase();
        if (adminRepository.existsByEmailIgnoreCase(email)) {
            return;
        }
        if (cfg.getPassword() == null || cfg.getPassword().length() < 8) {
            log.error("Cannot create admin {}: ADMIN_PASSWORD (min 8 chars) is required", email);
            return;
        }
        String rawPin = cfg.getPin() == null ? "" : cfg.getPin().trim();
        if (!rawPin.isEmpty() && !rawPin.matches("\\d{4}")) {
            log.error("Cannot create admin {}: ADMIN_PIN must be 4 digits when provided", email);
            return;
        }
        Admin admin = new Admin();
        admin.setEmail(email);
        admin.setName("Owner");
        admin.setPasswordHash(passwordEncoder.encode(cfg.getPassword()));
        admin.setPinHash(rawPin.isEmpty() ? null : passwordEncoder.encode(rawPin));
        adminRepository.save(admin);
        log.info("Created admin account {} from environment (pinSet={})", email, !rawPin.isEmpty());
    }
}
