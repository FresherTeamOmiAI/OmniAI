package com.omniai.order.chat;

import com.omniai.brain.BrainOrderRequest;
import com.omniai.catalog.Product;
import com.omniai.catalog.ProductRepository;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import com.omniai.interest.CustomerInterests;
import com.omniai.interest.CustomerProductInterest;
import com.omniai.promotion.PromotionService;
import com.omniai.promotion.PromotionView;
import com.omniai.sync.ProductSyncRepository;
import com.omniai.sync.ProductSyncState;
import com.omniai.sync.SyncAspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

import java.text.NumberFormat;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Lên đơn thay khách khi khách nhắn "tạo đơn mua cho tôi" trong chat sàn (US-59, T-59.4, decisions #110). Brain đã chọn
 * SKU + số lượng ({@link BrainOrderRequest}); ở đây hub tính tiền (giá kênh, flash sale, voucher, phí ship), gọi
 * simulator đặt đơn đứng tên chính người mua đang chat, ghi ORDERED vào sản phẩm khách quan tâm, rồi ghép câu tóm tắt.
 * Câu không có link và không nhắc kênh khác: link đơn đi bằng thẻ đơn (decisions #111). Lỗi thì trả câu cố định, không
 * chuyển nhân viên.
 */
@Service
@EnableConfigurationProperties(DemoOrderProperties.class)
public class ChatOrderPlacement {

    private static final Logger log = LoggerFactory.getLogger(ChatOrderPlacement.class);
    static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    static final String NOT_FOUND = "Shop không tìm thấy sản phẩm này đang bán nên chưa lên đơn được ạ.";
    static final String NOT_ON_CHANNEL = "Sản phẩm này hiện chưa bán trên kênh này nên shop chưa lên đơn được ạ.";
    static final String OUT_OF_STOCK = "%s hiện %s nên shop chưa lên đơn được ạ.";
    public static final String FAILED_REPLY = "Shop chưa lên được đơn lúc này, bạn thử nhắn lại sau ít phút giúp shop nhé.";
    static final String FAILED = FAILED_REPLY;
    static final String DISABLED = "Bạn bấm Mua ngay ở trang sản phẩm để đặt hàng nhé, shop giữ đúng giá và khuyến mãi đang chạy.";

    /** Câu trả lời + mã đơn (null khi không lên được đơn). */
    public record Placement(String text, String orderId) {
    }

    private final ProductRepository products;
    private final PromotionService promotions;
    private final ProductSyncRepository listings;
    private final CustomerInterests interests;
    private final SimulatorOrderGateway gateway;
    private final DemoOrderProperties props;
    private final Clock clock;

    public ChatOrderPlacement(ProductRepository products, PromotionService promotions, ProductSyncRepository listings,
                              CustomerInterests interests, SimulatorOrderGateway gateway, DemoOrderProperties props,
                              Clock clock) {
        this.products = products;
        this.promotions = promotions;
        this.listings = listings;
        this.interests = interests;
        this.gateway = gateway;
        this.props = props;
        this.clock = clock;
    }

    public static boolean supports(ChannelType channel) {
        return channel == ChannelType.TIKTOK || channel == ChannelType.SHOPEE;
    }

    public Placement place(CanonicalMessage message, BrainOrderRequest request) {
        if (!props.enabled()) {
            return new Placement(DISABLED, null);
        }
        ChannelType channel = message.channel();
        int quantity = Math.max(1, Math.min(20, request.quantity()));
        Optional<Product> found = products.findBySkuAndActiveTrue(request.sku().trim().toUpperCase(Locale.ROOT));
        if (found.isEmpty()) {
            return new Placement(NOT_FOUND, null);
        }
        Product product = found.get();
        Long listPrice = product.getPrices() == null ? null : product.getPrices().get(channel.name());
        if (listPrice == null || listPrice <= 0) {
            return new Placement(NOT_ON_CHANNEL, null);
        }
        if (product.getStock() < quantity) {
            String left = product.getStock() <= 0 ? "hết hàng" : "chỉ còn " + product.getStock();
            return new Placement(OUT_OF_STOCK.formatted(product.getName(), left), null);
        }
        ChatOrderQuote quote = ChatOrderQuote.of(product.getSku(), listPrice, quantity, activePromotions(channel, product),
                props.shippingFee(), props.freeShipFrom());
        int days = channel == ChannelType.TIKTOK ? props.tiktokDays() : props.shopeeDays();
        LocalDate due = LocalDate.now(clock.withZone(VN)).plusDays(days);
        String orderId;
        try {
            orderId = channel == ChannelType.TIKTOK
                    ? gateway.placeTiktok(tiktokBody(message, product, quote, due))
                    : gateway.placeShopee(shopeeBody(message, product, quote, days));
        } catch (SimulatorOrderGateway.OrderRejected | IllegalStateException e) {
            log.warn("Lên đơn {} x{} cho {} {} lỗi: {}", product.getSku(), quantity, channel, message.channelUserId(),
                    e.getMessage());
            return new Placement(FAILED, null);
        }
        if (orderId == null || orderId.isBlank()) {
            return new Placement(FAILED, null);
        }
        log.info("Bot lên đơn {} ({} x{}, tổng {}) cho {} {}", orderId, product.getSku(), quantity, quote.total(),
                channel, message.channelUserId());
        try {
            interests.record(message.customerId(), product.getSku(), channel, CustomerProductInterest.Kind.ORDERED);
        } catch (RuntimeException e) {
            log.error("Không ghi được sản phẩm khách đã đặt {}: {}", orderId, e.toString());
        }
        return new Placement(summary(orderId, product, quote, due), orderId);
    }

    private List<PromotionView> activePromotions(ChannelType channel, Product product) {
        try {
            return promotions.visible(channel.name(), product.getSku(), 0);
        } catch (RuntimeException e) {
            log.warn("Không đọc được khuyến mãi {} của {}, lên đơn giá niêm yết: {}", channel, product.getSku(),
                    e.toString());
            return List.of();
        }
    }

    private static Map<String, Object> tiktokBody(CanonicalMessage message, Product product, ChatOrderQuote quote,
                                                  LocalDate due) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("buyer_user_id", message.channelUserId());
        body.put("items", List.of(Map.of("seller_sku", product.getSku(), "quantity", quote.quantity())));
        body.put("buyer_message", "Đặt qua chat với shop");
        body.put("status", "AWAITING_SHIPMENT");
        body.put("shipping_fee", quote.shippingFee());
        body.put("seller_discount", quote.sellerDiscount());
        if (quote.voucherCode() != null) {
            body.put("voucher_code", quote.voucherCode());
        }
        body.put("delivery_due_time", due.atTime(18, 0).atZone(VN).toEpochSecond());
        return body;
    }

    private Map<String, Object> shopeeBody(CanonicalMessage message, Product product, ChatOrderQuote quote, int days) {
        long buyerId;
        try {
            buyerId = Long.parseLong(message.channelUserId());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("from_id Shopee không phải số: " + message.channelUserId());
        }
        String itemId = listings.findById(new ProductSyncState.Key(product.getId(), ChannelType.SHOPEE.name(),
                SyncAspect.PRODUCT)).map(ProductSyncState::getExternalId).orElse(null);
        if (itemId == null || itemId.isBlank()) {
            throw new IllegalStateException("Sản phẩm " + product.getSku() + " chưa lên Shopee (chưa có item_id)");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("item_id", Long.parseLong(itemId));
        body.put("item_sku", product.getSku());
        body.put("item_name", product.getName());
        body.put("quantity", quote.quantity());
        body.put("price", quote.unitPrice());
        body.put("status", "READY_TO_SHIP");
        body.put("cod", true);
        body.put("days_to_ship", 2);
        body.put("delivery_days", days);
        body.put("estimated_shipping_fee", quote.shippingFee());
        body.put("voucher_from_seller", quote.voucherDiscount());
        if (quote.voucherCode() != null) {
            body.put("voucher_code", quote.voucherCode());
        }
        body.put("buyer_user_id", buyerId);
        body.put("message_to_seller", "Đặt qua chat với shop");
        body.put("deliver", true);
        return body;
    }

    /** Câu tóm tắt đơn: không URL, không tên kênh khác (luật sàn), số tiền lấy từ {@link ChatOrderQuote}. */
    static String summary(String orderId, Product product, ChatOrderQuote quote, LocalDate due) {
        StringBuilder text = new StringBuilder("Shop đã lên đơn ").append(orderId).append(" cho bạn: ")
                .append(product.getName()).append(" x").append(quote.quantity())
                .append(", đơn giá ").append(vnd(quote.unitPrice()));
        if (quote.flashDiscount() > 0) {
            text.append(" (giá flash sale, niêm yết ").append(vnd(quote.listPrice())).append(")");
        }
        text.append(".");
        if (quote.voucherCode() != null) {
            text.append(" Đã áp voucher ").append(quote.voucherCode()).append(" giảm ").append(vnd(quote.voucherDiscount()))
                    .append(".");
        }
        text.append(" Phí vận chuyển ").append(quote.shippingFee() == 0 ? "miễn phí" : vnd(quote.shippingFee()))
                .append(". Tổng thanh toán ").append(vnd(quote.total()))
                .append(", dự kiến giao ").append(DAY.format(due))
                .append(". Bạn bấm vào thẻ đơn bên dưới để xem chi tiết nhé.");
        return text.toString();
    }

    static String vnd(long amount) {
        NumberFormat format = NumberFormat.getIntegerInstance(Locale.of("vi", "VN"));
        return format.format(amount) + "đ";
    }
}
