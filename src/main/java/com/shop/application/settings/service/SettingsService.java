package com.shop.application.settings.service;

import com.shop.application.settings.dto.SettingField;
import com.shop.application.settings.dto.SettingsChangedEvent;
import com.shop.application.settings.entity.AppSetting;
import com.shop.application.settings.repository.AppSettingRepository;

import com.shop.common.ApiException;
import com.shop.config.AppProperties;
import com.shop.application.telegram.service.TelegramApi;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Runtime settings from the admin "Mode of Operation" (MOP) page.
 * <p>
 * The .env values are the defaults. A saved value (table app_settings) overrides the matching field of
 * {@link AppProperties} in memory, so every service that reads AppProperties picks it up immediately.
 * "Reset" deletes the saved value and restores the .env value.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettingsService {

    private final AppProperties props;
    private final AppSettingRepository repository;
    private final SettingsCrypto crypto;
    private final TelegramApi telegramApi;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    private final Map<SettingField, String> envDefaults = new EnumMap<>(SettingField.class);

    public enum Source { SAVED, ENV }

    public record FieldView(String key, SettingField.Section section, SettingField.Type type, String value,
                            boolean secret, boolean hasValue, String hint, Source source, Instant updatedAt,
                            String updatedBy) {
    }

    @PostConstruct
    void load() {
        for (SettingField f : SettingField.values()) envDefaults.put(f, f.read(props));
        int applied = 0;
        for (AppSetting row : repository.findAll()) {
            if (apply(row)) applied++;
        }
        if (applied > 0) log.info("Applied {} setting(s) saved from the admin MOP page", applied);
    }

    public List<FieldView> view() {
        Map<String, AppSetting> saved = new LinkedHashMap<>();
        repository.findAll().forEach(s -> saved.put(s.getKey(), s));
        List<FieldView> out = new ArrayList<>();
        for (SettingField f : SettingField.values()) {
            AppSetting row = saved.get(f.key());
            String current = f.read(props);
            boolean has = current != null && !current.isBlank();
            Source source = row != null ? Source.SAVED : Source.ENV;
            if (f.secret()) {
                out.add(new FieldView(f.key(), f.section(), f.type(), null, true, has, has ? mask(current) : null,
                        source, row == null ? null : row.getUpdatedAt(), row == null ? null : row.getUpdatedBy()));
            } else {
                out.add(new FieldView(f.key(), f.section(), f.type(), current == null ? "" : current, false, has, null,
                        source, row == null ? null : row.getUpdatedAt(), row == null ? null : row.getUpdatedBy()));
            }
        }
        return out;
    }

    /**
     * Saves values (key -> new value) and resets keys back to their .env value.
     * A new bot token is checked with Telegram first; the bot username is then filled in automatically.
     */
    @Transactional
    public Set<SettingField> update(Map<String, String> values, Collection<String> reset, String actor) {
        Map<SettingField, String> changes = new EnumMap<>(SettingField.class);
        if (values != null) {
            values.forEach((key, raw) -> {
                SettingField f = field(key);
                changes.put(f, f.normalize(raw));
            });
        }
        Set<SettingField> resets = EnumSet.noneOf(SettingField.class);
        if (reset != null) {
            for (String key : reset) {
                SettingField f = field(key);
                if (f == SettingField.KHQR_STATIC_IMAGE) {
                    throw ApiException.badRequest("INVALID_SETTING", "Use the image delete button to remove it");
                }
                resets.add(f);
                changes.remove(f);
            }
        }

        String token = changes.get(SettingField.TELEGRAM_BOT_TOKEN);
        if (token != null && !token.isEmpty() && !token.equals(props.getTelegram().getBotToken())) {
            String username = telegramApi.verifyToken(token).orElseThrow(() -> ApiException.badRequest(
                    "INVALID_BOT_TOKEN", "Telegram rejected this bot token (check it in @BotFather)"));
            changes.put(SettingField.TELEGRAM_BOT_USERNAME, username);
        }

        Set<SettingField> changed = EnumSet.noneOf(SettingField.class);
        Instant now = clock.instant();
        changes.forEach((f, value) -> {
            AppSetting row = repository.findById(f.key()).orElseGet(AppSetting::new);
            row.setKey(f.key());
            row.setSecret(f.secret());
            row.setValue(f.secret() && !value.isEmpty() ? crypto.encrypt(value) : value);
            row.setUpdatedAt(now);
            row.setUpdatedBy(truncate(actor));
            repository.save(row);
            if (!Objects.equals(f.read(props), value)) changed.add(f);
            f.write(props, value);
        });
        for (SettingField f : resets) {
            repository.deleteById(f.key());
            String env = envDefaults.get(f);
            if (!Objects.equals(f.read(props), env)) changed.add(f);
            f.write(props, env);
        }
        repository.flush();
        if (!changed.isEmpty()) {
            log.info("Settings changed by {}: {}", actor, changed.stream().map(SettingField::key).toList());
            events.publishEvent(new SettingsChangedEvent(changed));
        }
        return changed;
    }

    /** Stores the object key of the static KHQR image (null = remove). Returns the previous key. */
    @Transactional
    public String setStaticKhqrImage(String objectKey, String actor) {
        String previous = props.getKhqr().getStaticImageObject();
        setObjectKey(SettingField.KHQR_STATIC_IMAGE, objectKey, actor);
        props.getKhqr().setStaticImageObject(objectKey);
        events.publishEvent(new SettingsChangedEvent(EnumSet.of(SettingField.KHQR_STATIC_IMAGE)));
        return previous;
    }

    /** Stores the object key of the custom shop logo (null = reset to default). Returns the previous key. */
    @Transactional
    public String setShopLogo(String objectKey, String actor) {
        String previous = props.getContact().getLogoObject();
        setObjectKey(SettingField.SHOP_LOGO, objectKey, actor);
        props.getContact().setLogoObject(objectKey);
        events.publishEvent(new SettingsChangedEvent(EnumSet.of(SettingField.SHOP_LOGO)));
        return previous;
    }

    /** Stores the object key of a storefront side poster ("left", "right", or "right2"; null = reset to default). */
    @Transactional
    public String setSideBanner(String side, String objectKey, String actor) {
        String normalized = side == null ? "" : side.trim().toLowerCase();
        SettingField field;
        String previous;
        switch (normalized) {
            case "left" -> {
                field = SettingField.UI_SIDE_BANNER_LEFT;
                previous = props.getSideBannerLeftObject();
                setObjectKey(field, objectKey, actor);
                props.setSideBannerLeftObject(objectKey);
            }
            case "right" -> {
                field = SettingField.UI_SIDE_BANNER_RIGHT;
                previous = props.getSideBannerRightObject();
                setObjectKey(field, objectKey, actor);
                props.setSideBannerRightObject(objectKey);
            }
            case "right2" -> {
                field = SettingField.UI_SIDE_BANNER_RIGHT_2;
                previous = props.getSideBannerRight2Object();
                setObjectKey(field, objectKey, actor);
                props.setSideBannerRight2Object(objectKey);
            }
            default -> throw ApiException.badRequest("INVALID_SIDE", "side must be 'left', 'right', or 'right2'");
        }
        events.publishEvent(new SettingsChangedEvent(EnumSet.of(field)));
        return previous;
    }

    private void setObjectKey(SettingField field, String objectKey, String actor) {
        if (objectKey == null) {
            repository.deleteById(field.key());
        } else {
            AppSetting row = repository.findById(field.key()).orElseGet(AppSetting::new);
            row.setKey(field.key());
            row.setValue(objectKey);
            row.setUpdatedAt(clock.instant());
            row.setUpdatedBy(truncate(actor));
            repository.save(row);
        }
    }

    // ------------------------------------------------------------------ helpers

    private boolean apply(AppSetting row) {
        var field = SettingField.byKey(row.getKey());
        if (field.isEmpty()) {
            log.warn("Ignoring unknown saved setting '{}'", row.getKey());
            return false;
        }
        String value = row.getValue() == null ? "" : row.getValue();
        if (field.get().secret() && !value.isEmpty()) {
            try {
                value = crypto.decrypt(value);
            } catch (IllegalArgumentException e) {
                log.error("Saved secret '{}' cannot be decrypted (SETTINGS_ENCRYPTION_KEY / JWT_SECRET changed?): "
                        + "using the .env value, save it again in the admin MOP page", row.getKey());
                return false;
            }
        }
        try {
            field.get().write(props, value);
            return true;
        } catch (RuntimeException e) {
            log.warn("Ignoring invalid saved setting '{}': {}", row.getKey(), e.getMessage());
            return false;
        }
    }

    private static SettingField field(String key) {
        return SettingField.byKey(key)
                .orElseThrow(() -> ApiException.badRequest("UNKNOWN_SETTING", "Unknown setting: " + key));
    }

    static String mask(String secret) {
        if (secret.length() <= 8) return "••••";
        return "••••" + secret.substring(secret.length() - 4);
    }

    private static String truncate(String s) {
        if (s == null) return null;
        return s.length() > 150 ? s.substring(0, 150) : s;
    }
}
