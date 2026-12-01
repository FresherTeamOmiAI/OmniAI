package com.omniai.order;

import com.omniai.common.PageResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin > Đơn sàn (US-53, T-53.1): danh sách đơn Shopee / TikTok đã về hub, xác nhận, huỷ. Basic ADMIN như mọi
 * {@code /api/admin/**}. Owner: LucVT.
 */
@RestController
@RequestMapping("/api/admin/orders")
public class AdminMarketplaceOrderController {

    public record CancelRequest(String reason) {
    }

    private final AdminMarketplaceOrderService service;

    public AdminMarketplaceOrderController(AdminMarketplaceOrderService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<AdminMarketplaceOrderService.AdminOrderView> list(
            @RequestParam(required = false) String channel, @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return service.list(channel, status, page, size);
    }

    @PostMapping("/{id}/confirm")
    public AdminMarketplaceOrderService.AdminOrderView confirm(@PathVariable long id) {
        return service.confirm(id);
    }

    @PostMapping("/{id}/cancel")
    public AdminMarketplaceOrderService.AdminOrderView cancel(@PathVariable long id, @RequestBody CancelRequest request) {
        return service.cancel(id, request == null ? null : request.reason());
    }

    @ExceptionHandler(AdminMarketplaceOrderService.OrderNotFound.class)
    ProblemDetail notFound(RuntimeException e) {
        return problem(HttpStatus.NOT_FOUND, "Không tìm thấy", e.getMessage(), "order_not_found");
    }

    @ExceptionHandler(AdminMarketplaceOrderService.OrderActionNotAllowed.class)
    ProblemDetail notAllowed(RuntimeException e) {
        return problem(HttpStatus.CONFLICT, "Không thực hiện được", e.getMessage(), "order_action_not_allowed");
    }

    @ExceptionHandler(AdminMarketplaceOrderService.ChannelNotSupported.class)
    ProblemDetail notSupported(RuntimeException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Kênh chưa hỗ trợ", e.getMessage(), "channel_not_supported");
    }

    /** Sàn từ chối hoặc lỗi khi đẩy trạng thái: hub không đổi gì. */
    @ExceptionHandler(OrderStatusPushFailed.class)
    ProblemDetail pushFailed(RuntimeException e) {
        return problem(HttpStatus.BAD_GATEWAY, "Sàn không nhận", e.getMessage(), "marketplace_rejected");
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail, String code) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        pd.setProperty("code", code);
        return pd;
    }
}
