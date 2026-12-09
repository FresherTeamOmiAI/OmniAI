package com.omniai.order.chat;

import com.omniai.promotion.Promotion;
import com.omniai.promotion.PromotionView;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Tiền của đơn bot lên thay khách (T-59.4): flash sale, voucher tốt nhất đủ điều kiện, phí ship theo ngưỡng. */
class ChatOrderQuoteTest {

    private static final String SKU = "CERA-CLE-01";
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-09T10:00:00+07:00");

    private static PromotionView flash(long sale, Promotion.Status status) {
        return new PromotionView(1L, "TIKTOK", Promotion.Type.FLASH_SALE, "Sale 12.12", null, null, 0L, NOW, NOW.plusDays(1),
                status, true, List.of(new PromotionView.Item(1L, SKU, "CeraVe Foaming Cleanser", 358_000L, sale, 10)));
    }

    private static PromotionView voucher(String code, long off, long min) {
        return new PromotionView(2L, "TIKTOK", Promotion.Type.VOUCHER, code, code, off, min, NOW, NOW.plusDays(1),
                Promotion.Status.ACTIVE, true, List.of());
    }

    @Test
    void noPromotionPaysListPriceAndShipping() {
        ChatOrderQuote q = ChatOrderQuote.of(SKU, 258_000, 1, List.of(), 30_000, 300_000);
        assertThat(q.unitPrice()).isEqualTo(258_000);
        assertThat(q.voucherCode()).isNull();
        assertThat(q.shippingFee()).isEqualTo(30_000);
        assertThat(q.total()).isEqualTo(288_000);
    }

    @Test
    void flashSaleThenBestEligibleVoucherThenFreeShip() {
        List<PromotionView> promos = List.of(flash(320_000, Promotion.Status.ACTIVE), voucher("TTS20K", 20_000, 300_000),
                voucher("TTS50K", 50_000, 700_000), voucher("TTS10K", 10_000, 0));
        ChatOrderQuote q = ChatOrderQuote.of(SKU, 358_000, 2, promos, 30_000, 300_000);
        assertThat(q.unitPrice()).isEqualTo(320_000);
        assertThat(q.flashSaleName()).isEqualTo("Sale 12.12");
        assertThat(q.flashDiscount()).isEqualTo(76_000);
        assertThat(q.voucherCode()).isEqualTo("TTS20K"); // TTS50K cần đơn 700k, đơn sau flash sale là 640k
        assertThat(q.voucherDiscount()).isEqualTo(20_000);
        assertThat(q.shippingFee()).isZero();
        assertThat(q.sellerDiscount()).isEqualTo(96_000);
        assertThat(q.total()).isEqualTo(620_000);
    }

    @Test
    void scheduledFlashSaleIsIgnored() {
        ChatOrderQuote q = ChatOrderQuote.of(SKU, 358_000, 1, List.of(flash(300_000, Promotion.Status.SCHEDULED)), 30_000,
                300_000);
        assertThat(q.unitPrice()).isEqualTo(358_000);
        assertThat(q.shippingFee()).isZero();
    }

    @Test
    void summaryHasNoLinkNoOtherChannelAndAllNumbers() {
        com.omniai.catalog.Product p = new com.omniai.catalog.Product();
        p.setName("CeraVe Foaming Cleanser");
        ChatOrderQuote q = ChatOrderQuote.of(SKU, 358_000, 2, List.of(flash(320_000, Promotion.Status.ACTIVE),
                voucher("TTS20K", 20_000, 300_000)), 30_000, 300_000);
        String text = ChatOrderPlacement.summary("7000001", p, q, LocalDate.of(2026, 12, 12));
        assertThat(text).contains("7000001", "CeraVe Foaming Cleanser x2", "320.000đ", "niêm yết 358.000đ",
                "TTS20K giảm 20.000đ", "Phí vận chuyển miễn phí", "Tổng thanh toán 620.000đ", "12/12/2026",
                "thẻ đơn");
        assertThat(text.toLowerCase()).doesNotContain("http", "shopee", "web", "tiktok");
    }
}
