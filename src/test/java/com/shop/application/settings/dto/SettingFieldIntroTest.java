package com.shop.application.settings.dto;

import com.shop.common.ApiException;
import com.shop.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SettingFieldIntroTest {

    @ParameterizedTest
    @ValueSource(strings = {"none", "floral", "line", "cream", "serum", "compact", "lipstick", "silk", "lotus", "angkor", "mosaic"})
    void acceptsEveryIntro(String id) {
        AppProperties props = new AppProperties();
        SettingField field = SettingField.byKey("ui.intro").orElseThrow();
        field.write(props, field.normalize(id));
        assertThat(props.getUiIntro()).isEqualTo(id);
    }

    @Test
    void blankMeansTheDefaultIntro() {
        assertThat(SettingField.UI_INTRO.normalize(" ")).isEqualTo("floral");
    }

    @Test
    void rejectsUnknownIntro() {
        assertThatThrownBy(() -> SettingField.UI_INTRO.normalize("fireworks")).isInstanceOf(ApiException.class);
    }
}
