package com.shop.application.telegram.service;

import com.shop.common.AfterCommit;
import com.shop.config.AppProperties;
import com.shop.application.order.entity.Order;
import com.shop.application.order.service.OrderNotifier;
import com.shop.application.order.repository.OrderRepository;
import com.shop.application.order.service.OrderService;
import com.shop.application.order.entity.OrderStatus;
import com.shop.application.payment.service.KhqrService;
import com.shop.application.storage.service.StorageService;
import com.shop.application.upload.service.UploadService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Telegram side of every order status change. All public notifier methods are
 * executed after
 * the database transaction commits, on a background thread, and swallow all
 * errors.
 * <p>
 * Every successful payment (Bakong auto-detection or manual confirm) is posted
 * to the admin channel
 * (TELEGRAM_ADMIN_CHANNEL_ID, or the owner chats when no channel is set) with a
 * [📦 Mark delivered] button.
 */
@Slf4j
@Component
public class TelegramOrderNotifier implements OrderNotifier {

    private final TelegramApi api;
    private final TelegramMessages msg;
    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final KhqrService khqrService;
    private final ReceiptImageService receiptImageService;
    private final StorageService storage;
    private final AppProperties props;
    private final AfterCommit afterCommit;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    public TelegramOrderNotifier(TelegramApi api, TelegramMessages msg, OrderRepository orderRepository,
            @Lazy OrderService orderService, KhqrService khqrService, ReceiptImageService receiptImageService,
            StorageService storage, AppProperties props, AfterCommit afterCommit,
            PlatformTransactionManager txManager, Clock clock) {
        this.api = api;
        this.msg = msg;
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.khqrService = khqrService;
        this.receiptImageService = receiptImageService;
        this.storage = storage;
        this.props = props;
        this.afterCommit = afterCommit;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    /** Backwards-compatible constructor for unit tests without ReceiptImageService. */
    public TelegramOrderNotifier(TelegramApi api, TelegramMessages msg, OrderRepository orderRepository,
            OrderService orderService, KhqrService khqrService, StorageService storage,
            AppProperties props, AfterCommit afterCommit, PlatformTransactionManager txManager,
            Clock clock) {
        this(api, msg, orderRepository, orderService, khqrService, null, storage, props, afterCommit, txManager, clock);
    }

    private boolean enabled() {
        return props.getTelegram().isEnabled();
    }

    // ------------------------------------------------------------------
    // OrderNotifier

    @Override
    public void paymentSubmitted(long orderId) {
        async("payment submitted", orderId, order -> {
            Long chat = order.getTelegramChatId();
            if (chat != null && order.getClientMessageId() != null) {
                api.editMessageCaption(chat, order.getClientMessageId(), msg.submittedCaption(order), null);
            }
            sendOwnerAlerts(order, msg.ownerAlert(order));
            if (order.getPaymentProofFileId() != null) {
                order.ownerAlertRefs()
                        .forEach((ownerChat, messageId) -> sendProofReply(order, ownerChat, messageId));
            }
        });
    }

    @Override
    public void confirmed(long orderId, String actor) {
        async("confirmed", orderId, order -> {
            editOwnerAlerts(order, msg.ownerAlert(order) + msg.ownerConfirmedLine(actor, order.getConfirmedAt()),
                    adminLinkKeyboard(order));
            notifyClientPaid(order);
            sendPaidAlert(order);
        });
    }

    @Override
    public void paidByBakong(long orderId) {
        async("paid by Bakong", orderId, order -> {
            // owner alerts exist only if the client had pressed "Mark as paid" before the
            // payment was found
            editOwnerAlerts(order, msg.ownerAlert(order)
                    + msg.ownerConfirmedLine(order.getConfirmedBy(), order.getConfirmedAt()), adminLinkKeyboard(order));
            notifyClientPaid(order);
            sendPaidAlert(order);
        });
    }

    @Override
    public void paymentMismatch(long orderId, boolean wasPending) {
        async("payment mismatch", orderId, order -> {
            if (wasPending) {
                Long chat = order.getTelegramChatId();
                if (chat != null && order.getClientMessageId() != null) {
                    api.editMessageCaption(chat, order.getClientMessageId(), msg.submittedCaption(order), null);
                }
                sendOwnerAlerts(order, msg.ownerAlert(order) + msg.mismatchLine(order));
            } else {
                order.ownerAlertRefs().forEach(
                        (chat, messageId) -> api.sendMessage(chat, msg.mismatchLine(order).trim(), null, messageId));
            }
        });
    }

    @Override
    public void paidAfterExpiry(long orderId) {
        async("paid after expiry", orderId, order -> {
            for (Long chat : paidAlertChats()) {
                api.sendMessage(chat, msg.paidAfterExpiryAlert(order), adminLinkKeyboard(order));
            }
            if (order.getTelegramChatId() != null) {
                api.sendMessage(order.getTelegramChatId(), msg.lateClient(order), null);
            }
        });
    }

    @Override
    public void rejected(long orderId, String actor) {
        async("rejected", orderId, order -> {
            editOwnerAlerts(order, msg.ownerAlert(order) + msg.ownerRejectedLine(actor, clock.instant()),
                    adminLinkKeyboard(order));
            if (order.getTelegramChatId() != null) {
                sendPaymentRequest(order, msg.rejectedHeadline(), true);
            }
        });
    }

    @Override
    public void accepted(long orderId, String actor) {
        async("accepted", orderId, order -> {
            String text = msg.paidAlertAccepted(order, actor);
            Map<String, Object> kb = deliverKeyboard(order, true);
            order.paidAlertRefMap().forEach((chat, messageId) -> api.editMessageText(chat, messageId, text, kb));
            if (order.getTelegramChatId() != null) {
                api.sendMessage(order.getTelegramChatId(),
                        msg.acceptedClient(order, orderService.trackingUrl(order)),
                        trackKeyboard(order));
            }
        });
    }

    @Override
    public void completed(long orderId, String actor) {
        async("completed", orderId, order -> {
            editOwnerAlerts(order, msg.ownerAlert(order) + msg.ownerConfirmedLine(
                    order.getConfirmedBy() == null ? "—" : order.getConfirmedBy(), order.getConfirmedAt())
                    + msg.ownerCompletedLine(actor, order.getCompletedAt()), adminLinkKeyboard(order));
            String delivered = msg.paidAlertDelivered(order, actor);
            order.paidAlertRefMap().forEach(
                    (chat, messageId) -> api.editMessageText(chat, messageId, delivered, adminLinkKeyboard(order)));
            if (order.getTelegramChatId() != null) {
                api.sendMessage(order.getTelegramChatId(), msg.completedClient(order), trackKeyboard(order));
            }
        });
    }

    @Override
    public void cancelled(long orderId, String actor, boolean byClient) {
        async("cancelled", orderId, order -> {
            editOwnerAlerts(order, msg.ownerAlert(order) + msg.ownerCancelledLine(actor, order.getCancelledAt()),
                    adminLinkKeyboard(order));
            Long chat = order.getTelegramChatId();
            if (chat != null) {
                if (order.getClientMessageId() != null) {
                    api.editMessageCaption(chat, order.getClientMessageId(), msg.cancelledCaption(order), null);
                }
                api.sendMessage(chat, byClient ? msg.cancelled(order) : msg.cancelledByShop(order), null);
            }
        });
    }

    @Override
    public void expired(long orderId) {
        async("expired", orderId, order -> {
            Long chat = order.getTelegramChatId();
            if (chat != null && order.getClientMessageId() != null) {
                api.editMessageCaption(chat, order.getClientMessageId(), msg.expiredCaption(order), null);
            }
        });
    }

    @Override
    public void reminder(long orderId, long minutesLeft) {
        async("reminder", orderId, order -> {
            if (order.getTelegramChatId() != null) {
                api.sendMessage(order.getTelegramChatId(), msg.reminder(order, minutesLeft), clientKeyboard(order),
                        order.getClientMessageId());
            }
        });
    }

    @Override
    public void proofReceived(long orderId, String fileId) {
        async("proof received", orderId, order -> {
            copyProofToStorage(order, fileId);
            if (order.getStatus() == OrderStatus.PENDING) {
                // Enable [Mark as paid] on the client's invoice message now that a receipt is attached
                Long chat = order.getTelegramChatId();
                if (chat != null && order.getClientMessageId() != null) {
                    long minutesLeft = Math.max(1, Duration.between(clock.instant(), order.getExpiresAt()).toMinutes());
                    boolean auto = order.getKhqrMd5() != null && props.getKhqr().isAutoCheckActive();
                    KhqrService.Kind kind = order.getKhqrString() != null ? KhqrService.Kind.DYNAMIC
                            : (khqrService.hasStaticImage() ? KhqrService.Kind.STATIC : KhqrService.Kind.NONE);
                    api.editMessageCaption(chat, order.getClientMessageId(),
                            msg.paymentCaption(order, minutesLeft, kind, null, auto), clientKeyboard(order, auto));
                }
                return;
            }
            Map<Long, Long> refs = order.ownerAlertRefs();
            if (refs.isEmpty()) {
                props.getTelegram().ownerIds().forEach(owner -> refs.put(owner, null));
            }
            refs.forEach((chat, messageId) -> sendProofReply(order, chat, fileId, messageId));
        });
    }

    // ------------------------------------------------------------------ used by
    // the bot handler

    /**
     * Sends the invoice: KHQR payment photo with the items, total and buttons
     * underneath, then remembers the
     * message id (to edit it later) and the KHQR string + md5 (for the automatic
     * Bakong check).
     * The KHQR already sent for this order is reused (so an earlier scan stays
     * valid) unless fresh = true.
     */
    public void sendPaymentRequest(Order order, String headline, boolean fresh) {
        if (!enabled() || order.getTelegramChatId() == null)
            return;
        Instant now = clock.instant();
        long minutesLeft = Math.max(1, Duration.between(now, order.getExpiresAt()).toMinutes());
        KhqrService.PaymentQr qr = !fresh && order.getKhqrString() != null && order.getKhqrMd5() != null
                ? khqrService.render(order.getKhqrString(), order.getKhqrMd5(), order.getTotal(),
                        order.getOrderNumber())
                : khqrService.build(order.getOrderNumber(), order.getTotal(), order.getExpiresAt());
        boolean auto = qr.dynamic() && props.getKhqr().isAutoCheckActive();
        String caption = msg.paymentCaption(order, minutesLeft, qr.kind(), headline, auto);
        Map<String, Object> keyboard = clientKeyboard(order, auto);
        Optional<Long> messageId = qr.png().length > 0
                ? api.sendPhoto(order.getTelegramChatId(), qr.png(), caption, keyboard)
                : Optional.empty();
        if (messageId.isEmpty()) {
            // photo failed: fall back to a text message so the client can still act
            messageId = api.sendMessage(order.getTelegramChatId(), caption, keyboard);
        }
        Optional<Long> finalId = messageId;
        tx.executeWithoutResult(s -> {
            finalId.ifPresent(id -> orderRepository.updateClientMessageId(order.getId(), id));
            if (qr.khqr() != null)
                orderRepository.updateKhqr(order.getId(), qr.khqr(), qr.md5());
        });
    }

    public void sendPaymentRequest(Order order, String headline) {
        sendPaymentRequest(order, headline, false);
    }

    /**
     * Buttons under the invoice: automatic check -> [Check payment], otherwise
     * [Mark as paid].
     */
    public Map<String, Object> clientKeyboard(Order order) {
        return clientKeyboard(order, order.getKhqrMd5() != null && props.getKhqr().isAutoCheckActive());
    }

    public Map<String, Object> clientKeyboard(Order order, boolean autoCheck) {
        Map<String, String> first = autoCheck
                ? Keyboard.callback("🔄 ពិនិត្យការបង់ប្រាក់ / Check payment", "chk:" + order.getOrderNumber())
                : Keyboard.callback("✅ បានបង់ប្រាក់ / Mark as paid", "pay:" + order.getOrderNumber());
        List<Map<String, String>> row1 = Keyboard.row(first,
                Keyboard.callback("❌ បោះបង់ / Cancel order", "cxl:" + order.getOrderNumber()));
        List<Map<String, String>> row2 = (!autoCheck && !order.hasProof())
                ? Keyboard.row(Keyboard.callback("📸 ផ្ញើរូបភាពវិក្កយបត្រ / Upload receipt", "rcp:" + order.getOrderNumber()))
                : null;
        String paymentLink = props.getKhqr().getPaymentLink();
        List<Map<String, String>> row3 = isPublicUrl(paymentLink)
                ? Keyboard.row(Keyboard.url("💳 បង់ប្រាក់តាមលីង / Pay via Link", paymentLink))
                : null;
        return Keyboard.of(row1, row2, row3);
    }

    public Map<String, Object> ownerKeyboard(Order order) {
        return Keyboard.of(
                Keyboard.row(
                        Keyboard.callback("✔ Confirm paid", "ok:" + order.getOrderNumber()),
                        Keyboard.callback("✖ Reject", "rej:" + order.getOrderNumber())));
    }

    /** Under a paid-order alert: [✅ Accepted] + [📦 Mark delivered]. */
    public Map<String, Object> deliverKeyboard(Order order) {
        return deliverKeyboard(order, false);
    }

    public Map<String, Object> deliverKeyboard(Order order, boolean accepted) {
        return Keyboard.of(
                accepted ? null
                        : Keyboard.row(Keyboard.callback("✅ Accepted · ទទួលស្គាល់", "acc:" + order.getOrderNumber())),
                Keyboard.row(Keyboard.callback("📦 Mark delivered · បានប្រគល់", "dlv:" + order.getOrderNumber())));
    }

    public void accepted(long orderId, String actor, long pressedChatId, long pressedMessageId) {
        if (!enabled())
            return;
        orderRepository.findWithItemsById(orderId).ifPresent(order -> {
            String text = msg.paidAlertAccepted(order, actor);
            Map<String, Object> kb = deliverKeyboard(order, true);
            Map<Long, Long> refs = order.paidAlertRefMap();
            refs.forEach((chat, messageId) -> api.editMessageText(chat, messageId, text, kb));
            Long stored = refs.get(pressedChatId);
            if (stored == null || stored != pressedMessageId) {
                api.editMessageText(pressedChatId, pressedMessageId, text, kb);
            }
            if (order.getTelegramChatId() != null) {
                api.sendMessage(order.getTelegramChatId(),
                        msg.acceptedClient(order, orderService.trackingUrl(order)),
                        trackKeyboard(order));
            }
        });
    }

    public Map<String, Object> adminLinkKeyboard(Order order) {
        return Keyboard.none();
    }

    /** Admin channel if configured, otherwise every owner chat. */
    public Set<Long> paidAlertChats() {
        Long channel = props.getTelegram().adminChannel();
        if (channel != null)
            return Set.of(channel);
        return new LinkedHashSet<>(props.getTelegram().ownerIds());
    }

    // ------------------------------------------------------------------ helpers

    private void notifyClientPaid(Order order) {
        Long chat = order.getTelegramChatId();
        if (chat == null)
            return;
        if (order.getClientMessageId() != null) {
            api.editMessageCaption(chat, order.getClientMessageId(), msg.paidCaption(order), null);
        }
        String trackingUrl = orderService.trackingUrl(order);
        String caption = msg.confirmedClient(order, trackingUrl);
        byte[] receiptPng = receiptImageService != null ? receiptImageService.render(order, trackingUrl) : new byte[0];
        if (receiptPng.length > 0 && api.sendPhoto(chat, receiptPng, caption, trackKeyboard(order)).isPresent()) {
            return;
        }
        api.sendMessage(chat, caption, trackKeyboard(order));
    }

    private void sendPaidAlert(Order order) {
        if (order.getStatus() != OrderStatus.SUCCESS)
            return;
        Map<Long, Long> refs = new LinkedHashMap<>();
        String text = msg.paidAlert(order);
        for (Long chat : paidAlertChats()) {
            api.sendMessage(chat, text, deliverKeyboard(order)).ifPresent(id -> {
                refs.put(chat, id);
                if (order.getPaymentProofFileId() != null) {
                    sendProofReply(order, chat, id);
                }
            });
        }
        if (paidAlertChats().isEmpty()) {
            log.warn("No admin channel / owner chat configured: paid order {} was not posted",
                    order.getOrderNumber());
        }
        if (!refs.isEmpty()) {
            tx.executeWithoutResult(s -> orderRepository.updatePaidAlertRefs(order.getId(),
                    Order.formatOwnerAlertRefs(refs)));
        }
    }

    private void sendOwnerAlerts(Order order, String text) {
        Map<Long, Long> refs = new LinkedHashMap<>();
        for (Long owner : props.getTelegram().ownerIds()) {
            api.sendMessage(owner, text, ownerKeyboard(order)).ifPresent(id -> refs.put(owner, id));
        }
        if (props.getTelegram().ownerIds().isEmpty()) {
            log.warn("TELEGRAM_OWNER_CHAT_IDS is empty: nobody was alerted about order {}", order.getOrderNumber());
        }
        tx.executeWithoutResult(s -> orderRepository.updateOwnerAlertRefs(order.getId(),
                refs.isEmpty() ? null : Order.formatOwnerAlertRefs(refs)));
    }

    /**
     * Keeps a copy of the payment screenshot in object storage (Telegram files can
     * disappear).
     */
    private void copyProofToStorage(Order order, String fileId) {
        try {
            api.downloadFile(fileId).ifPresent(bytes -> {
                String ext = UploadService.detectExtension(bytes);
                if (ext == null)
                    return;
                String key = "proofs/" + order.getOrderNumber() + "-" + UploadService.randomName().substring(0, 8)
                        + "." + ext;
                storage.put(key, bytes, UploadService.contentType(ext));
                tx.executeWithoutResult(s -> orderRepository.updatePaymentProofObject(order.getId(), key));
            });
        } catch (Exception e) {
            log.warn("Could not copy payment screenshot of {} to storage: {}", order.getOrderNumber(), e.getMessage());
        }
    }

    public Map<String, Object> trackKeyboard(Order order) {
        if (!isPublicUrl(props.site()))
            return null;
        return Keyboard.of(Keyboard.row(Keyboard.url("🔗 តាមដាន / Track order", orderService.trackingUrl(order))));
    }

    /** Telegram rejects URL buttons pointing to localhost / private hosts. */
    static boolean isPublicUrl(String url) {
        if (url == null || !url.startsWith("https://"))
            return false;
        String host = url.substring(8).split("[/:?#]")[0].toLowerCase();
        return !host.equals("localhost") && !host.startsWith("127.") && !host.startsWith("192.168.")
                && !host.startsWith("10.") && !host.endsWith(".local") && host.contains(".");
    }

    private void sendProofReply(Order order, long chat, Long replyToMessageId) {
        sendProofReply(order, chat, order.getPaymentProofFileId(), replyToMessageId);
    }

    private void sendProofReply(Order order, long chat, String fileId, Long replyToMessageId) {
        if (fileId == null)
            return;
        Optional<Long> sent = api.sendPhotoById(chat, fileId, msg.proofCaption(order), replyToMessageId);
        if (sent.isEmpty()) {
            // the file may be a document (uncompressed image) rather than a photo
            api.sendDocumentById(chat, fileId, msg.proofCaption(order), replyToMessageId);
        }
    }

    private void editOwnerAlerts(Order order, String text, Map<String, Object> keyboard) {
        order.ownerAlertRefs().forEach((chat, messageId) -> api.editMessageText(chat, messageId, text, keyboard));
    }

    private interface OrderTask {
        void run(Order order);
    }

    private void async(String what, long orderId, OrderTask task) {
        if (!enabled())
            return;
        afterCommit.run("telegram " + what + " #" + orderId, () -> orderRepository.findWithItemsById(orderId)
                .ifPresent(task::run));
    }
}
