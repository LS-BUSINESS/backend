package com.shop.application.telegram.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.shop.application.order.entity.Order;
import com.shop.application.order.entity.OrderItem;
import com.shop.application.order.entity.SellingMode;
import com.shop.application.storage.service.StorageService;
import com.shop.config.AppProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.color.ColorSpace;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ColorConvertOp;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Generates a standard monochrome (black-and-white) POS-style PNG payment receipt
 * with grayscale shop logo, ABA Bank (KHQR) payment details, itemized order lines,
 * totals, and a scannable order-tracking QR code.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReceiptImageService {

    private static final int WIDTH = 760;
    private static final int MARGIN_X = 40;
    private static final int MARGIN_Y = 32;
    private static final int PAD_X = 44;

    private static final Color BG = new Color(238, 238, 238);
    private static final Color PAPER = Color.WHITE;
    private static final Color BLACK = new Color(17, 17, 17);
    private static final Color DARK = new Color(55, 55, 55);
    private static final Color GRAY = new Color(115, 115, 115);
    private static final Color LIGHT_LINE = new Color(205, 205, 205);

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final StorageService storage;
    private final AppProperties props;
    private final Clock clock;

    /** Renders the completed order receipt as a PNG byte array (empty array on error). */
    public byte[] render(Order order, String trackingUrl) {
        try {
            List<OrderItem> items = order.getItems() == null ? List.of() : order.getItems();
            boolean hasDiscount = order.getDiscount() != null && order.getDiscount().compareTo(BigDecimal.ZERO) > 0;
            boolean hasQr = trackingUrl != null && !trackingUrl.isBlank();
            BufferedImage logo = loadGrayscaleLogo();

            // Compute exact dynamic height based on item count & optional sections
            int logoSize = 84;
            int paperHeight = 36;
            paperHeight += (logo != null) ? (logoSize + 44) : 24; // reserved logo badge + gap to brand baseline
            paperHeight += 38 + 24 + 34;      // brand, address, contact, rule gap
            paperHeight += 24 + 18 + 32;      // PAYMENT RECEIPT header
            paperHeight += 7 * 29 + 6 + 24;   // 7 metadata rows + rule
            paperHeight += 12 + 26;           // table header
            paperHeight += Math.max(1, items.size()) * 60; // items
            paperHeight += 28 + 29 + (hasDiscount ? 29 : 0) + 4 + 34 + 16 + 28; // totals
            if (hasQr) paperHeight += 128 + 24 + 20; // QR + caption
            paperHeight += 26 + 22 + 42;      // footer + bottom margin

            int totalHeight = paperHeight + MARGIN_Y * 2;
            BufferedImage canvas = new BufferedImage(WIDTH, totalHeight, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = canvas.createGraphics();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);

                // Outer background
                g.setColor(BG);
                g.fillRect(0, 0, WIDTH, totalHeight);

                int px = MARGIN_X;
                int py = MARGIN_Y;
                int pw = WIDTH - MARGIN_X * 2;
                int ph = paperHeight;

                // White receipt paper
                g.setColor(PAPER);
                g.fillRect(px, py, pw, ph);
                g.setColor(new Color(210, 210, 210));
                g.drawRect(px, py, pw, ph);

                // Serrated thermal paper top & bottom edges
                drawSerratedEdge(g, px, py, pw, true);
                drawSerratedEdge(g, px, py + ph, pw, false);

                Font fBrand = new Font("DejaVu Sans", Font.BOLD, 32);
                Font fTitle = new Font("DejaVu Sans Mono", Font.BOLD, 18);
                Font fSub = new Font("DejaVu Sans Mono", Font.PLAIN, 15);
                Font fMono = new Font("DejaVu Sans Mono", Font.PLAIN, 16);
                Font fMonoB = new Font("DejaVu Sans Mono", Font.BOLD, 16);
                Font fItem = new Font("DejaVu Sans", Font.BOLD, 17);
                Font fItemSub = new Font("DejaVu Sans Mono", Font.PLAIN, 14);
                Font fTotal = new Font("DejaVu Sans Mono", Font.BOLD, 24);
                Font fSmall = new Font("DejaVu Sans Mono", Font.PLAIN, 13);

                int leftX = px + PAD_X;
                int rightX = px + pw - PAD_X;
                int y = py + 36;

                // Centered monochrome shop logo badge with reserved spacing
                if (logo != null) {
                    drawLogoBadge(g, logo, WIDTH / 2, y, logoSize);
                    y += logoSize + 44; // 84px badge + 20px visual gap above 24px brand ascent
                } else {
                    y += 24;
                }

                // Shop header
                String shopName = props.getShopName() == null || props.getShopName().isBlank()
                        ? "LS BEAUTY" : props.getShopName().trim().toUpperCase();
                drawCentered(g, shopName, y, fBrand, BLACK);
                y += 38;

                String address = props.getContact().getAddress();
                if (address != null && !address.isBlank()) {
                    drawCentered(g, address.trim(), y, fSub, DARK);
                }
                y += 24;

                String phone = props.getContact().getPhone();
                String site = props.site().replaceFirst("^https?://", "");
                String contactLine = (phone != null && !phone.isBlank())
                        ? "Tel: " + phone.trim() + "  |  " + site
                        : site;
                drawCentered(g, contactLine, y, fSub, DARK);
                y += 34;

                drawDoubleRule(g, leftX, rightX, y);
                y += 24;
                drawCentered(g, "PAYMENT RECEIPT", y, fTitle, BLACK);
                y += 18;
                drawDoubleRule(g, leftX, rightX, y);
                y += 32;

                // Order metadata
                Instant paidAt = order.getConfirmedAt() != null ? order.getConfirmedAt() : clock.instant();
                String dateStr = DATE_FMT.format(paidAt.atZone(props.zone()));
                String modeLabel = order.getMode() == SellingMode.WHOLESALE ? "Wholesale" : "Retail";
                boolean isBakongAuto = order.getConfirmedBy() != null
                        && order.getConfirmedBy().toLowerCase().contains("bakong");
                String paymentMethod = isBakongAuto ? "Bakong KHQR" : "ABA Bank (KHQR)";

                y = drawMetaRow(g, leftX, rightX, y, "Receipt No:", "#" + order.getOrderNumber(), fMono, fMonoB);
                y = drawMetaRow(g, leftX, rightX, y, "Date:", dateStr, fMono, fMono);
                y = drawMetaRow(g, leftX, rightX, y, "Customer:", safe(order.getCustomerName()), fMono, fMono);
                y = drawMetaRow(g, leftX, rightX, y, "Phone:", safe(order.getPhone()), fMono, fMono);
                y = drawMetaRow(g, leftX, rightX, y, "Order Type:", modeLabel, fMono, fMono);
                y = drawMetaRow(g, leftX, rightX, y, "Payment:", paymentMethod, fMono, fMonoB);
                y = drawMetaRow(g, leftX, rightX, y, "Status:", "PAID", fMono, fMonoB);

                y += 6;
                drawDashedRule(g, leftX, rightX, y);
                y += 24;

                // Items header
                g.setFont(fMonoB);
                g.setColor(BLACK);
                g.drawString("ITEM", leftX, y);
                g.drawString("QTY", rightX - 200, y);
                drawRight(g, "AMOUNT", rightX, y, fMonoB, BLACK);
                y += 12;
                g.setColor(BLACK);
                g.drawLine(leftX, y, rightX, y);
                y += 26;

                // Itemized rows
                String unitLabel = order.getMode() == SellingMode.WHOLESALE ? "box" : "pcs";
                int totalQty = 0;
                for (OrderItem item : items) {
                    totalQty += item.getQty();
                    String name = fitText(g, safe(item.getProductName()), fItem, 370);
                    g.setFont(fItem);
                    g.setColor(BLACK);
                    g.drawString(name, leftX, y);

                    g.setFont(fMono);
                    g.setColor(DARK);
                    g.drawString("x" + item.getQty(), rightX - 198, y);

                    drawRight(g, money(item.getSubtotal()), rightX, y, fMonoB, BLACK);
                    y += 22;

                    String sub = "@ " + money(item.getUnitPrice()) + " / " + unitLabel;
                    g.setFont(fItemSub);
                    g.setColor(GRAY);
                    g.drawString(sub, leftX, y);
                    y += 38;
                }

                drawDashedRule(g, leftX, rightX, y);
                y += 28;

                // Totals
                String qtyLabel = totalQty + (totalQty == 1 ? " item" : " items");
                y = drawMetaRow(g, leftX, rightX, y, "Subtotal (" + qtyLabel + ")", money(order.getSubtotal()), fMono, fMono);
                if (hasDiscount) {
                    y = drawMetaRow(g, leftX, rightX, y, "Discount", "-" + money(order.getDiscount()), fMono, fMono);
                }

                y += 4;
                drawDoubleRule(g, leftX, rightX, y);
                y += 34;

                g.setFont(fTotal);
                g.setColor(BLACK);
                g.drawString("TOTAL PAID", leftX, y);
                drawRight(g, money(order.getTotal()) + " USD", rightX, y, fTotal, BLACK);
                y += 16;

                drawDoubleRule(g, leftX, rightX, y);
                y += 28;

                // Real scannable order-tracking QR code
                if (hasQr) {
                    int qrSize = 128;
                    BufferedImage qrImg = renderQr(trackingUrl, qrSize);
                    if (qrImg != null) {
                        int qx = (WIDTH - qrSize) / 2;
                        g.setColor(BLACK);
                        g.drawRect(qx - 6, y - 6, qrSize + 11, qrSize + 11);
                        g.drawImage(qrImg, qx, y, qrSize, qrSize, null);
                        y += qrSize + 24;
                        drawCentered(g, "Scan to view order status", y, fSmall, DARK);
                        y += 20;
                    }
                }

                drawDashedRule(g, leftX, rightX, y);
                y += 26;
                drawCentered(g, "Thank you for shopping with " + props.getShopName() + "!", y, fMonoB, BLACK);
                y += 22;
                drawCentered(g, "Please keep this receipt for your records.", y, fSmall, GRAY);
            } finally {
                g.dispose();
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(canvas, "PNG", out);
            return out.toByteArray();
        } catch (Exception e) {
            log.warn("Failed to render PNG receipt for {}: {}", order.getOrderNumber(), e.getMessage());
            return new byte[0];
        }
    }

    private BufferedImage loadGrayscaleLogo() {
        try {
            BufferedImage raw = null;
            String customKey = props.getContact().getLogoObject();
            if (storage != null && customKey != null && !customKey.isBlank()) {
                var bytes = storage.getBytes(customKey);
                if (bytes.isPresent()) {
                    raw = ImageIO.read(new ByteArrayInputStream(bytes.get()));
                }
            }
            if (raw == null) {
                try (InputStream in = getClass().getResourceAsStream("/receipt/ls.png")) {
                    if (in != null) raw = ImageIO.read(in);
                }
            }
            if (raw == null) return null;

            BufferedImage rgb = new BufferedImage(raw.getWidth(), raw.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, raw.getWidth(), raw.getHeight());
            g.drawImage(raw, 0, 0, null);
            g.dispose();

            ColorConvertOp op = new ColorConvertOp(ColorSpace.getInstance(ColorSpace.CS_GRAY), null);
            return op.filter(rgb, null);
        } catch (Exception e) {
            log.debug("Could not load receipt logo: {}", e.getMessage());
            return null;
        }
    }

    private static BufferedImage renderQr(String content, int size) {
        try {
            Map<EncodeHintType, Object> hints = Map.of(
                    EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M,
                    EncodeHintType.MARGIN, 1);
            BitMatrix matrix = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints);
            BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    img.setRGB(x, y, matrix.get(x, y) ? BLACK.getRGB() : Color.WHITE.getRGB());
                }
            }
            return img;
        } catch (Exception e) {
            return null;
        }
    }

    private static void drawLogoBadge(Graphics2D g, BufferedImage logo, int centerX, int topY, int size) {
        int lx = centerX - size / 2;
        int arc = 22;
        RoundRectangle2D.Double clip = new RoundRectangle2D.Double(lx, topY, size, size, arc, arc);

        // White backing behind badge
        g.setColor(PAPER);
        g.fill(clip);

        // Aspect-ratio-preserving center-crop ("cover") so any uploaded logo fits cleanly without stretching
        int imgW = Math.max(1, logo.getWidth());
        int imgH = Math.max(1, logo.getHeight());
        double scale = Math.max((double) size / imgW, (double) size / imgH);
        int drawW = (int) Math.round(imgW * scale);
        int drawH = (int) Math.round(imgH * scale);
        int drawX = lx + (size - drawW) / 2;
        int drawY = topY + (size - drawH) / 2;

        Shape prevClip = g.getClip();
        g.setClip(clip);
        g.drawImage(logo, drawX, drawY, drawW, drawH, null);
        g.setClip(prevClip);

        // Subtle rounded border
        g.setColor(LIGHT_LINE);
        g.setStroke(new BasicStroke(1.5f));
        g.draw(new RoundRectangle2D.Double(lx, topY, size, size, arc, arc));
        g.setStroke(new BasicStroke(1f));
    }

    private static void drawSerratedEdge(Graphics2D g, int x, int y, int width, boolean top) {
        int toothW = 16;
        int toothH = 8;
        g.setColor(BG);
        for (int tx = x; tx + toothW <= x + width; tx += toothW) {
            int[] xs = {tx, tx + toothW / 2, tx + toothW};
            int[] ys = top ? new int[]{y, y + toothH, y} : new int[]{y, y - toothH, y};
            g.fillPolygon(xs, ys, 3);
        }
    }

    private static void drawDoubleRule(Graphics2D g, int x1, int x2, int y) {
        g.setColor(BLACK);
        g.setStroke(new BasicStroke(2f));
        g.drawLine(x1, y, x2, y);
        g.setStroke(new BasicStroke(1f));
        g.drawLine(x1, y + 5, x2, y + 5);
    }

    private static void drawDashedRule(Graphics2D g, int x1, int x2, int y) {
        g.setColor(GRAY);
        g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{8f, 6f}, 0f));
        g.drawLine(x1, y, x2, y);
        g.setStroke(new BasicStroke(1f));
    }

    private static int drawMetaRow(Graphics2D g, int leftX, int rightX, int y,
                                   String label, String value, Font labelFont, Font valueFont) {
        g.setFont(labelFont);
        g.setColor(DARK);
        g.drawString(label, leftX, y);
        drawRight(g, value, rightX, y, valueFont, BLACK);
        return y + 29;
    }

    private static void drawCentered(Graphics2D g, String text, int y, Font font, Color color) {
        g.setFont(font);
        g.setColor(color);
        FontMetrics fm = g.getFontMetrics();
        int x = (WIDTH - fm.stringWidth(text)) / 2;
        g.drawString(text, x, y);
    }

    private static void drawRight(Graphics2D g, String text, int rightX, int y, Font font, Color color) {
        g.setFont(font);
        g.setColor(color);
        FontMetrics fm = g.getFontMetrics();
        g.drawString(text, rightX - fm.stringWidth(text), y);
    }

    private static String fitText(Graphics2D g, String text, Font font, int maxWidth) {
        FontMetrics fm = g.getFontMetrics(font);
        if (fm.stringWidth(text) <= maxWidth) return text;
        String t = text;
        while (t.length() > 1 && fm.stringWidth(t + "…") > maxWidth) {
            t = t.substring(0, t.length() - 1);
        }
        return t.trim() + "…";
    }

    private static String money(BigDecimal amount) {
        if (amount == null) return "$0.00";
        return String.format("$%.2f", amount);
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
