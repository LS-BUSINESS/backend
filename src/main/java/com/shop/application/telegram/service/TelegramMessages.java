package com.shop.application.telegram.service;

import com.shop.config.AppProperties;
import com.shop.application.order.entity.Order;
import com.shop.application.order.entity.OrderItem;
import com.shop.application.order.entity.OrderStatus;
import com.shop.application.order.entity.SellingMode;
import com.shop.application.payment.service.KhqrService;
import com.shop.application.stats.service.StatsService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * All bot texts. Client messages are written in Khmer first with an English
 * line underneath.
 * Uses Telegram HTML parse mode; every user-provided value is escaped.
 */
@Component
@RequiredArgsConstructor
public class TelegramMessages {

    /** Telegram caption limit is 1024 characters. */
    private static final int CAPTION_LIMIT = 1000;
    private static final int MAX_ITEMS_IN_CAPTION = 8;

    private final AppProperties props;

    // ------------------------------------------------------------------ client

    public String welcome() {
        return "🌸 សូមស្វាគមន៍មកកាន់ <b>" + esc(props.getShopName()) + "</b>!\n"
                + "Welcome to <b>" + esc(props.getShopName()) + "</b>!\n\n"
                + "🛍 ទិញទំនិញនៅលើគេហទំព័ររបស់យើង ហើយបង់ប្រាក់តាមរយៈ KHQR នៅទីនេះ។\n"
                + "Shop on our website, then pay with KHQR right here.\n\n"
                + "🔗 " + esc(props.site()) + "\n\n"
                + "/status — ស្ថានភាពការបញ្ជាទិញចុងក្រោយ / latest order status";
    }

    /**
     * Invoice under the KHQR payment photo: items, subtotal / discount, TOTAL, then
     * how to pay.
     * autoCheck = the payment is detected automatically (no "Mark as paid" button).
     */
    public String paymentCaption(Order o, long minutesLeft, KhqrService.Kind qrKind, String headline,
            boolean autoCheck) {
        // drop item lines (never cut HTML) until the caption fits Telegram's limit
        for (int maxItems = MAX_ITEMS_IN_CAPTION; maxItems >= 0; maxItems--) {
            String caption = paymentCaption(o, minutesLeft, qrKind, headline, maxItems, autoCheck);
            if (caption.length() <= CAPTION_LIMIT)
                return caption;
        }
        return paymentCaption(o, minutesLeft, qrKind, null, 0, autoCheck);
    }

    private String paymentCaption(Order o, long minutesLeft, KhqrService.Kind qrKind, String headline,
            int maxItems, boolean autoCheck) {
        StringBuilder sb = new StringBuilder();
        if (headline != null)
            sb.append(headline).append("\n\n");
        sb.append("🧾 <b>វិក្កយបត្រ / INVOICE</b> · ").append(esc(props.getShopName())).append("\n");
        sb.append("<code>").append(esc(o.getOrderNumber())).append("</code>")
                .append(" · ").append(modeLabel(o.getMode())).append("\n");
        sb.append("👤 ").append(esc(o.getCustomerName())).append(" · ").append(esc(o.getPhone())).append("\n\n");
        sb.append(itemsBlock(o.getItems(), o.getMode(), maxItems));
        sb.append("─────────────\n");
        if (o.getDiscount() != null && o.getDiscount().signum() > 0) {
            sb.append("តម្លៃសរុប / Subtotal: $").append(money(o.getSubtotal())).append("\n");
            sb.append("បញ្ចុះតម្លៃ / Discount: −$").append(money(o.getDiscount())).append("\n");
        }
        sb.append("💰 <b>សរុបត្រូវបង់ / TOTAL: $").append(money(o.getTotal())).append("</b>\n");
        sb.append("⏳ ផុតកំណត់ក្នុង ").append(minutesLeft).append(" នាទី / Expires in ")
                .append(minutesLeft).append(" min\n\n");
        switch (qrKind) {
            case DYNAMIC -> sb.append("1️⃣ ស្កេន KHQR ខាងលើ ដោយកម្មវិធីធនាគាររបស់អ្នក\n")
                    .append("    Scan the KHQR above with your banking app\n");
            case STATIC -> sb.append("1️⃣ ស្កេន KHQR ខាងលើ ហើយវាយចំនួនទឹកប្រាក់ <b>$").append(money(o.getTotal()))
                    .append("</b> ឲ្យបានត្រឹមត្រូវ\n")
                    .append("    Scan the KHQR above and type exactly <b>$").append(money(o.getTotal()))
                    .append("</b>\n");
            case NONE -> sb.append("1️⃣ សូមទាក់ទងហាងដើម្បីទទួលព័ត៌មានបង់ប្រាក់\n")
                    .append("    Please contact the shop for payment details\n");
        }
        if (autoCheck) {
            sb.append("2️⃣ ការបង់ប្រាក់នឹងត្រូវបានបញ្ជាក់ដោយស្វ័យប្រវត្តិ ក្នុងរយៈពេលប៉ុន្មានវិនាទី\n")
                    .append("    Your payment is confirmed automatically within seconds");
        } else if (o.hasProof()) {
            sb.append("2️⃣ បានទទួលវិក្កយបត្រហើយ! ចុច «✅ បានបង់ប្រាក់»\n")
                    .append("    Receipt attached! Tap \"✅ Mark as paid\"");
        } else {
            sb.append("2️⃣ ផ្ញើរូបភាពវិក្កយបត្របង់ប្រាក់មកទីនេះ រួចចុច «✅ បានបង់ប្រាក់»\n")
                    .append("    Send your payment receipt photo here, then tap \"✅ Mark as paid\"");
        }
        return sb.toString();
    }

    public String submittedCaption(Order o) {
        return clip("✅ យើងបានទទួលសំណើររបស់អ្នក ហាងកំពុងពិនិត្យការបង់ប្រាក់។\n"
                + "We received your request, the shop is checking your payment.\n\n"
                + "🧾 <code>" + esc(o.getOrderNumber()) + "</code> · 💰 <b>$" + money(o.getTotal()) + "</b>");
    }

    public String askScreenshot() {
        return "📸 ស្រេចចិត្ត៖ ផ្ញើរូបថតអេក្រង់នៃការបង់ប្រាក់របស់អ្នកមកទីនេះ។\n"
                + "Optional: send a screenshot of your payment here.";
    }

    public String screenshotReceived() {
        return "📎 បានទទួលរូបថតហើយ។ អរគុណ!\nScreenshot received. Thank you!";
    }

    public String receiptUploadedReady(Order o) {
        return "📎 បានទទួលរូបភាពវិក្កយបត្រសម្រាប់ <code>" + esc(o.getOrderNumber())
                + "</code> ហើយ!\n"
                + "សូមចុច «✅ បានបង់ប្រាក់» ខាងក្រោមដើម្បីបញ្ជូនទៅហាង។\n"
                + "Receipt received! Tap \"✅ Mark as paid\" below to submit to the shop.";
    }

    public String noOrderForScreenshot() {
        return "ℹ️ មិនមានការបញ្ជាទិញកំពុងរង់ចាំការពិនិត្យទេ។\n"
                + "There is no order waiting for payment confirmation.";
    }

    public String notFound() {
        return "❌ រកមិនឃើញការបញ្ជាទិញនេះទេ។ សូមស្កេន QR ពីគេហទំព័រម្តងទៀត។\n"
                + "Order not found. Please scan the QR code on the website again.\n\n🔗 " + esc(props.site());
    }

    public String linkedToOther() {
        return "⚠️ ការបញ្ជាទិញនេះត្រូវបានភ្ជាប់ជាមួយគណនី Telegram ផ្សេងរួចហើយ។\n"
                + "This order is already linked to another account.";
    }

    public String expired(Order o) {
        return "⌛ ការបញ្ជាទិញ <code>" + esc(o.getOrderNumber()) + "</code> បានផុតកំណត់។ "
                + "សូមបញ្ជាទិញម្តងទៀតនៅលើគេហទំព័រ។\n"
                + "Order expired. Please place a new order on the website.\n\n🔗 " + esc(props.site());
    }

    public String expiredCaption(Order o) {
        return clip("⌛ <b>ការបញ្ជាទិញបានផុតកំណត់ / Order expired</b>\n\n"
                + "🧾 <code>" + esc(o.getOrderNumber()) + "</code> · $" + money(o.getTotal()) + "\n"
                + "សូមកុំបង់ប្រាក់សម្រាប់ការបញ្ជាទិញនេះ។ Please do not pay for this order.");
    }

    public String cancelled(Order o) {
        return "🚫 ការបញ្ជាទិញ <code>" + esc(o.getOrderNumber()) + "</code> ត្រូវបានលុបចោល។\n"
                + "Order was cancelled.";
    }

    public String cancelledByShop(Order o) {
        return "🚫 ហាងបានលុបចោលការបញ្ជាទិញ <code>" + esc(o.getOrderNumber()) + "</code>។ "
                + "សូមទាក់ទងហាងប្រសិនបើអ្នកមានសំណួរ។\n"
                + "The shop cancelled this order. Please contact us if you have questions.";
    }

    public String cancelledCaption(Order o) {
        return clip("🚫 <b>បានលុបចោល / Cancelled</b>\n\n🧾 <code>" + esc(o.getOrderNumber()) + "</code> · $"
                + money(o.getTotal()));
    }

    public String alreadySubmitted(Order o) {
        return "⏳ ការបញ្ជាទិញ <code>" + esc(o.getOrderNumber()) + "</code> កំពុងត្រូវបានពិនិត្យ។\n"
                + "Your payment for this order is being checked.";
    }

    public String alreadyPaid(Order o, String trackingUrl) {
        return "🎉 ការបញ្ជាទិញ <code>" + esc(o.getOrderNumber()) + "</code> បានបង់ប្រាក់រួចហើយ។\n"
                + "This order is already paid.\n\n🔗 " + esc(trackingUrl);
    }

    public String confirmedClient(Order o, String trackingUrl) {
        String tg = props.getContact().getTelegram();
        String contactHint = (tg != null && !tg.isBlank()) ? " (" + esc(tg.trim()) + ")" : "";
        return "🎉 <b>ការបង់ប្រាក់ត្រូវបានបញ្ជាក់ សូមអរគុណ!</b>\n<b>Payment confirmed, thank you!</b>\n\n"
                + "🧾 <code>" + esc(o.getOrderNumber()) + "</code> · 💰 $" + money(o.getTotal()) + "\n\n"
                + "🚚 ការដឹកជញ្ជូន និងថ្លៃដឹក៖ សូមទាក់ទងម្ចាស់ហាងតាម Telegram" + contactHint + " ដើម្បីរៀបចំការដឹកជញ្ជូន។\n"
                + "Delivery &amp; delivery fee: please chat with the shop owner on Telegram" + contactHint
                + " to arrange delivery.\n\n"
                + "🔗 តាមដានការបញ្ជាទិញ / Track your order:\n" + esc(trackingUrl);
    }

    public String checkNowAnswer(boolean paid) {
        return paid ? "🎉 បានទទួលការបង់ប្រាក់ / Payment received"
                : "⏳ មិនទាន់ទទួលបាននៅឡើយ / Not received yet";
    }

    public String noOpenOrder(Order latest, String trackingUrl) {
        if (latest == null)
            return noOrders();
        return switch (latest.getStatus()) {
            case PAYMENT_SUBMITTED -> alreadySubmitted(latest);
            case SUCCESS, COMPLETED -> alreadyPaid(latest, trackingUrl);
            case CANCELLED -> cancelled(latest) + "\n\n🔗 " + esc(props.site());
            default -> expired(latest);
        };
    }

    public String paidCaption(Order o) {
        return clip("✅ <b>បានបង់ប្រាក់ / Paid</b>\n\n🧾 <code>" + esc(o.getOrderNumber()) + "</code> · $"
                + money(o.getTotal()));
    }

    public String rejectedHeadline() {
        return "😔 <b>យើងរកមិនឃើញការបង់ប្រាក់របស់អ្នកទេ។</b> សូមពិនិត្យម្តងទៀត ហើយចុច «✅ បានបង់ប្រាក់» ម្តងទៀត។\n"
                + "<b>We couldn't find your payment.</b> Please check and press \"Mark as paid\" again.";
    }

    public String reminder(Order o, long minutesLeft) {
        return "⏰ ការបញ្ជាទិញ <code>" + esc(o.getOrderNumber()) + "</code> នឹងផុតកំណត់ក្នុងរយៈពេល "
                + minutesLeft + " នាទីទៀត។\n"
                + "Your order expires in " + minutesLeft + " minutes. "
                + "If you already paid, tap \"✅ Mark as paid\".";
    }

    public String completedClient(Order o) {
        return "📦 ការបញ្ជាទិញ <code>" + esc(o.getOrderNumber()) + "</code> ត្រូវបានប្រគល់ជូនហើយ។ "
                + "អរគុណដែលបានទិញជាមួយយើង!\n"
                + "Your order has been delivered. Thank you for shopping with us!";
    }

    public String status(Order o, String trackingUrl) {
        return "📋 <b>ស្ថានភាព / Status</b>\n\n"
                + "🧾 <code>" + esc(o.getOrderNumber()) + "</code> · " + modeLabel(o.getMode()) + "\n"
                + "💰 $" + money(o.getTotal()) + "\n"
                + "📌 " + statusLabel(o.getStatus()) + "\n\n🔗 " + esc(trackingUrl);
    }

    public String noOrders() {
        return "ℹ️ អ្នកមិនទាន់មានការបញ្ជាទិញនៅឡើយទេ។\nYou don't have any orders yet.\n\n🔗 " + esc(props.site());
    }

    public String help() {
        return "🤖 សូមជ្រើសរើសទំនិញនៅលើគេហទំព័រ រួចស្កេន QR ដើម្បីភ្ជាប់ការបញ្ជាទិញមកទីនេះ។\n"
                + "Choose your items on the website, then scan its QR code to bring the order here.\n\n🔗 "
                + esc(props.site())
                + "\n\n/status — ស្ថានភាពការបញ្ជាទិញ / order status";
    }

    public String ownerHelp() {
        return "🛠 <b>Admin Commands</b>\n\n"
                + "/pending — Orders awaiting confirmation\n"
                + "/deliveries — Paid orders to deliver\n"
                + "/today — Today's sales summary\n"
                + "/admin — Get signed admin login link\n"
                + "/logoutall — Force logout all admin sessions\n"
                + "/blocked — List blocked admin IPs\n"
                + "/unblock &lt;ip&gt; — Unblock an admin IP\n"
                + "/status — Latest order status";
    }

    public String notAllowed() {
        return "⛔ អ្នកមិនមានសិទ្ធិ / You are not allowed to do this.";
    }

    // ------------------------------------------------------------------ owner

    public String ownerAlert(Order o) {
        StringBuilder sb = new StringBuilder();
        sb.append("🔔 <b>Payment to check</b> · ពិនិត្យការបង់ប្រាក់\n\n");
        sb.append("🧾 Order: <code>").append(esc(o.getOrderNumber())).append("</code>\n");
        sb.append("🏷 Mode: ").append(o.getMode().label()).append("\n");
        sb.append("👤 Customer: ").append(esc(o.getCustomerName())).append("\n");
        sb.append("📞 Phone: ").append(esc(o.getPhone())).append("\n");
        sb.append("✈️ Telegram: ").append(o.getTelegramUsername() == null ? "—" : "@" + esc(o.getTelegramUsername()))
                .append("\n");
        if (o.getNote() != null)
            sb.append("📝 Note: ").append(esc(o.getNote())).append("\n");
        sb.append("\n").append(itemsBlock(o.getItems(), o.getMode(), 30));
        sb.append("\n💰 Total: <b>$").append(money(o.getTotal())).append("</b>");
        if (o.getDiscount() != null && o.getDiscount().signum() > 0) {
            sb.append(" (discount $").append(money(o.getDiscount())).append(")");
        }
        sb.append("\n⏱ Marked paid: ").append(time(o.getPaidMarkedAt()));
        if (o.getRejectCount() > 0)
            sb.append("\n⚠️ Rejected before: ").append(o.getRejectCount()).append("x");
        return sb.toString();
    }

    public String ownerConfirmedLine(String actor, Instant at) {
        return "\n\n✅ <b>Confirmed by " + esc(actor) + "</b> at " + time(at);
    }

    public String ownerRejectedLine(String actor, Instant at) {
        return "\n\n❌ <b>Rejected by " + esc(actor) + "</b> at " + time(at);
    }

    public String ownerCancelledLine(String actor, Instant at) {
        return "\n\n🚫 <b>Cancelled by " + esc(actor) + "</b> at " + time(at);
    }

    public String ownerCompletedLine(String actor, Instant at) {
        return "\n\n📦 <b>Delivered</b> · marked by " + esc(actor) + " at " + time(at);
    }

    /**
     * Admin channel: one message per successful payment, with a [Mark delivered]
     * button.
     */
    public String paidAlert(Order o) {
        StringBuilder sb = new StringBuilder();
        sb.append("💰 <b>Payment received</b> · បានទទួលការបង់ប្រាក់\n\n");
        sb.append("🧾 <code>").append(esc(o.getOrderNumber())).append("</code> · ").append(o.getMode().label())
                .append("\n");
        sb.append("👤 ").append(esc(o.getCustomerName())).append(" · 📞 ").append(esc(o.getPhone())).append("\n");
        if (o.getTelegramUsername() != null)
            sb.append("✈️ @").append(esc(o.getTelegramUsername())).append("\n");
        if (o.getNote() != null)
            sb.append("📝 ").append(esc(o.getNote())).append("\n");
        sb.append("\n").append(itemsBlock(o.getItems(), o.getMode(), 30));
        sb.append("\n💵 <b>$").append(money(o.getTotal())).append("</b>");
        if ("BAKONG".equals(o.getPaidVia())) {
            sb.append(" · ✅ Bakong (auto)");
            if (o.getPaidFromAccount() != null)
                sb.append("\n🏦 From: ").append(esc(o.getPaidFromAccount()));
            if (o.getBakongHash() != null) {
                String h = o.getBakongHash();
                sb.append("\n🔑 Tx: <code>").append(esc(h.length() > 16 ? h.substring(0, 16) + "…" : h))
                        .append("</code>");
            }
        } else {
            sb.append(" · ✅ confirmed by ").append(esc(o.getConfirmedBy() == null ? "—" : o.getConfirmedBy()));
        }
        sb.append("\n⏱ Paid: ").append(time(o.getConfirmedAt()));
        sb.append("\n\n📦 <b>To deliver</b> · រង់ចាំការប្រគល់");
        return sb.toString();
    }

    public String paidAlertAccepted(Order o, String actor) {
        return paidAlert(o).replace("\n\n📦 <b>To deliver</b> · រង់ចាំការប្រគល់",
                "\n\n✅ Accepted by " + esc(actor) + " · បានទទួលស្គាល់\n📦 <b>Preparing delivery</b> · កំពុងរៀបចំដឹកជញ្ជូន");
    }

    public String acceptedClient(Order o, String trackUrl) {
        return """
                ✅ <b>ការបញ្ជាទិញត្រូវបានទទួលស្គាល់!</b>
                Order accepted &amp; being prepared!

                🧾 <code>%s</code> · 💰 <b>$%s</b>
                ហាងកំពុងរៀបចំទំនិញរបស់អ្នកសម្រាប់ការដឹកជញ្ជូន។
                The shop is preparing your items for delivery.

                🔗 %s""".formatted(esc(o.getOrderNumber()), money(o.getTotal()), esc(trackUrl));
    }

    public String paidAlertDelivered(Order o, String actor) {
        return paidAlert(o).replace("\n\n📦 <b>To deliver</b> · រង់ចាំការប្រគល់", "")
                + ownerCompletedLine(actor, o.getCompletedAt());
    }

    public String mismatchLine(Order o) {
        return "\n\n⚠️ <b>Bakong payment does not match</b>: received "
                + (o.getPaidAmount() == null ? "?" : "$" + money(o.getPaidAmount()))
                + " (expected $" + money(o.getTotal()) + ")"
                + (o.getPaidFromAccount() == null ? "" : " from " + esc(o.getPaidFromAccount()))
                + ". Check your bank app, then Confirm or Reject.";
    }

    public String paidAfterExpiryAlert(Order o) {
        return "⚠️ <b>Payment after expiry</b> · បង់ប្រាក់ក្រោយផុតកំណត់\n\n"
                + "🧾 <code>" + esc(o.getOrderNumber()) + "</code> was abandoned (stock released), but Bakong "
                + "received " + (o.getPaidAmount() == null ? "a payment" : "<b>$" + money(o.getPaidAmount()) + "</b>")
                + (o.getPaidFromAccount() == null ? "" : " from " + esc(o.getPaidFromAccount())) + ".\n"
                + "👤 " + esc(o.getCustomerName()) + " · 📞 " + esc(o.getPhone())
                + (o.getTelegramUsername() == null ? "" : " · @" + esc(o.getTelegramUsername()))
                + "\n\nPlease contact the customer (deliver if stock allows, or refund).";
    }

    public String lateClient(Order o) {
        return "ℹ️ យើងបានទទួលការបង់ប្រាក់របស់អ្នកសម្រាប់ <code>" + esc(o.getOrderNumber())
                + "</code> បន្ទាប់ពីការបញ្ជាទិញផុតកំណត់។ ហាងនឹងទាក់ទងអ្នកឆាប់ៗនេះ។\n"
                + "We received your payment after the order expired. The shop will contact you shortly.";
    }

    public String undeliveredHeader(int count) {
        return count == 0
                ? "✅ All paid orders are delivered. · ការបញ្ជាទិញដែលបានបង់ទាំងអស់ត្រូវបានប្រគល់ហើយ។"
                : "📦 <b>" + count + " paid order(s) to deliver</b> · ការបញ្ជាទិញរង់ចាំការប្រគល់";
    }

    public String testMessage(String who) {
        return "✅ <b>Test message</b> from " + esc(props.getShopName()) + "\n"
                + "Sent from the admin MOP page by " + esc(who) + ".";
    }

    public String proofCaption(Order o) {
        return "📎 Payment screenshot · <code>" + esc(o.getOrderNumber()) + "</code> · $" + money(o.getTotal());
    }

    public String pendingHeader(int count) {
        return count == 0
                ? "✅ No orders awaiting confirmation. · មិនមានការបញ្ជាទិញរង់ចាំទេ។"
                : "⏳ <b>" + count + " order(s) awaiting confirmation</b> · ការបញ្ជាទិញរង់ចាំការបញ្ជាក់";
    }

    public String todaySummary(StatsService.Summary s) {
        return "📊 <b>Today's sales</b> · លក់ថ្ងៃនេះ\n\n"
                + "✅ Successful: " + s.successfulCount() + " · <b>$" + money(s.successfulRevenue()) + "</b>\n"
                + "   Retail $" + money(s.retailRevenue()) + " · Wholesale $" + money(s.wholesaleRevenue()) + "\n"
                + "⏳ Awaiting confirmation: " + s.awaitingCount() + " · $" + money(s.awaitingValue()) + "\n"
                + "🕒 Pending payment: " + s.pendingCount() + "\n"
                + "⌛ Abandoned: " + s.abandonedCount() + " · lost $" + money(s.abandonedValue()) + "\n"
                + "🚫 Cancelled: " + s.cancelledCount() + "\n"
                + "📈 Conversion: " + s.conversionRate().setScale(1, RoundingMode.HALF_UP) + "%"
                + " · AOV $" + money(s.averageOrderValue());
    }

    // ------------------------------------------------------------------ helpers

    public String statusLabel(OrderStatus s) {
        return switch (s) {
            case PENDING -> "🕒 រង់ចាំការបង់ប្រាក់ / Awaiting payment";
            case PAYMENT_SUBMITTED -> "⏳ កំពុងពិនិត្យការបង់ប្រាក់ / Checking payment";
            case SUCCESS -> "✅ បានបង់ប្រាក់ / Paid";
            case COMPLETED -> "📦 បានប្រគល់ / Delivered";
            case ABANDONED -> "⌛ ផុតកំណត់ / Expired";
            case CANCELLED -> "🚫 បានលុបចោល / Cancelled";
        };
    }

    private String modeLabel(SellingMode m) {
        return m == SellingMode.RETAIL ? "លក់រាយ / Retail" : "លក់ដុំ / Wholesale";
    }

    private String itemsBlock(List<OrderItem> items, SellingMode mode, int maxItems) {
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (OrderItem i : items) {
            if (shown == maxItems) {
                sb.append("… +").append(items.size() - shown).append(" more\n");
                break;
            }
            String name = i.getProductName().length() > 48 ? i.getProductName().substring(0, 47) + "…"
                    : i.getProductName();
            sb.append("• ").append(esc(name)).append("\n   ").append(i.getQty())
                    .append(mode == SellingMode.WHOLESALE ? " box" : " pc")
                    .append(" × $").append(money(i.getUnitPrice()))
                    .append(" = <b>$").append(money(i.getSubtotal())).append("</b>\n");
            shown++;
        }
        return sb.toString();
    }

    public String time(Instant t) {
        if (t == null)
            return "—";
        return DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(props.zone()).format(t);
    }

    public static String money(BigDecimal v) {
        return v == null ? "0.00" : v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    public String askReceiptPrompt(Order o) {
        return """
                📸 <b>សូមផ្ញើរូបភាពវិក្កយបត្រ / Upload receipt</b>
                🧾 <code>%s</code> · 💰 <b>$%s</b>

                សូមចុចរូបភាព 📎 (ឬ 🖼) ខាងក្រោម ហើយផ្ញើរូបភាពវិក្កយបត្របង់ប្រាក់មកទីនេះ។
                Tap the 📎 / photo icon below and send your payment receipt photo here."""
                .formatted(esc(o.getOrderNumber()), money(o.getTotal()));
    }

    public String invalidReceiptFile() {
        return """
                ⚠️ <b>សូមផ្ញើជារូបភាព (Photo / JPG / PNG)</b>
                Please send your receipt as a <b>photo or image</b> (not a PDF or other file).""";
    }

    public static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s, "UTF-8");
    }

    /**
     * Fixed short captions always fit; kept as a guard that never cuts inside an
     * HTML tag.
     */
    private static String clip(String s) {
        if (s.length() <= CAPTION_LIMIT)
            return s;
        return s.replaceAll("<[^>]+>", "").substring(0, CAPTION_LIMIT - 1) + "…";
    }
}
