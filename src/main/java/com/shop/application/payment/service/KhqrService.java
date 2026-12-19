package com.shop.application.payment.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.shop.application.storage.service.StorageService;
import com.shop.config.AppProperties;
import kh.gov.nbc.bakong_khqr.BakongKHQR;
import kh.gov.nbc.bakong_khqr.model.IndividualInfo;
import kh.gov.nbc.bakong_khqr.model.KHQRCurrency;
import kh.gov.nbc.bakong_khqr.model.KHQRData;
import kh.gov.nbc.bakong_khqr.model.KHQRResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Builds the payment QR image sent by the Telegram bot.
 * <ol>
 * <li>Dynamic KHQR (exact USD amount + order number) via the official Bakong
 * KHQR SDK,
 * rendered as PNG with ZXing, with shop name + amount printed under the
 * QR.</li>
 * <li>Fallback: the shop's static bank QR image (uploaded in Admin MOP / MinIO
 * or KHQR_STATIC_IMAGE_PATH).</li>
 * <li>Last resort: a generated card that shows the amount and asks the client
 * to contact the shop.</li>
 * </ol>
 */
@Slf4j
@Service
public class KhqrService {

    private static final Color KHQR_RED = new Color(0xE1, 0x23, 0x2E);
    private static final Color TEXT_DARK = new Color(0x19, 0x1A, 0x1F);
    private static final Color TEXT_MUTED = new Color(0x6B, 0x72, 0x80);

    private final AppProperties props;
    private final StorageService storage;

    @Autowired
    public KhqrService(AppProperties props, StorageService storage) {
        this.props = props;
        this.storage = storage;
    }

    /** Without object storage (tests). */
    public KhqrService(AppProperties props) {
        this(props, null);
    }

    public enum Kind {
        DYNAMIC, STATIC, NONE
    }

    /**
     * png = image to send; khqr = the KHQR payload and md5 = its md5 (only for
     * DYNAMIC: the md5 is what the
     * Bakong API uses to find the payment).
     */
    public record PaymentQr(Kind kind, byte[] png, String khqr, String md5) {
        public boolean dynamic() {
            return kind == Kind.DYNAMIC;
        }
    }

    /** KHQR string + md5 from the SDK. */
    public record Generated(String qr, String md5) {
    }

    public PaymentQr build(String orderNumber, BigDecimal amount, Instant expiresAt) {
        BigDecimal total = amount.setScale(2, RoundingMode.HALF_UP);
        var cfg = props.getKhqr();
        if (cfg.isDynamicConfigured()) {
            Optional<Generated> khqr = generateKhqr(orderNumber, total, expiresAt);
            if (khqr.isPresent()) {
                try {
                    return new PaymentQr(Kind.DYNAMIC, renderQr(khqr.get().qr(), total, orderNumber), khqr.get().qr(),
                            khqr.get().md5());
                } catch (Exception e) {
                    log.warn("Rendering KHQR image failed for {}: {}", orderNumber, e.getMessage());
                }
            }
        }
        Optional<byte[]> staticImage = staticImage();
        if (staticImage.isPresent())
            return new PaymentQr(Kind.STATIC, staticImage.get(), null, null);
        try {
            return new PaymentQr(Kind.NONE, renderPlaceholder(total, orderNumber), null, null);
        } catch (IOException e) {
            return new PaymentQr(Kind.NONE, new byte[0], null, null);
        }
    }

    /**
     * Re-renders an existing dynamic KHQR string as PNG (so an earlier scan stays
     * valid).
     */
    public PaymentQr render(String khqr, String md5, BigDecimal amount, String orderNumber) {
        BigDecimal total = amount.setScale(2, RoundingMode.HALF_UP);
        try {
            return new PaymentQr(Kind.DYNAMIC, renderQr(khqr, total, orderNumber), khqr, md5);
        } catch (Exception e) {
            log.warn("Re-rendering KHQR image failed for {}: {}", orderNumber, e.getMessage());
            return build(orderNumber, amount, null);
        }
    }

    /**
     * The shop's static bank QR: uploaded in the MOP page (object storage) or
     * KHQR_STATIC_IMAGE_PATH.
     */
    public Optional<byte[]> staticImage() {
        var cfg = props.getKhqr();
        String key = cfg.getStaticImageObject();
        if (storage != null && key != null && !key.isBlank()) {
            try {
                Optional<byte[]> bytes = storage.getBytes(key);
                if (bytes.isPresent())
                    return bytes;
                log.warn("Static KHQR image {} not found in object storage", key);
            } catch (Exception e) {
                log.warn("Cannot read the static KHQR image from object storage: {}", e.getMessage());
            }
        }
        if (cfg.getStaticImagePath() != null && !cfg.getStaticImagePath().isBlank()) {
            try {
                return Optional.of(Files.readAllBytes(Path.of(cfg.getStaticImagePath())));
            } catch (IOException e) {
                log.warn("Cannot read KHQR_STATIC_IMAGE_PATH {}: {}", cfg.getStaticImagePath(), e.getMessage());
            }
        }
        return Optional.empty();
    }

    public boolean hasStaticImage() {
        var cfg = props.getKhqr();
        return (cfg.getStaticImageObject() != null && !cfg.getStaticImageObject().isBlank())
                || (cfg.getStaticImagePath() != null && !cfg.getStaticImagePath().isBlank());
    }

    /**
     * Generates the EMV KHQR string (and its md5) with the SDK; empty on any SDK
     * error.
     */
    public Optional<Generated> generateKhqr(String orderNumber, BigDecimal amount, Instant expiresAt) {
        var cfg = props.getKhqr();
        try {
            IndividualInfo info = new IndividualInfo();
            info.setBakongAccountId(cfg.getBakongAccountId().trim());
            info.setMerchantName(limit(firstNonBlank(cfg.getMerchantName(), props.getShopName()), 25));
            info.setMerchantCity(limit(firstNonBlank(cfg.getMerchantCity(), "Phnom Penh"), 15));
            info.setCurrency(KHQRCurrency.USD);
            info.setAmount(amount.doubleValue());
            info.setBillNumber(limit(orderNumber, 25));
            info.setStoreLabel(limit(props.getShopName(), 25));
            if (expiresAt != null && expiresAt.isAfter(Instant.now())) {
                info.setExpirationTimestamp(expiresAt.toEpochMilli());
            }
            KHQRResponse<KHQRData> response = BakongKHQR.generateIndividual(info);
            if (response != null && response.getKHQRStatus() != null && response.getKHQRStatus().getCode() == 0
                    && response.getData() != null && response.getData().getQr() != null) {
                String md5 = response.getData().getMd5();
                if (md5 == null || md5.isBlank())
                    md5 = md5Hex(response.getData().getQr());
                return Optional.of(new Generated(response.getData().getQr(), md5.toLowerCase()));
            }
            log.warn("KHQR SDK returned an error for {}: {}", orderNumber,
                    response == null ? "null" : response.getKHQRStatus());
        } catch (Exception e) {
            log.warn("KHQR generation failed for {}: {}", orderNumber, e.getMessage());
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------ rendering

    byte[] renderQr(String payload, BigDecimal amount, String orderNumber) throws WriterException, IOException {
        int width = 640;
        int qrSize = 520;
        int header = 84;
        int footer = 190;
        int height = header + 40 + qrSize + footer;

        BitMatrix matrix = new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, qrSize, qrSize,
                Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 1,
                        EncodeHintType.CHARACTER_SET, "UTF-8"));

        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas(img);

        g.setColor(KHQR_RED);
        g.fillRect(0, 0, width, header);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 40));
        centered(g, "KHQR", width, 58);

        int qrX = (width - qrSize) / 2;
        int qrY = header + 30;
        g.setColor(Color.BLACK);
        for (int x = 0; x < matrix.getWidth(); x++) {
            for (int y = 0; y < matrix.getHeight(); y++) {
                if (matrix.get(x, y))
                    g.fillRect(qrX + x, qrY + y, 1, 1);
            }
        }

        int textTop = qrY + qrSize + 24;
        g.setColor(new Color(0xE5, 0xE7, 0xEB));
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] { 8f, 8f }, 0f));
        g.drawLine(40, textTop, width - 40, textTop);

        g.setColor(TEXT_DARK);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 30));
        centered(g, limit(props.getShopName(), 32), width, textTop + 48);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 52));
        centered(g, "$ " + amount.toPlainString(), width, textTop + 110);
        g.setColor(TEXT_MUTED);
        g.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 24));
        centered(g, "Order " + orderNumber, width, textTop + 150);
        g.dispose();
        return png(img);
    }

    byte[] renderPlaceholder(BigDecimal amount, String orderNumber) throws IOException {
        int width = 640;
        int height = 480;
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas(img);
        g.setColor(new Color(0x19, 0x1A, 0x1F));
        g.fill(new RoundRectangle2D.Float(20, 20, width - 40, height - 40, 36, 36));
        g.setColor(new Color(0xFF, 0x6D, 0x33));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 30));
        centered(g, limit(props.getShopName(), 32), width, 110);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 64));
        centered(g, "$ " + amount.toPlainString(), width, 230);
        g.setColor(new Color(0x9C, 0xA3, 0xAF));
        g.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 26));
        centered(g, "Order " + orderNumber, width, 290);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 22));
        centered(g, "Please contact the shop for payment details", width, 380);
        g.dispose();
        return png(img);
    }

    private static Graphics2D canvas(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        return g;
    }

    private static void centered(Graphics2D g, String text, int width, int baseline) {
        FontMetrics fm = g.getFontMetrics();
        g.drawString(text, (width - fm.stringWidth(text)) / 2, baseline);
    }

    private static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    /** Same as the SDK: md5 of the full KHQR string, lowercase hex. */
    static String md5Hex(String s) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("MD5")
                    .digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(d);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String limit(String s, int max) {
        if (s == null)
            return "";
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }
}
