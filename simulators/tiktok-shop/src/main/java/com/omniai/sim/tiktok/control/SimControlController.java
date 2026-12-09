package com.omniai.sim.tiktok.control;

import com.omniai.sim.tiktok.order.OrderBook;
import com.omniai.sim.tiktok.order.OrderModels;
import com.omniai.sim.tiktok.product.ProductCatalog;
import com.omniai.sim.tiktok.promotion.PromotionBook;
import com.omniai.sim.tiktok.review.ReviewBook;
import com.omniai.sim.tiktok.promotion.PromotionModels;
import com.omniai.sim.tiktok.product.ProductModels;

import com.omniai.sim.tiktok.auth.TokenStore;
import com.omniai.sim.tiktok.cs.CsModels.Message;
import com.omniai.sim.tiktok.cs.CustomerService;
import com.omniai.sim.tiktok.event.WebhookDispatcher;
import com.omniai.sim.tiktok.event.WebhookRegistry;
import com.omniai.sim.tiktok.ui.ApiCallLog;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * API điều khiển chỉ có ở simulator (/sim/*): đóng vai buyer, bật lỗi, xem log webhook, reset.
 * Không có trên sàn thật, không qua GatewayFilter. JSON vẫn snake_case cho đồng bộ.
 */
@RestController
@RequestMapping("/sim")
public class SimControlController {

    private final CustomerService cs;
    private final WebhookDispatcher webhooks;
    private final WebhookRegistry registry;
    private final TokenStore tokens;
    private final Faults faults;
    private final ProductCatalog products;
    private final ApiCallLog apiCalls;
    private final OrderBook orders;
    private final PromotionBook promotions;
    private final ReviewBook reviews;

    public SimControlController(CustomerService cs, WebhookDispatcher webhooks, WebhookRegistry registry,
                                TokenStore tokens, Faults faults, ProductCatalog products, ApiCallLog apiCalls,
                                OrderBook orders, PromotionBook promotions, ReviewBook reviews) {
        this.reviews = reviews;
        this.cs = cs;
        this.webhooks = webhooks;
        this.registry = registry;
        this.tokens = tokens;
        this.faults = faults;
        this.products = products;
        this.apiCalls = apiCalls;
        this.orders = orders;
        this.promotions = promotions;
    }

    /** wait_ms > 0: chờ shop trả lời trong hội thoại đó tối đa wait_ms (bench dùng để đo độ trễ đầu-cuối). */
    public record BuyerMessageRequest(@NotBlank String buyerUserId, String nickname,
                                      @NotBlank @Size(max = 2000) String text,
                                      @Min(0) @Max(60_000) Long waitMs) {
    }

    public record BuyerMessageResponse(String conversationId, String messageId, String ttsNotificationId,
                                       boolean newConversation, Message reply, Long replyLatencyMs) {
    }

    @PostMapping("/buyer/messages")
    public BuyerMessageResponse buyerMessage(@Valid @RequestBody BuyerMessageRequest body) {
        long started = System.nanoTime();
        var result = cs.buyerSays(body.buyerUserId(), body.nickname(), body.text());
        long waitMs = body.waitMs() == null ? 0 : body.waitMs();
        CompletableFuture<Message> reply = waitMs > 0 ? cs.expectReply(result.conversationId()) : null;
        String notificationId = cs.notifyBuyerMessage(result.conversationId(), result.message());
        Message got = reply == null ? null : CustomerService.await(reply, Duration.ofMillis(waitMs)).orElse(null);
        Long latency = got == null ? null : (System.nanoTime() - started) / 1_000_000;
        return new BuyerMessageResponse(result.conversationId(), result.message().id(), notificationId,
                result.newConversation(), got, latency);
    }

    @GetMapping("/faults")
    public Faults.Snapshot faults() {
        return faults.snapshot();
    }

    @PostMapping("/faults")
    public Faults.Snapshot updateFaults(@RequestBody Faults.Update update) {
        return faults.apply(update);
    }

    /** Cho token hết hạn ngay. kind=access: chỉ access token; kind=refresh: cả refresh token (phải ủy quyền lại). */
    @PostMapping("/tokens/expire")
    public Map<String, Object> expireTokens(@RequestParam(defaultValue = "access") String kind) {
        if (!kind.equals("access") && !kind.equals("refresh")) {
            throw new IllegalArgumentException("kind phải là access hoặc refresh");
        }
        return Map.of("expired", tokens.expireAll(kind.equals("refresh")), "kind", kind);
    }

    @GetMapping("/deliveries")
    public List<WebhookDispatcher.Delivery> deliveries() {
        return webhooks.deliveries();
    }

    /** Sản phẩm hub đã đẩy lên (Create/Edit Product, Update Price/Inventory), để đối chiếu với hub (US-50). */
    @GetMapping("/products")
    public List<ProductModels.StoredProduct> products() {
        return products.all();
    }

    /** Buyer đặt đơn (T-51.2): sàn giữ hàng, lưu đơn, bắn ORDER_STATUS_CHANGE. status: UNPAID hoặc AWAITING_SHIPMENT. */
    public record PlaceOrderRequest(@NotBlank String buyerUserId, List<OrderBook.Item> items, String buyerMessage,
                                    String status, @Min(0) Long shippingFee, @Min(0) Long sellerDiscount,
                                    @Size(max = 64) String voucherCode, Long deliveryDueTime) {
    }

    /**
     * T-59.4: nhận thêm phí ship, giảm giá của shop (flash sale + voucher), mã voucher và hạn giao (Unix giây), để hub
     * đặt đơn thay khách khi khách nhắn "tạo đơn" trong chat. Không truyền thì như cũ (bằng 0).
     */
    @PostMapping("/orders")
    public OrderModels.Order placeOrder(@Valid @RequestBody PlaceOrderRequest body) {
        OrderModels.Pricing pricing = new OrderModels.Pricing(
                body.shippingFee() == null ? 0 : body.shippingFee(),
                body.sellerDiscount() == null ? 0 : body.sellerDiscount(),
                body.voucherCode(), body.deliveryDueTime());
        return orders.place(body.buyerUserId(), body.items(), body.buyerMessage(), body.status(), pricing);
    }

    /** Trang đơn cho buyer (T-59.4): đơn + mã voucher + link mở thẳng dialog đơn trên /ui. */
    @GetMapping("/orders/{orderId}")
    public ResponseEntity<OrderModels.SimOrderView> order(@PathVariable String orderId) {
        return orders.get(orderId)
                .map(o -> ResponseEntity.ok(new OrderModels.SimOrderView(o, orders.voucherCode(o.id()).orElse(null),
                        ServletUriComponentsBuilder.fromCurrentContextPath().path("/ui/index.html")
                                .fragment("order=" + o.id()).toUriString())))
                .orElse(ResponseEntity.notFound().build());
    }

    public record StatusRequest(@NotBlank String status) {
    }

    /** Sàn đổi trạng thái đơn (trả tiền, giao, hoàn tất, huỷ); mỗi lần đổi bắn ORDER_STATUS_CHANGE. */
    @PostMapping("/orders/{orderId}/status")
    public OrderModels.Order changeOrderStatus(@PathVariable String orderId, @Valid @RequestBody StatusRequest body) {
        return orders.changeStatus(orderId, body.status());
    }

    @GetMapping("/orders")
    public List<OrderModels.Order> orders() {
        return orders.all();
    }

    /** Khuyến mãi hub đã tạo trên sàn (T-52.3), mới trước, kèm giá theo SKU và trạng thái tính theo giờ. */
    @GetMapping("/promotions")
    public List<PromotionModels.Activity> promotions() {
        return promotions.all();
    }

    /** Xóa hội thoại, token, webhook đã đăng ký, sản phẩm, đơn, đánh giá, log giao webhook, log API của /ui và tắt mọi fault. */
    @PostMapping("/reset")
    public Map<String, Object> reset() {
        cs.clear();
        tokens.clear();
        registry.clear();
        webhooks.clear();
        faults.reset();
        products.clear();
        orders.clear();
        promotions.clear();
        reviews.clear();
        apiCalls.clear();
        return Map.of("reset", true);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Map<String, Object>> invalid(MethodArgumentNotValidException e) {
        return ResponseEntity.badRequest().body(Map.of("error", "invalid_request", "fields",
                e.getBindingResult().getFieldErrors().stream().map(f -> f.getField() + " " + f.getDefaultMessage()).toList()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, Object>> badArgument(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", "invalid_request", "message", e.getMessage()));
    }
}
