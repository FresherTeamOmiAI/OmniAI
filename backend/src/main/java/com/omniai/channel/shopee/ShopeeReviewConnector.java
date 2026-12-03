package com.omniai.channel.shopee;

import com.omniai.sync.ProductReviewService;
import com.omniai.sync.ProductReviewService.Reason;
import com.omniai.sync.ProductReviewService.ReviewUpdate;
import com.omniai.sync.ReviewStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Trạng thái duyệt / vi phạm sản phẩm Shopee về hub (US-54, T-54.3). Owner: LucVT.
 * <p>
 * Push {@code violation_item_push}: <b>mã code và tên trường CHƯA ĐỐI CHIẾU</b> với tài liệu Shopee (đề xuất ở
 * docs/channel-api/de-xuat-event-US54-US55.md, chờ ChienPX chốt ở T-54.1). Hub đọc {@code data.item_id},
 * {@code data.item_status}, {@code data.item_status_details[]} ({@code violation_reason}, {@code suggestion}),
 * {@code data.update_time}. Push thiếu {@code item_status} thì đọc bằng {@code v2.product.get_item_base_info}.
 */
@Component
public class ShopeeReviewConnector {

    private static final Logger log = LoggerFactory.getLogger(ShopeeReviewConnector.class);
    static final String CHANNEL = "SHOPEE";
    static final int VIOLATION_ITEM_PUSH = 16;
    static final String ITEM_BASE_INFO_PATH = "/api/v2/product/get_item_base_info";

    private final ShopeeApiClient api;
    private final ProductReviewService reviews;

    public ShopeeReviewConnector(ShopeeApiClient api, ProductReviewService reviews) {
        this.api = api;
        this.reviews = reviews;
    }

    public static boolean isViolationPush(JsonNode push) {
        return push != null && push.path("code").asInt() == VIOLATION_ITEM_PUSH;
    }

    public Optional<ProductReviewService.Outcome> onViolationPush(JsonNode push) {
        JsonNode data = push.path("data");
        String itemId = data.path("item_id").asString("");
        if (itemId.isBlank() || "0".equals(itemId)) {
            log.warn("Shopee: push code {} thiếu item_id", VIOLATION_ITEM_PUSH);
            return Optional.empty();
        }
        String itemStatus = data.path("item_status").asString("");
        if (itemStatus.isBlank()) {
            itemStatus = fetchStatus(itemId);
        }
        ReviewStatus status = map(itemStatus);
        if (status == null) {
            log.info("Shopee: item {} trạng thái {} không phải trạng thái duyệt, bỏ qua", itemId, itemStatus);
            return Optional.empty();
        }
        long updated = data.path("update_time").asLong(0);
        if (updated <= 0) {
            updated = push.path("timestamp").asLong(Instant.now().getEpochSecond());
        }
        List<Reason> reasons = status == ReviewStatus.APPROVED || status == ReviewStatus.REVIEWING
                ? List.of() : reasons(data.path("item_status_details"));
        return Optional.ofNullable(reviews.apply(new ReviewUpdate(CHANNEL, itemId, status, itemStatus, reasons,
                Instant.ofEpochSecond(updated))));
    }

    /** item_status của Shopee: NORMAL, REVIEWING, BANNED, SHOPEE_DELETE; UNLIST, SELLER_DELETE là seller tự làm. */
    static ReviewStatus map(String itemStatus) {
        return switch (itemStatus) {
            case "NORMAL" -> ReviewStatus.APPROVED;
            case "REVIEWING" -> ReviewStatus.REVIEWING;
            case "BANNED", "SHOPEE_DELETE" -> ReviewStatus.BANNED;
            default -> null;
        };
    }

    static List<Reason> reasons(JsonNode details) {
        List<Reason> result = new ArrayList<>();
        if (!details.isArray()) {
            return result;
        }
        for (JsonNode d : details) {
            String reason = text(d, "violation_reason");
            String suggestion = text(d, "suggestion");
            if (reason != null || suggestion != null) {
                result.add(new Reason(text(d, "violation_type"), reason, suggestion));
            }
        }
        return result;
    }

    private String fetchStatus(String itemId) {
        JsonNode list = api.get(ITEM_BASE_INFO_PATH, Map.of("item_id_list", itemId)).path("item_list");
        return list.isArray() && !list.isEmpty() ? list.get(0).path("item_status").asString("") : "";
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).asString("");
        return value.isBlank() ? null : value;
    }
}
