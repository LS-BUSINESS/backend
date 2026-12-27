package com.shop.application.order.service;

import com.shop.application.order.entity.Order;
import com.shop.application.order.entity.OrderStatus;
import com.shop.application.order.entity.SellingMode;
import com.shop.application.order.repository.OrderRepository;

import com.shop.common.ApiException;
import com.shop.common.PageResponse;
import com.shop.config.AppProperties;
import com.shop.application.order.dto.OrderDtos.AdminOrderDetail;
import com.shop.application.order.dto.OrderDtos.AdminOrderSummary;
import com.shop.application.order.dto.OrderDtos.ItemDto;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AdminOrderService {

    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final AppProperties props;

    public record Filter(List<OrderStatus> statuses, SellingMode mode, LocalDate from, LocalDate to, String search) {
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminOrderSummary> search(Filter f, int page, int size, String sort) {
        Sort order = switch (sort == null ? "" : sort) {
            case "oldest" -> Sort.by(Sort.Direction.ASC, "createdAt");
            case "total_desc" -> Sort.by(Sort.Direction.DESC, "total");
            case "paid_marked" -> Sort.by(Sort.Direction.ASC, "paidMarkedAt");
            case "confirmed_desc" -> Sort.by(Sort.Direction.DESC, "confirmedAt");
            default -> Sort.by(Sort.Direction.DESC, "createdAt");
        };
        var pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200), order.and(Sort.by("id")));
        return PageResponse.of(orderRepository.findAll(spec(f), pageable), AdminOrderSummary::of);
    }

    @Transactional(readOnly = true)
    public List<Order> findForExport(Filter f) {
        return orderRepository.findAll(spec(f), Sort.by(Sort.Direction.ASC, "createdAt"));
    }

    @Transactional(readOnly = true)
    public AdminOrderDetail detail(long id) {
        Order o = orderRepository.findWithItemsById(id).orElseThrow(() -> ApiException.notFound("Order"));
        return new AdminOrderDetail(o.getId(), o.getOrderNumber(), o.getMode(), o.getStatus(), o.getCustomerName(),
                o.getPhone(), o.getNote(), o.getTelegramChatId(), o.getTelegramUsername(),
                o.getItems().stream().map(ItemDto::of).toList(), o.itemCount(), o.getSubtotal(), o.getDiscount(),
                o.getTotal(), o.hasProof(), o.getRejectCount(), o.getCreatedAt(),
                o.getExpiresAt(), o.getPaidMarkedAt(), o.getConfirmedAt(), o.getConfirmedBy(),
                o.getAcceptedAt(), o.getAcceptedBy(), o.getCancelledAt(),
                o.getCompletedAt(), orderService.trackingUrl(o), o.getPaidVia(), o.getBakongHash(), o.getPaidAmount(),
                o.getPaidFromAccount());
    }

    /** Where the payment screenshot is: object key in storage (preferred) and/or Telegram file id. */
    public record ProofRef(String objectKey, String telegramFileId) {
    }

    @Transactional(readOnly = true)
    public ProofRef proofRef(long id) {
        Order o = orderRepository.findById(id).orElseThrow(() -> ApiException.notFound("Order"));
        if (!o.hasProof()) throw ApiException.notFound("Payment screenshot");
        return new ProofRef(o.getPaymentProofObject(), o.getPaymentProofFileId());
    }

    private Specification<Order> spec(Filter f) {
        var zone = props.zone();
        return (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (f.statuses() != null && !f.statuses().isEmpty()) p.add(root.get("status").in(f.statuses()));
            if (f.mode() != null) p.add(cb.equal(root.get("mode"), f.mode()));
            if (f.from() != null) {
                p.add(cb.greaterThanOrEqualTo(root.get("createdAt"), f.from().atStartOfDay(zone).toInstant()));
            }
            if (f.to() != null) {
                p.add(cb.lessThan(root.get("createdAt"), f.to().plusDays(1).atStartOfDay(zone).toInstant()));
            }
            if (f.search() != null && !f.search().isBlank()) {
                String like = "%" + f.search().trim().toLowerCase()
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                p.add(cb.or(
                        cb.like(cb.lower(root.get("orderNumber")), like, '\\'),
                        cb.like(cb.lower(root.get("customerName")), like, '\\'),
                        cb.like(cb.lower(root.get("phone")), like, '\\'),
                        cb.like(cb.lower(cb.coalesce(root.<String>get("telegramUsername"), "")), like, '\\')));
            }
            return cb.and(p.toArray(Predicate[]::new));
        };
    }
}
