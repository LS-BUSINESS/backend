package com.shop.application.settings.dto;

import com.shop.common.ApiException;
import com.shop.config.AppProperties;

import java.util.Arrays;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Every setting the admin can change on the "Mode of Operation" (MOP) page.
 * Each one maps onto a field of {@link AppProperties}; a saved value overrides
 * the .env value at runtime.
 */
public enum SettingField {

    CONTACT_PHONE("contact.phone", Section.CONTACT, Type.TEXT,
            p -> p.getContact().getPhone(), (p, v) -> p.getContact().setPhone(v)),
    CONTACT_ADDRESS("contact.address", Section.CONTACT, Type.TEXT,
            p -> p.getContact().getAddress(), (p, v) -> p.getContact().setAddress(v)),
    SHOP_LOGO("shop.logo", Section.CONTACT, Type.OBJECT_KEY,
            p -> p.getContact().getLogoObject(), (p, v) -> p.getContact().setLogoObject(v)),

    SOCIAL_FACEBOOK("social.facebook", Section.SOCIAL, Type.URL,
            p -> p.getContact().getFacebook(), (p, v) -> p.getContact().setFacebook(v)),
    SOCIAL_INSTAGRAM("social.instagram", Section.SOCIAL, Type.URL,
            p -> p.getContact().getInstagram(), (p, v) -> p.getContact().setInstagram(v)),
    SOCIAL_TELEGRAM("social.telegram", Section.SOCIAL, Type.URL,
            p -> p.getContact().getTelegram(), (p, v) -> p.getContact().setTelegram(v)),
    SOCIAL_TIKTOK("social.tiktok", Section.SOCIAL, Type.URL,
            p -> p.getContact().getTiktok(), (p, v) -> p.getContact().setTiktok(v)),

    TELEGRAM_BOT_TOKEN("telegram.botToken", Section.TELEGRAM, Type.BOT_TOKEN,
            p -> p.getTelegram().getBotToken(), (p, v) -> p.getTelegram().setBotToken(v)),
    TELEGRAM_BOT_USERNAME("telegram.botUsername", Section.TELEGRAM, Type.USERNAME,
            p -> p.getTelegram().getBotUsername(), (p, v) -> p.getTelegram().setBotUsername(v)),
    TELEGRAM_OWNER_CHAT_IDS("telegram.ownerChatIds", Section.TELEGRAM, Type.CHAT_IDS,
            p -> p.getTelegram().getOwnerChatIds(), (p, v) -> p.getTelegram().setOwnerChatIds(v)),
    TELEGRAM_ADMIN_CHANNEL_ID("telegram.adminChannelId", Section.TELEGRAM, Type.CHAT_ID,
            p -> p.getTelegram().getAdminChannelId(), (p, v) -> p.getTelegram().setAdminChannelId(v)),

    BAKONG_ACCOUNT_ID("bakong.accountId", Section.PAYMENT, Type.BAKONG_ACCOUNT,
            p -> p.getKhqr().getBakongAccountId(), (p, v) -> p.getKhqr().setBakongAccountId(v)),
    BAKONG_MERCHANT_NAME("bakong.merchantName", Section.PAYMENT, Type.TEXT,
            p -> p.getKhqr().getMerchantName(), (p, v) -> p.getKhqr().setMerchantName(v)),
    BAKONG_MERCHANT_CITY("bakong.merchantCity", Section.PAYMENT, Type.TEXT,
            p -> p.getKhqr().getMerchantCity(), (p, v) -> p.getKhqr().setMerchantCity(v)),
    BAKONG_API_TOKEN("bakong.apiToken", Section.PAYMENT, Type.API_TOKEN,
            p -> p.getKhqr().getBakongApiToken(), (p, v) -> p.getKhqr().setBakongApiToken(v)),
    BAKONG_AUTO_CHECK("bakong.autoCheck", Section.PAYMENT, Type.BOOLEAN,
            p -> String.valueOf(p.getKhqr().isAutoCheck()),
            (p, v) -> p.getKhqr().setAutoCheck(Boolean.parseBoolean(v))),
    BAKONG_CHECK_INTERVAL("bakong.checkIntervalSeconds", Section.PAYMENT, Type.INTERVAL,
            p -> String.valueOf(p.getKhqr().getCheckIntervalSeconds()),
            (p, v) -> p.getKhqr().setCheckIntervalSeconds(Integer.parseInt(v))),
    /** Set only through the image upload endpoint. */
    KHQR_STATIC_IMAGE("khqr.staticImage", Section.PAYMENT, Type.OBJECT_KEY,
            p -> p.getKhqr().getStaticImageObject(), (p, v) -> p.getKhqr().setStaticImageObject(v)),
    KHQR_PAYMENT_LINK("khqr.paymentLink", Section.PAYMENT, Type.URL,
            p -> p.getKhqr().getPaymentLink(), (p, v) -> p.getKhqr().setPaymentLink(v)),

    UI_TEMPLATE("ui.template", Section.APPEARANCE, Type.UI_TEMPLATE,
            AppProperties::getUiTemplate, AppProperties::setUiTemplate),
    UI_TEMPLATE_STARTS_AT("ui.templateStartsAt", Section.APPEARANCE, Type.LOCAL_DATETIME,
            AppProperties::getUiTemplateStartsAt, AppProperties::setUiTemplateStartsAt),
    UI_TEMPLATE_ENDS_AT("ui.templateEndsAt", Section.APPEARANCE, Type.LOCAL_DATETIME,
            AppProperties::getUiTemplateEndsAt, AppProperties::setUiTemplateEndsAt),
    UI_INTRO("ui.intro", Section.APPEARANCE, Type.UI_INTRO,
            AppProperties::getUiIntro, AppProperties::setUiIntro),
    UI_SIDE_BANNERS_ENABLED("ui.sideBannersEnabled", Section.APPEARANCE, Type.BOOLEAN,
            p -> String.valueOf(p.isSideBannersEnabled()),
            (p, v) -> p.setSideBannersEnabled(Boolean.parseBoolean(v))),
    UI_SIDE_BANNER_LEFT("ui.sideBannerLeft", Section.APPEARANCE, Type.OBJECT_KEY,
            AppProperties::getSideBannerLeftObject, AppProperties::setSideBannerLeftObject),
    UI_SIDE_BANNER_RIGHT("ui.sideBannerRight", Section.APPEARANCE, Type.OBJECT_KEY,
            AppProperties::getSideBannerRightObject, AppProperties::setSideBannerRightObject),
    UI_SIDE_BANNER_RIGHT_2("ui.sideBannerRight2", Section.APPEARANCE, Type.OBJECT_KEY,
            AppProperties::getSideBannerRight2Object, AppProperties::setSideBannerRight2Object),
    UI_SIDE_BANNER_LEFT_LINK("ui.sideBannerLeftLink", Section.APPEARANCE, Type.LINK,
            AppProperties::getSideBannerLeftLink, AppProperties::setSideBannerLeftLink),
    UI_SIDE_BANNER_RIGHT_LINK("ui.sideBannerRightLink", Section.APPEARANCE, Type.LINK,
            AppProperties::getSideBannerRightLink, AppProperties::setSideBannerRightLink),
    UI_SIDE_BANNER_RIGHT_2_LINK("ui.sideBannerRight2Link", Section.APPEARANCE, Type.LINK,
            AppProperties::getSideBannerRight2Link, AppProperties::setSideBannerRight2Link),
    UI_SIDE_BANNER_LEFT_ITEMS("ui.sideBannerLeftItems", Section.APPEARANCE, Type.JSON_ARRAY,
            AppProperties::getSideBannerLeftItems, AppProperties::setSideBannerLeftItems),
    UI_SIDE_BANNER_RIGHT_ITEMS("ui.sideBannerRightItems", Section.APPEARANCE, Type.JSON_ARRAY,
            AppProperties::getSideBannerRightItems, AppProperties::setSideBannerRightItems),
    SHOP_BUY_ENABLED("shop.buyEnabled", Section.PAYMENT, Type.BOOLEAN,
            p -> String.valueOf(p.isBuyEnabled()),
            (p, v) -> p.setBuyEnabled(Boolean.parseBoolean(v))),
    SECURITY_BLOCKED_IPS("security.blockedIps", Section.SECURITY, Type.TEXT,
            AppProperties::getBlockedAdminIps, AppProperties::setBlockedAdminIps);

    public enum Section {
        CONTACT, SOCIAL, TELEGRAM, PAYMENT, APPEARANCE, SECURITY
    }

    public enum Type {
        TEXT, URL, LINK, USERNAME, CHAT_ID, CHAT_IDS, BAKONG_ACCOUNT, BOOLEAN, INTERVAL, BOT_TOKEN, API_TOKEN, OBJECT_KEY, UI_TEMPLATE, UI_INTRO, LOCAL_DATETIME, JSON_ARRAY;

        public boolean secret() {
            return this == BOT_TOKEN || this == API_TOKEN;
        }
    }

    private final String key;
    private final Section section;
    private final Type type;
    private final Function<AppProperties, String> getter;
    private final BiConsumer<AppProperties, String> setter;

    SettingField(String key, Section section, Type type, Function<AppProperties, String> getter,
            BiConsumer<AppProperties, String> setter) {
        this.key = key;
        this.section = section;
        this.type = type;
        this.getter = getter;
        this.setter = setter;
    }

    public String key() {
        return key;
    }

    public Section section() {
        return section;
    }

    public Type type() {
        return type;
    }

    public boolean secret() {
        return type.secret();
    }

    public String read(AppProperties props) {
        return getter.apply(props);
    }

    public void write(AppProperties props, String value) {
        setter.accept(props, value);
    }

    public static Optional<SettingField> byKey(String key) {
        return Arrays.stream(values()).filter(f -> f.key.equals(key)).findFirst();
    }

    /**
     * Validates and normalises an admin-entered value. Blank means "empty" (e.g.
     * hide a social link).
     */
    public String normalize(String raw) {
        String v = raw == null ? "" : raw.trim();
        switch (type) {
            case TEXT -> {
                if (v.length() > 200)
                    throw invalid("at most 200 characters");
            }
            case URL -> {
                if (!v.isEmpty() && !v.matches("(?i)https?://[^\\s<>\"]{1,290}")) {
                    throw invalid("must be a link starting with https://");
                }
            }
            case LINK -> {
                if (!v.isEmpty() && !v.matches("(?i)(https?://[^\\s<>\"]{1,290}|/[^\\s<>\"]{0,290})")) {
                    throw invalid("must be a relative path (/products) or https:// link");
                }
            }
            case USERNAME -> {
                if (!v.isEmpty() && !v.matches("@?[A-Za-z0-9_]{5,32}"))
                    throw invalid("must be a Telegram username");
                if (v.startsWith("@"))
                    v = v.substring(1);
            }
            case CHAT_ID -> {
                if (!v.isEmpty() && !v.matches("-?\\d{1,20}")) {
                    throw invalid("must be a numeric chat id such as -1001234567890");
                }
            }
            case CHAT_IDS -> {
                v = String.join(",", Arrays.stream(v.split("[,\\s]+")).filter(s -> !s.isBlank()).toList());
                if (!v.isEmpty() && !v.matches("-?\\d{1,20}(,-?\\d{1,20}){0,19}")) {
                    throw invalid("must be numeric chat ids separated by commas");
                }
            }
            case BAKONG_ACCOUNT -> {
                if (!v.isEmpty() && !v.matches("[A-Za-z0-9_.\\-]{1,40}@[A-Za-z0-9_\\-]{1,20}")) {
                    throw invalid("must look like name@bank");
                }
            }
            case BOOLEAN -> {
                if (!v.equals("true") && !v.equals("false"))
                    throw invalid("must be true or false");
            }
            case INTERVAL -> {
                if (!v.matches("[123]"))
                    throw invalid("must be 1, 2 or 3 seconds");
            }
            case BOT_TOKEN -> {
                if (!v.isEmpty() && !v.matches("\\d{5,15}:[A-Za-z0-9_-]{30,64}")) {
                    throw invalid("does not look like a bot token from @BotFather");
                }
            }
            case API_TOKEN -> {
                if (v.length() > 4000 || v.matches(".*\\s.*"))
                    throw invalid("is not a valid token");
            }
            case OBJECT_KEY -> throw invalid("is changed by uploading an image");
            case UI_TEMPLATE -> {
                v = v.isEmpty() || v.equalsIgnoreCase("default") ? "none" : v.toLowerCase();
                if (!v.matches("none|christmas|new-year-2027|khmer-new-year")) {
                    throw invalid("must be one of: none (default), khmer-new-year, christmas, new-year-2027");
                }
            }
            case UI_INTRO -> {
                v = v.isEmpty() ? "floral" : v.toLowerCase();
                if (!v.matches("none|floral|line|cream|serum|compact|lipstick|silk|lotus|angkor|mosaic")) {
                    throw invalid("is not a known intro");
                }
            }
            case LOCAL_DATETIME -> {
                if (!v.isEmpty() && !v.matches("\\d{4}-\\d{2}-\\d{2}(T\\d{2}:\\d{2}(:\\d{2})?)?")) {
                    throw invalid("must be YYYY-MM-DD or YYYY-MM-DDTHH:mm (Asia/Phnom_Penh)");
                }
            }
            case JSON_ARRAY -> {
                if (v.length() > 16000) {
                    throw invalid("is too large");
                }
                if (!v.isEmpty() && (!v.startsWith("[") || !v.endsWith("]"))) {
                    throw invalid("must be a JSON array");
                }
            }
        }
        return v;
    }

    private ApiException invalid(String why) {
        return ApiException.badRequest("INVALID_SETTING", key + " " + why);
    }
}
