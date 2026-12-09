package com.omniai.promotion;

import com.omniai.catalog.ProductChanged;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** T-58.1: GET /api/promotions nhớ ngắn hạn; khuyến mãi hoặc sản phẩm đổi thì xoá; tham số sai không bị nhớ. */
class PromotionReadCacheTest {

    @Test
    void secondReadIsServedFromMemoryUntilAPromotionOrProductChanges() {
        PromotionService service = mock(PromotionService.class);
        when(service.visible(any(), any(), any())).thenReturn(List.of());
        PromotionReadCache cache = new PromotionReadCache(Duration.ofSeconds(30));
        PromotionController controller = new PromotionController(service, cache);

        controller.list("web", null, 7);
        controller.list("WEB", null, 7); // cùng khoá sau khi chuẩn hoá
        verify(service, times(1)).visible(any(), any(), any());

        cache.onPromotionChanged(new PromotionChanged(1L, "WEB", false));
        controller.list("WEB", null, 7);
        cache.onProductChanged(new ProductChanged(5L));
        controller.list("WEB", null, 7);
        verify(service, times(3)).visible(any(), any(), any());
    }

    @Test
    void invalidRequestIsNotCached() {
        PromotionService service = mock(PromotionService.class);
        when(service.visible(any(), any(), any())).thenThrow(new IllegalArgumentException("kênh sai"));
        PromotionReadCache cache = new PromotionReadCache(Duration.ofSeconds(30));
        PromotionController controller = new PromotionController(service, cache);

        for (int i = 0; i < 2; i++) {
            try {
                controller.list("XYZ", null, null);
            } catch (IllegalArgumentException expected) {
                // đúng: lỗi đi thẳng ra, không có gì được nhớ
            }
        }
        assertThat(cache.size()).isZero();
        verify(service, times(2)).visible(any(), any(), any());
    }
}
