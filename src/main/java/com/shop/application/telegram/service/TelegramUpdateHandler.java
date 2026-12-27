package com.shop.application.telegram.service;

import com.shop.application.auth.service.AdminPortalTokenService;
import com.shop.application.auth.service.AdminSecurityGuardService;
import com.shop.application.telegram.repository.TelegramUpdateStore;

import com.fasterxml.jackson.databind.JsonNode;
import com.shop.common.ApiException;
import com.shop.config.AppProperties;
import com.shop.application.order.entity.Order;
import com.shop.application.order.service.OrderPaymentService;
import com.shop.application.order.service.OrderPaymentService.LinkResult;
import com.shop.application.order.repository.OrderRepository;
import com.shop.application.order.service.OrderService;
import com.shop.application.order.entity.OrderStatus;
import com.shop.application.payment.service.BakongPaymentChecker;
import com.shop.application.stats.service.StatsService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Processes one Telegram update (from the webhook or from long polling).
 * Client: /start &lt;token&gt;, /order, /status, [Check payment], [Mark as
 * paid], [Cancel order], payment screenshot.
 * Owner: [Confirm paid], [Reject], [Mark delivered], /pending, /deliveries,
 * /today.
 */
@Slf4j
@Component
public class TelegramUpdateHandler {

    private final TelegramApi api;
    private final TelegramMessages msg;
    private final TelegramUpdateStore store;
    private final TelegramOrderNotifier notifier;
    private final OrderPaymentService paymentService;
    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final StatsService statsService;
    private final BakongPaymentChecker bakongChecker;
    private final AdminPortalTokenService portalTokens;
    private final AdminSecurityGuardService securityGuard;
    private final AppProperties props;
    private final Clock clock;
    private final java.util.Set<Long> clearedClientMenus = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    @Autowired
    public TelegramUpdateHandler(TelegramApi api, TelegramMessages msg, TelegramUpdateStore store,
            TelegramOrderNotifier notifier, OrderPaymentService paymentService,
            OrderRepository orderRepository, OrderService orderService,
            StatsService statsService, BakongPaymentChecker bakongChecker,
            AdminPortalTokenService portalTokens, AdminSecurityGuardService securityGuard,
            AppProperties props, Clock clock) {
        this.api = api;
        this.msg = msg;
        this.store = store;
        this.notifier = notifier;
        this.paymentService = paymentService;
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.statsService = statsService;
        this.bakongChecker = bakongChecker;
        this.portalTokens = portalTokens;
        this.securityGuard = securityGuard;
        this.props = props;
        this.clock = clock;
    }

    /** Backwards-compatible constructor for unit tests. */
    TelegramUpdateHandler(TelegramApi api, TelegramMessages msg, TelegramUpdateStore store,
            TelegramOrderNotifier notifier, OrderPaymentService paymentService,
            OrderRepository orderRepository, OrderService orderService,
            StatsService statsService, BakongPaymentChecker bakongChecker,
            AppProperties props, Clock clock) {
        this(api, msg, store, notifier, paymentService, orderRepository, orderService, statsService,
                bakongChecker, new AdminPortalTokenService(props, clock), null, props, clock);
    }

    /**
     * Backwards-compatible constructor for unit tests without BakongPaymentChecker.
     */
    TelegramUpdateHandler(TelegramApi api, TelegramMessages msg, TelegramUpdateStore store,
            TelegramOrderNotifier notifier, OrderPaymentService paymentService,
            OrderRepository orderRepository, OrderService orderService,
            StatsService statsService, AppProperties props, Clock clock) {
        this(api, msg, store, notifier, paymentService, orderRepository, orderService, statsService, null, props,
                clock);
    }

    public void handle(JsonNode update) {
        if (update == null || !update.hasNonNull("update_id"))
            return;
        long updateId = update.get("update_id").asLong();
        try {
            if (!store.markProcessed(updateId)) {
                log.debug("Skipping duplicate Telegram update {}", updateId);
                return;
            }
            if (update.has("callback_query")) {
                onCallback(update.get("callback_query"));
            } else if (update.has("message")) {
                onMessage(update.get("message"));
            }
        } catch (Exception e) {
            log.warn("Failed to process Telegram update {}: {}", updateId, e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ messages

    private void onMessage(JsonNode m) {
        long chatId = m.path("chat").path("id").asLong();
        boolean privateChat = "private".equals(m.path("chat").path("type").asText());
        JsonNode from = m.path("from");
        Long fromId = from.hasNonNull("id") ? from.get("id").asLong() : null;
        String username = from.hasNonNull("username") ? from.get("username").asText() : null;
        String text = m.path("text").asText("").trim();

        if (text.startsWith("/")) {
            String[] parts = text.split("\\s+", 2);
            String command = parts[0].toLowerCase(Locale.ROOT).replaceAll("@.*$", "");
            String arg = parts.length > 1 ? parts[1].trim() : "";
            switch (command) {
                case "/start" -> {
                    if (!privateChat)
                        return;
                    ensureClientMenu(fromId, chatId);
                    if (arg.isEmpty())
                        api.sendMessage(chatId, msg.welcome(), null);
                    else
                        handleStart(chatId, username, arg);
                }
                case "/order" -> {
                    if (!privateChat)
                        return;
                    if (!arg.isEmpty())
                        handleStart(chatId, username, arg);
                    else
                        handleOrder(chatId);
                }
                case "/status" -> handleStatus(chatId);
                case "/pending" -> {
                    if (owner(fromId, chatId))
                        handlePending(chatId);
                    else if (privateChat)
                        api.sendMessage(chatId, msg.help(), null);
                }
                case "/deliveries" -> {
                    if (trusted(fromId, chatId))
                        handleDeliveries(chatId);
                    else if (privateChat)
                        api.sendMessage(chatId, msg.help(), null);
                }
                case "/today" -> {
                    if (owner(fromId, chatId))
                        handleToday(chatId);
                    else if (privateChat)
                        api.sendMessage(chatId, msg.help(), null);
                }
                case "/admin", "/login" -> {
                    if (!privateChat)
                        return;
                    if (owner(fromId, chatId)) {
                        String url = portalTokens.issueLoginUrl().orElse(props.site() + "/admin/login");
                        Map<String, Object> kb = Map.of("inline_keyboard", List.of(
                                List.of(Map.of("text", "🔐 Open Admin Login", "url", url))));
                        api.sendMessage(chatId,
                                "🔐 <b>Admin Login Link</b>\n\nTap the button below to open the admin login page.\n"
                                        + "⏳ This signed link expires in <b>5 minutes</b>.",
                                kb);
                    } else {
                        api.sendMessage(chatId, msg.help(), null);
                    }
                }
                case "/logoutall" -> {
                    if (!owner(fromId, chatId)) {
                        if (privateChat)
                            api.sendMessage(chatId, msg.help(), null);
                        break;
                    }
                    if (securityGuard != null) {
                        securityGuard.forceLogoutAll("Telegram /logoutall", ownerName(from));
                        api.sendMessage(chatId, "🔒 <b>All admin sessions have been logged out.</b>", null);
                    }
                }
                case "/blocked" -> {
                    if (!owner(fromId, chatId)) {
                        if (privateChat)
                            api.sendMessage(chatId, msg.help(), null);
                        break;
                    }
                    if (securityGuard != null) {
                        List<String> ips = securityGuard.listBlockedIps();
                        String body = ips.isEmpty()
                                ? "✅ No blocked admin IPs."
                                : "🚫 <b>Blocked Admin IPs:</b>\n" + String.join("\n", ips.stream().map(i -> "• <code>" + i + "</code>").toList())
                                        + "\n\nUnblock with <code>/unblock &lt;ip&gt;</code>";
                        api.sendMessage(chatId, body, null);
                    }
                }
                case "/unblock" -> {
                    if (!owner(fromId, chatId)) {
                        if (privateChat)
                            api.sendMessage(chatId, msg.help(), null);
                        break;
                    }
                    if (securityGuard != null) {
                        if (arg.isEmpty()) {
                            api.sendMessage(chatId, "Usage: <code>/unblock 1.2.3.4</code>", null);
                        } else if (securityGuard.unblockIp(arg, ownerName(from))) {
                            api.sendMessage(chatId, "✅ Unblocked IP <code>" + arg + "</code>.", null);
                        } else {
                            api.sendMessage(chatId, "ℹ️ IP <code>" + arg + "</code> was not in the blocklist.", null);
                        }
                    }
                }
                case "/help" -> api.sendMessage(chatId, owner(fromId, chatId) ? msg.ownerHelp() : msg.help(), null);
                default -> {
                    if (privateChat)
                        api.sendMessage(chatId, msg.help(), null);
                }
            }
            return;
        }

        String fileId = proofFileId(m);
        if (fileId != null && privateChat) {
            var order = paymentService.attachProof(chatId, fileId);
            if (order.isEmpty()) {
                api.sendMessage(chatId, msg.noOrderForScreenshot(), null);
            } else if (order.get().getStatus() == OrderStatus.PENDING) {
                api.sendMessage(chatId, msg.receiptUploadedReady(order.get()),
                        notifier.clientKeyboard(order.get()));
            } else {
                api.sendMessage(chatId, msg.screenshotReceived(), null);
            }
            return;
        }
        if (privateChat && m.has("document")) {
            api.sendMessage(chatId, msg.invalidReceiptFile(), null);
            return;
        }
        if (privateChat) {
            api.sendMessage(chatId, msg.help(), null);
        }
    }

    /** Largest photo size, or an image sent as a document. */
    static String proofFileId(JsonNode m) {
        JsonNode photos = m.path("photo");
        if (photos.isArray() && !photos.isEmpty()) {
            return photos.get(photos.size() - 1).path("file_id").asText(null);
        }
        JsonNode doc = m.path("document");
        if (doc.hasNonNull("file_id") && doc.path("mime_type").asText("").startsWith("image/")) {
            return doc.get("file_id").asText();
        }
        return null;
    }

    private void handleStart(long chatId, String username, String token) {
        LinkResult result = paymentService.linkTelegram(token, chatId, username);
        Order order = result.order();
        switch (result.outcome()) {
            case NOT_FOUND -> api.sendMessage(chatId, msg.notFound(), null);
            case LINKED_TO_OTHER -> api.sendMessage(chatId, msg.linkedToOther(), null);
            case PENDING -> notifier.sendPaymentRequest(order, null);
            case SUBMITTED -> api.sendMessage(chatId, msg.alreadySubmitted(order), null);
            case PAID -> api.sendMessage(chatId, msg.alreadyPaid(order, orderService.trackingUrl(order)), null);
            case EXPIRED -> api.sendMessage(chatId, msg.expired(order), null);
            case CANCELLED -> api.sendMessage(chatId, msg.cancelled(order), null);
        }
    }

    private void handleOrder(long chatId) {
        orderRepository.findFirstByTelegramChatIdAndStatusOrderByCreatedAtDesc(chatId, OrderStatus.PENDING)
                .ifPresentOrElse(o -> {
                    if (o.isExpired(clock.instant())) {
                        api.sendMessage(chatId, msg.expired(o), null);
                    } else {
                        notifier.sendPaymentRequest(o, null);
                    }
                }, () -> handleStatus(chatId));
    }

    private void handleStatus(long chatId) {
        orderRepository.findFirstByTelegramChatIdOrderByCreatedAtDesc(chatId).ifPresentOrElse(
                o -> api.sendMessage(chatId, msg.status(o, orderService.trackingUrl(o)),
                        o.getStatus() == OrderStatus.PENDING && !o.isExpired(clock.instant())
                                ? notifier.clientKeyboard(o)
                                : notifier.trackKeyboard(o)),
                () -> api.sendMessage(chatId, msg.noOrders(), null));
    }

    private void handlePending(long chatId) {
        List<Order> pending = orderRepository.findTop20ByStatusOrderByPaidMarkedAtAsc(OrderStatus.PAYMENT_SUBMITTED);
        api.sendMessage(chatId, msg.pendingHeader(pending.size()), null);
        pending.stream().limit(10).forEach(o -> api.sendMessage(chatId, msg.ownerAlert(o), notifier.ownerKeyboard(o)));
    }

    private void handleDeliveries(long chatId) {
        List<Order> paid = orderRepository.findTop20ByStatusOrderByConfirmedAtAsc(OrderStatus.SUCCESS);
        api.sendMessage(chatId, msg.undeliveredHeader(paid.size()), null);
        paid.stream().limit(10).forEach(o -> api.sendMessage(chatId, msg.paidAlert(o), notifier.deliverKeyboard(o)));
    }

    private void handleToday(long chatId) {
        LocalDate today = LocalDate.now(clock.withZone(props.zone()));
        api.sendMessage(chatId, msg.todaySummary(statsService.summary(today, today)), null);
    }

    // ------------------------------------------------------------------ callbacks

    private void onCallback(JsonNode cq) {
        String callbackId = cq.path("id").asText();
        String data = cq.path("data").asText("");
        JsonNode from = cq.path("from");
        long fromId = from.path("id").asLong();
        JsonNode message = cq.path("message");
        long chatId = message.path("chat").path("id").asLong(fromId);
        long messageId = message.path("message_id").asLong();

        int sep = data.indexOf(':');
        if (sep < 0) {
            api.answerCallback(callbackId, null, false);
            return;
        }
        String action = data.substring(0, sep);
        String orderNumber = data.substring(sep + 1);

        String answer = null;
        boolean alert = false;
        try {
            switch (action) {
                case "chk" -> {
                    Order order = orderRepository.findByOrderNumber(orderNumber)
                            .orElseThrow(() -> ApiException.notFound("Order"));
                    if (!Objects.equals(order.getTelegramChatId(), chatId) && !trusted(fromId, chatId)) {
                        answer = "⚠️ This order is linked to another account";
                        alert = true;
                        break;
                    }
                    if (order.getStatus() == OrderStatus.SUCCESS || order.getStatus() == OrderStatus.COMPLETED) {
                        answer = "✅ បានបង់ប្រាក់រួចហើយ / Already paid";
                    } else if (order.getStatus() != OrderStatus.PENDING
                            && order.getStatus() != OrderStatus.PAYMENT_SUBMITTED) {
                        answer = "ℹ️ Order is " + msg.statusLabel(order.getStatus());
                    } else if (bakongChecker == null) {
                        answer = "ℹ️ Bakong auto-check unavailable";
                    } else {
                        answer = switch (bakongChecker.checkNow(order)) {
                            case PAID -> "✅ ទទួលបានការបង់ប្រាក់! / Payment confirmed!";
                            case NOT_YET -> "⏳ មិនទាន់ឃើញការបង់ប្រាក់ទេ / Payment not received yet";
                            case MISMATCH -> "⚠️ ចំនួនទឹកប្រាក់មិនត្រូវគ្នា / Amount mismatch";
                            case NOT_AVAILABLE -> "ℹ️ Bakong auto-check unavailable";
                            case ERROR -> "⚠️ Bakong check error, try again";
                        };
                    }
                }
                case "rcp" -> {
                    Order order = orderRepository.findByOrderNumber(orderNumber)
                            .orElseThrow(() -> ApiException.notFound("Order"));
                    if (!Objects.equals(order.getTelegramChatId(), chatId)) {
                        answer = "⚠️ This order is linked to another account";
                        alert = true;
                        break;
                    }
                    if (order.getStatus() != OrderStatus.PENDING || order.isExpired(clock.instant())) {
                        answer = "ℹ️ Order is " + msg.statusLabel(order.getStatus());
                        alert = true;
                        break;
                    }
                    api.sendMessage(chatId, msg.askReceiptPrompt(order),
                            Map.of("force_reply", true,
                                    "input_field_placeholder", "Tap 📎 to send receipt photo…"));
                    answer = "📸 សូមផ្ញើរូបភាពវិក្កយបត្រ / Send receipt photo";
                }
                case "pay" -> {
                    paymentService.markPaid(orderNumber, chatId);
                    answer = "✅ បានទទួល / Received";
                }
                case "cxl" -> {
                    paymentService.cancelByClientTelegram(orderNumber, chatId);
                    answer = "🚫 បានលុបចោល / Cancelled";
                }
                case "acc" -> {
                    if (!trusted(fromId, chatId)) {
                        answer = msg.notAllowed();
                        alert = true;
                        break;
                    }
                    Order order = orderRepository.findByOrderNumber(orderNumber)
                            .orElseThrow(() -> ApiException.notFound("Order"));
                    String actor = ownerName(from);
                    paymentService.accept(order.getId(), actor);
                    // messages sent by /deliveries are not stored as paidAlertRefs: update this one directly
                    Long stored = order.paidAlertRefMap().get(chatId);
                    if (stored == null || stored != messageId) {
                        api.editMessageText(chatId, messageId, msg.paidAlertAccepted(order, actor),
                                notifier.deliverKeyboard(order, true));
                    }
                    answer = "✅ Accepted & notified client";
                }
                case "dlv" -> {
                    if (!trusted(fromId, chatId)) {
                        answer = msg.notAllowed();
                        alert = true;
                        break;
                    }
                    Order order = orderRepository.findByOrderNumber(orderNumber)
                            .orElseThrow(() -> ApiException.notFound("Order"));
                    paymentService.complete(order.getId(), ownerName(from));
                    answer = "📦 Marked delivered";
                }
                case "ok", "rej" -> {
                    if (!owner(fromId, chatId)) {
                        answer = msg.notAllowed();
                        alert = true;
                        break;
                    }
                    Order order = orderRepository.findByOrderNumber(orderNumber)
                            .orElseThrow(() -> ApiException.notFound("Order"));
                    String ownerName = ownerName(from);
                    boolean confirm = action.equals("ok");
                    Order updated = confirm ? paymentService.confirm(order.getId(), ownerName)
                            : paymentService.reject(order.getId(), ownerName);
                    answer = confirm ? "✅ Confirmed" : "❌ Rejected";
                    // messages sent by /pending are not stored as alert refs: update this one
                    // directly
                    Long stored = order.ownerAlertRefs().get(chatId);
                    if (stored == null || stored != messageId) {
                        updatePressedMessage(chatId, messageId, updated.getId(), confirm, ownerName);
                    }
                }
                case "adm_ok", "adm_no" -> {
                    if (!owner(fromId, chatId)) {
                        answer = msg.notAllowed();
                        alert = true;
                        break;
                    }
                    if (securityGuard == null) {
                        answer = "⚠️ Security service unavailable";
                        alert = true;
                        break;
                    }
                    boolean approve = action.equals("adm_ok");
                    String actor = ownerName(from);
                    var decided = securityGuard.decideApproval(orderNumber, approve, actor);
                    if (decided == null || decided.status() == AdminSecurityGuardService.ApprovalStatus.EXPIRED) {
                        answer = "⌛ Login approval request expired";
                        alert = true;
                    } else if (approve) {
                        answer = "✅ Login approved";
                        api.editMessageText(chatId, messageId,
                                "✅ <b>Admin Login Approved</b>\n\nAccount: <code>" + decided.email()
                                        + "</code>\nIP: <code>" + decided.ip() + "</code>\nApproved by: " + actor,
                                null);
                    } else {
                        answer = "🚫 Login denied & IP blocked";
                        api.editMessageText(chatId, messageId,
                                "🚫 <b>Admin Login Denied &amp; IP Blocked</b>\n\nAccount: <code>" + decided.email()
                                        + "</code>\nBlocked IP: <code>" + decided.ip() + "</code>\nAction by: " + actor,
                                null);
                    }
                }
                case "sec_lo", "sec_blk" -> {
                    if (!owner(fromId, chatId)) {
                        answer = msg.notAllowed();
                        alert = true;
                        break;
                    }
                    if (securityGuard == null) {
                        answer = "⚠️ Security service unavailable";
                        alert = true;
                        break;
                    }
                    String actor = ownerName(from);
                    securityGuard.forceLogoutAll("Telegram security alert action", actor);
                    if (action.equals("sec_blk") && !orderNumber.isBlank() && !"unknown".equals(orderNumber)) {
                        securityGuard.blockIp(orderNumber, "Blocked from Telegram jailbreak alert", actor);
                        answer = "🚫 Logged out all & blocked " + orderNumber;
                        api.editMessageText(chatId, messageId,
                                "🚫 <b>Force Logout &amp; IP Blocked</b>\n\nAll admin sessions revoked.\nBlocked IP: <code>"
                                        + orderNumber + "</code>\nAction by: " + actor,
                                null);
                    } else {
                        answer = "🔒 All admin sessions logged out";
                        api.editMessageText(chatId, messageId,
                                "🔒 <b>Force Logout Executed</b>\n\nAll admin sessions revoked.\nAction by: " + actor,
                                null);
                    }
                }
                default -> answer = null;
            }
        } catch (ApiException e) {
            answer = friendlyError(e);
            alert = true;
        } catch (Exception e) {
            log.warn("Callback {} failed: {}", data, e.getMessage(), e);
            answer = "⚠️ Error, please try again";
            alert = true;
        } finally {
            // always answer so the button stops loading
            api.answerCallback(callbackId, answer, alert);
        }
    }

    /**
     * Best effort: the action already succeeded, a failed edit must not report an
     * error.
     */
    private void updatePressedMessage(long chatId, long messageId, long orderId, boolean confirmed, String ownerName) {
        try {
            orderRepository.findWithItemsById(orderId).ifPresent(full -> {
                String line = confirmed ? msg.ownerConfirmedLine(ownerName, full.getConfirmedAt())
                        : msg.ownerRejectedLine(ownerName, clock.instant());
                api.editMessageText(chatId, messageId, msg.ownerAlert(full) + line, notifier.adminLinkKeyboard(full));
            });
        } catch (Exception e) {
            log.warn("Could not update owner message {} in chat {}: {}", messageId, chatId, e.getMessage());
        }
    }

    private String friendlyError(ApiException e) {
        Object status = e.getDetails().get("status");
        return switch (e.getCode()) {
            case "NOT_LINKED_CHAT" -> "⚠️ This order is linked to another account";
            case "ORDER_EXPIRED" -> "⌛ ផុតកំណត់ / Order expired";
            case "PROOF_REQUIRED" -> "📸 សូមផ្ញើរូបភាពវិក្កយបត្រជាមុនសិន / Upload receipt photo first";
            case "NOT_FOUND" -> "❌ Order not found";
            case "ALREADY_ACCEPTED" -> "ℹ️ Order was already accepted";
            case "INVALID_STATUS" -> "ℹ️ Order is already " + (status == null ? "updated"
                    : msg.statusLabel(OrderStatus.valueOf(status.toString())));
            default -> "⚠️ " + e.getMessage();
        };
    }

    private void ensureClientMenu(Long fromId, long chatId) {
        if (owner(fromId, chatId)) return;
        if (clearedClientMenus.size() > 10_000) clearedClientMenus.clear();
        if (clearedClientMenus.add(chatId)) {
            api.deleteMyCommands(Map.of("type", "chat", "chat_id", chatId));
        }
    }

    private boolean owner(Long fromId, long chatId) {
        return TelegramPermissions.isOwner(fromId, chatId, props.getTelegram().ownerIds());
    }

    private boolean trusted(Long fromId, long chatId) {
        return TelegramPermissions.isOwner(fromId, chatId, props.getTelegram().trustedChatIds());
    }

    static String ownerName(JsonNode from) {
        String first = from.path("first_name").asText("").trim();
        String last = from.path("last_name").asText("").trim();
        String name = (first + " " + last).trim();
        if (from.hasNonNull("username")) {
            name = name.isEmpty() ? "@" + from.get("username").asText()
                    : name + " (@" + from.get("username").asText() + ")";
        }
        return name.isEmpty() ? "owner " + from.path("id").asText() : name;
    }
}
