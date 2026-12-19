package com.shop.application.telegram.service;

import com.shop.application.telegram.repository.TelegramUpdateStore;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.config.AppProperties;
import com.shop.application.order.entity.Order;
import com.shop.application.order.service.OrderPaymentService;
import com.shop.application.order.repository.OrderRepository;
import com.shop.application.order.service.OrderService;
import com.shop.application.order.entity.OrderStatus;
import com.shop.application.stats.service.StatsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TelegramCallbackPermissionTest {

    private static final long OWNER = 1001L;
    private static final long OWNER_GROUP = -100200300L;
    private static final long STRANGER = 4242L;

    private final ObjectMapper mapper = new ObjectMapper();
    private TelegramApi api;
    private OrderPaymentService payments;
    private TelegramUpdateHandler handler;
    private Order order;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties();
        props.getTelegram().setBotToken("123:abc");
        props.getTelegram().setOwnerChatIds(OWNER + ", " + OWNER_GROUP);

        api = mock(TelegramApi.class);
        payments = mock(OrderPaymentService.class);
        OrderRepository orders = mock(OrderRepository.class);
        TelegramUpdateStore store = mock(TelegramUpdateStore.class);
        when(store.markProcessed(anyLong())).thenReturn(true);

        order = new Order();
        order.setId(9L);
        order.setOrderNumber("LSB-XYZ789");
        order.setStatus(OrderStatus.PAYMENT_SUBMITTED);
        order.setMode(com.shop.application.order.entity.SellingMode.RETAIL);
        order.setCustomerName("Dara");
        order.setPhone("012345678");
        order.setTotal(new java.math.BigDecimal("31.80"));
        when(orders.findByOrderNumber("LSB-XYZ789")).thenReturn(Optional.of(order));
        when(orders.findWithItemsById(9L)).thenReturn(Optional.of(order));
        when(payments.confirm(eq(9L), anyString())).thenReturn(order);
        when(payments.reject(eq(9L), anyString())).thenReturn(order);

        TelegramMessages messages = new TelegramMessages(props);
        TelegramOrderNotifier notifier = mock(TelegramOrderNotifier.class);
        handler = new TelegramUpdateHandler(api, messages, store, notifier, payments, orders,
                mock(OrderService.class), mock(StatsService.class), props, Clock.systemUTC());
    }

    private JsonNode callback(long updateId, long fromId, long chatId, String data) {
        return mapper.createObjectNode()
                .put("update_id", updateId)
                .set("callback_query", mapper.createObjectNode()
                        .put("id", "cb" + updateId)
                        .put("data", data)
                        .<com.fasterxml.jackson.databind.node.ObjectNode>set("from", mapper.createObjectNode()
                                .put("id", fromId).put("first_name", "Sok"))
                        .set("message", mapper.createObjectNode()
                                .put("message_id", 77)
                                .set("chat", mapper.createObjectNode().put("id", chatId)
                                        .put("type", chatId < 0 ? "supergroup" : "private"))));
    }

    @Test
    void permissionRules() {
        Set<Long> owners = Set.of(OWNER, OWNER_GROUP);
        assertThat(TelegramPermissions.isOwner(OWNER, OWNER, owners)).isTrue();
        assertThat(TelegramPermissions.isOwner(STRANGER, STRANGER, owners)).isFalse();
        // any member of the owner group may confirm inside that group
        assertThat(TelegramPermissions.isOwner(STRANGER, OWNER_GROUP, owners)).isTrue();
        // a stranger in another group may not
        assertThat(TelegramPermissions.isOwner(STRANGER, -999L, owners)).isFalse();
        // the owner may act from anywhere (from.id is checked)
        assertThat(TelegramPermissions.isOwner(OWNER, -999L, owners)).isTrue();
        assertThat(TelegramPermissions.isOwner(OWNER, OWNER, Set.of())).isFalse();
    }

    @Test
    void strangerCannotConfirmOrReject() {
        handler.handle(callback(1, STRANGER, STRANGER, "ok:LSB-XYZ789"));
        handler.handle(callback(2, STRANGER, STRANGER, "rej:LSB-XYZ789"));
        verify(payments, never()).confirm(anyLong(), anyString());
        verify(payments, never()).reject(anyLong(), anyString());
        // still answered, with an alert
        verify(api).answerCallback(eq("cb1"), anyString(), eq(true));
        verify(api).answerCallback(eq("cb2"), anyString(), eq(true));
    }

    @Test
    void ownerCanConfirm() {
        handler.handle(callback(3, OWNER, OWNER, "ok:LSB-XYZ789"));
        verify(payments).confirm(eq(9L), eq("Sok"));
        verify(api).answerCallback(eq("cb3"), anyString(), eq(false));
    }

    @Test
    void ownerGroupMemberCanReject() {
        handler.handle(callback(4, STRANGER, OWNER_GROUP, "rej:LSB-XYZ789"));
        verify(payments).reject(eq(9L), eq("Sok"));
    }

    @Test
    void everyCallbackIsAnsweredEvenUnknownOnes() {
        handler.handle(callback(5, STRANGER, STRANGER, "garbage"));
        handler.handle(callback(6, STRANGER, STRANGER, "zzz:LSB-XYZ789"));
        verify(api, times(1)).answerCallback(eq("cb5"), eq(null), eq(false));
        verify(api, times(1)).answerCallback(eq("cb6"), eq(null), eq(false));
    }

    @Test
    void clientMarkPaidUsesTheCallbackChat() {
        handler.handle(callback(7, STRANGER, STRANGER, "pay:LSB-XYZ789"));
        verify(payments).markPaid("LSB-XYZ789", STRANGER);
    }
}
