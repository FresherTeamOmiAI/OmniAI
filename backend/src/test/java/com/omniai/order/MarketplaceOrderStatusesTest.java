package com.omniai.order;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** T-57.5: danh sách trạng thái trong code thay CHECK của DB. */
class MarketplaceOrderStatusesTest {

    @Test
    void knowsStatusesPerChannel() {
        assertThat(MarketplaceOrderStatuses.isKnown("TIKTOK", "AWAITING_SHIPMENT")).isTrue();
        assertThat(MarketplaceOrderStatuses.isKnown("SHOPEE", "READY_TO_SHIP")).isTrue();
        // Đúng tên nhưng của sàn kia
        assertThat(MarketplaceOrderStatuses.isKnown("SHOPEE", "AWAITING_SHIPMENT")).isFalse();
        assertThat(MarketplaceOrderStatuses.isKnown("TIKTOK", "NEW_STEP")).isFalse();
        assertThat(MarketplaceOrderStatuses.isKnown("WEB", "DEMO")).isFalse();
    }

    @Test
    void normalizeTrimsUppercasesAndCuts() {
        assertThat(MarketplaceOrderStatuses.normalize("  shipped ")).isEqualTo("SHIPPED");
        assertThat(MarketplaceOrderStatuses.normalize("a".repeat(50))).hasSize(MarketplaceOrderStatuses.MAX_LENGTH);
    }
}
