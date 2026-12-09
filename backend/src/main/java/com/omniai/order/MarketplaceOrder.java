package com.omniai.order;

import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Đơn sàn đã đọc từ API chi tiết đơn của sàn (TikTok Get Order Detail, Shopee get_order_detail), trước khi lưu
 * (T-51.3, US-51). Connector từng kênh chuyển DTO của sàn về dạng này; {@link MarketplaceOrderService} lưu.
 *
 * @param channel         SHOPEE hoặc TIKTOK
 * @param buyerExternalId TikTok {@code user_id}, Shopee {@code buyer_user_id}; null nếu sàn không trả
 * @param status          trạng thái gốc của sàn
 * @param totalAmount     VND khách trả
 * @param createdAt       {@code create_time} của sàn
 * @param updatedAt       {@code update_time} của sàn, dùng để bỏ qua webhook cũ
 * @param recipient       người nhận (T-37.3); null khi sàn chưa trả (TikTok UNPAID / ON_HOLD)
 */
public record MarketplaceOrder(String channel, String externalOrderId, String buyerExternalId, String status,
                               long totalAmount, Instant createdAt, Instant updatedAt, List<Line> lines,
                               Recipient recipient) {

    /** 1 SKU trong đơn; sàn tách theo đơn vị (TikTok) thì connector đã gộp lại theo SKU. */
    public record Line(String sku, String productName, long unitPrice, int quantity) {
    }

    /**
     * Người nhận, chỉ phần cần để so danh tính (US-37, V33): không có số nhà, đường. Constructor tự chuẩn hoá: trim,
     * rỗng thành null, cắt theo độ dài cột, SĐT chỉ giữ 3 số cuối ({@code *******456}) dù sàn trả đầy đủ hay che kiểu
     * khác (TikTok {@code (+84)9***-**456}).
     *
     * @param province tỉnh / thành
     * @param district cấp dưới tỉnh (quận / huyện, hoặc phường / xã với địa chỉ 2 cấp từ 07/2025)
     */
    public record Recipient(String name, String phone, String province, String district) {

        static final int VISIBLE_PHONE_DIGITS = 3;
        private static final Set<String> COUNTRY = Set.of("viet nam", "vietnam", "vn");

        public Recipient {
            name = clean(name, 100);
            phone = maskPhone(phone);
            province = clean(province, 100);
            district = clean(district, 100);
        }

        public boolean isEmpty() {
            return name == null && phone == null && province == null && district == null;
        }

        /**
         * Người nhận từ dữ liệu sàn. Thiếu tỉnh / quận thì tách từ địa chỉ đầy đủ dạng "..., quận, tỉnh[, Việt Nam]":
         * đoạn cuối là tỉnh, đoạn kề trước là quận. Phần còn lại (số nhà, đường) bỏ đi.
         *
         * @return null nếu không có gì
         */
        public static Recipient of(String name, String phone, String province, String district, String fullAddress) {
            if (blank(province) || blank(district)) {
                List<String> parts = new ArrayList<>();
                for (String p : fullAddress == null ? new String[0] : fullAddress.split(",")) {
                    if (!p.isBlank()) {
                        parts.add(p.trim());
                    }
                }
                if (!parts.isEmpty() && COUNTRY.contains(fold(parts.getLast()))) {
                    parts.removeLast();
                }
                if (blank(province) && !parts.isEmpty()) {
                    province = parts.getLast();
                }
                if (blank(district) && parts.size() >= 2) {
                    district = parts.get(parts.size() - 2);
                }
            }
            Recipient r = new Recipient(name, phone, province, district);
            return r.isEmpty() ? null : r;
        }

        /** Chỉ giữ 3 số cuối; cuối chuỗi bị che (không đủ 3 số nhìn thấy) thì coi như không có SĐT. */
        static String maskPhone(String phone) {
            if (blank(phone)) {
                return null;
            }
            String kept = phone.replaceAll("[^0-9*xX]", "");
            if (kept.length() < VISIBLE_PHONE_DIGITS) {
                return null;
            }
            String tail = kept.substring(kept.length() - VISIBLE_PHONE_DIGITS);
            if (!tail.chars().allMatch(Character::isDigit)) {
                return null;
            }
            return "*".repeat(7) + tail;
        }

        private static String clean(String s, int max) {
            if (blank(s)) {
                return null;
            }
            String t = s.trim().replaceAll("\\s+", " ");
            return t.length() > max ? t.substring(0, max) : t;
        }

        private static boolean blank(String s) {
            return s == null || s.isBlank();
        }

        private static String fold(String s) {
            return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replace('đ', 'd')
                    .replace('Đ', 'D').toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").trim();
        }
    }

    public MarketplaceOrder {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    /** Đơn chưa có người nhận (đơn UNPAID của TikTok, test cũ). */
    public MarketplaceOrder(String channel, String externalOrderId, String buyerExternalId, String status,
                            long totalAmount, Instant createdAt, Instant updatedAt, List<Line> lines) {
        this(channel, externalOrderId, buyerExternalId, status, totalAmount, createdAt, updatedAt, lines, null);
    }

    /** Bản sao với trạng thái khác (đã chuẩn hoá, T-57.5). */
    public MarketplaceOrder withStatus(String newStatus) {
        return new MarketplaceOrder(channel, externalOrderId, buyerExternalId, newStatus, totalAmount, createdAt,
                updatedAt, lines, recipient);
    }
}
