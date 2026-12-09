package com.omniai.sim.tiktok.ui;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** T-58.4: tab "API hub gọi" ghi mọi nhóm API của hub, kể cả xác nhận / huỷ đơn và khuyến mãi (US-53 T1). */
class ApiCallLogFilterTest {

    private final ApiCallLogFilter filter = new ApiCallLogFilter(new ApiCallLog(), JsonMapper.builder().build());

    private boolean logged(String path) {
        return !filter.shouldNotFilter(new MockHttpServletRequest("GET", path));
    }

    @Test
    void logsEveryHubApiGroup() {
        assertThat(logged("/order/202507/orders")).isTrue();
        assertThat(logged("/fulfillment/202309/packages/P1/ship")).isTrue();
        assertThat(logged("/return_refund/202309/cancellations")).isTrue();
        assertThat(logged("/promotion/202309/activities")).isTrue();
        assertThat(logged("/product/202309/products/1")).isTrue();
        assertThat(logged("/customer_service/202309/conversations")).isTrue();
    }

    @Test
    void skipsSimulatorControlAndUi() {
        assertThat(logged("/sim/orders")).isFalse();
        assertThat(logged("/sim/ui/api-calls")).isFalse();
        assertThat(logged("/ui/index.html")).isFalse();
    }
}
