package com.omniai.order.chat;

import com.omniai.promotion.Promotion;
import com.omniai.promotion.PromotionView;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Tiền của đơn hub lên thay khách (T-59.4), tính tất định từ giá niêm yết của kênh và khuyến mãi đang chạy ở kênh đó:
 * flash sale lấy giá sale thấp nhất của SKU; voucher lấy món giảm nhiều nhất mà đơn đủ điều kiện (tính trên tiền hàng
 * sau flash sale); miễn phí ship khi tiền hàng sau giảm từ {@code freeShipFrom}.
 *
 * @param unitPrice       đơn giá sau flash sale
 * @param flashDiscount   tổng giảm nhờ flash sale (cả đơn)
 * @param voucherCode     mã voucher đã áp, null nếu không có
 * @param voucherDiscount số tiền voucher giảm
 */
public record ChatOrderQuote(long listPrice, int quantity, long unitPrice, String flashSaleName, long flashDiscount,
                             String voucherCode, long voucherDiscount, long shippingFee) {

    public long itemsAmount() {
        return listPrice * quantity;
    }

    /** Tiền hàng sau flash sale và voucher. */
    public long goodsAfterDiscount() {
        return itemsAmount() - flashDiscount - voucherDiscount;
    }

    public long sellerDiscount() {
        return flashDiscount + voucherDiscount;
    }

    public long total() {
        return goodsAfterDiscount() + shippingFee;
    }

    public static ChatOrderQuote of(String sku, long listPrice, int quantity, List<PromotionView> promotions,
                                    long shippingFee, long freeShipFrom) {
        Optional<PromotionView.Item> flash = promotions.stream()
                .filter(p -> p.type() == Promotion.Type.FLASH_SALE && p.status() == Promotion.Status.ACTIVE)
                .flatMap(p -> p.items().stream())
                .filter(i -> sku.equalsIgnoreCase(i.sku()) && i.salePrice() > 0 && i.salePrice() < listPrice)
                .min(Comparator.comparingLong(PromotionView.Item::salePrice));
        String flashName = flash.flatMap(item -> promotions.stream()
                .filter(p -> p.items().contains(item)).map(PromotionView::name).findFirst()).orElse(null);
        long unit = flash.map(PromotionView.Item::salePrice).orElse(listPrice);
        long afterFlash = unit * quantity;
        Optional<PromotionView> voucher = promotions.stream()
                .filter(p -> p.type() == Promotion.Type.VOUCHER && p.status() == Promotion.Status.ACTIVE)
                .filter(p -> p.discountAmount() != null && p.discountAmount() > 0)
                .filter(p -> p.minOrderAmount() == null || p.minOrderAmount() <= afterFlash)
                .max(Comparator.comparingLong(PromotionView::discountAmount));
        long voucherOff = voucher.map(v -> Math.min(v.discountAmount(), afterFlash)).orElse(0L);
        long goods = afterFlash - voucherOff;
        long ship = goods >= freeShipFrom ? 0 : shippingFee;
        return new ChatOrderQuote(listPrice, quantity, unit, flashName, (listPrice - unit) * quantity,
                voucher.map(v -> v.voucherCode() != null ? v.voucherCode() : v.name()).orElse(null), voucherOff, ship);
    }
}
