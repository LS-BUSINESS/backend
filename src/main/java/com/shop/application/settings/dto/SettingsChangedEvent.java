package com.shop.application.settings.dto;

import java.util.Set;

/** Published after MOP settings were saved (and applied in memory). */
public record SettingsChangedEvent(Set<SettingField> fields) {

    public boolean any(SettingField.Section section) {
        return fields.stream().anyMatch(f -> f.section() == section);
    }

    public boolean contains(SettingField field) {
        return fields.contains(field);
    }
}
