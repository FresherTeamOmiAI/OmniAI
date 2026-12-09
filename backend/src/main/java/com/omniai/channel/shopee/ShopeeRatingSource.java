package com.omniai.channel.shopee;

import com.omniai.rating.RatingSource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Đánh giá sản phẩm Shopee (US-55, T-55.3). Owner: LucVT. Đọc {@code v2.product.get_comment} theo {@code item_id},
 * phân trang {@code cursor} / {@code more} / {@code next_cursor}. Tên field theo docs/channel-api/de-xuat-event-US54-US55.md,
 * <b>chưa đối chiếu</b> với Shopee thật (trang tài liệu không hiện schema; simulator T-55.1 làm theo cùng bản đề xuất); sai thì chỉ sửa ở đây. Shopee không có push đánh giá.
 */
@Component
public class ShopeeRatingSource implements RatingSource {

    static final String GET_COMMENT_PATH = "/api/v2/product/get_comment";

    private final ShopeeApiClient api;
    private final ShopeeChannelProperties props;

    public ShopeeRatingSource(ShopeeApiClient api, ShopeeChannelProperties props) {
        this.api = api;
        this.props = props;
    }

    @Override
    public String channel() {
        return "SHOPEE";
    }

    /** Tắt đồng bộ Shopee thì hub không đẩy sản phẩm lên, cũng không đọc đánh giá về. */
    @Override
    public boolean ready() {
        return props.isSyncEnabled();
    }

    @Override
    public RatingPage fetch(String externalProductId, String pageToken, int pageSize) {
        JsonNode res = api.get(GET_COMMENT_PATH, Map.of("item_id", externalProductId,
                "cursor", pageToken == null ? "" : pageToken, "page_size", Integer.toString(pageSize)));
        List<RatingItem> items = new ArrayList<>();
        for (JsonNode c : res.path("item_comment_list")) {
            long created = c.path("create_time").asLong(0);
            items.add(new RatingItem(text(c, "comment_id"), null, text(c, "order_sn"), c.path("rating_star").asInt(0),
                    text(c, "comment"), text(c, "buyer_username"),
                    created > 0 ? Instant.ofEpochSecond(created) : null));
        }
        String next = res.path("more").asBoolean(false) ? text(res, "next_cursor") : null;
        return new RatingPage(items, next);
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        if (v.isMissingNode() || v.isNull()) {
            return null;
        }
        String s = v.asString("");
        return s.isBlank() ? null : s;
    }
}
