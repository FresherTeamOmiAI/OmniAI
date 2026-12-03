package com.omniai.rating;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** US-55 (T-55.3): che tên người mua, kiểm cấu hình. */
class ProductRatingServiceTest {

    @Test
    void buyerNameKeepsOnlyFirstLetter() {
        assertThat(ProductRatingService.maskName("Nguyễn Thị Lan")).isEqualTo("N***");
        assertThat(ProductRatingService.maskName("  đức  ")).isEqualTo("đ***");
        assertThat(ProductRatingService.maskName("😀abc")).isEqualTo("😀***");
        assertThat(ProductRatingService.maskName(" ")).isNull();
        assertThat(ProductRatingService.maskName(null)).isNull();
    }

    @Test
    void propertiesAreValidated() {
        assertThatThrownBy(() -> new RatingProperties(true, 1000, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RatingProperties(true, 1000, 101, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RatingProperties(true, 1000, 50, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void averageIsRoundedToTwoDecimals() {
        assertThat(new RatingSummary("SHOPEE", 3L, 4.666666).average()).isEqualTo(4.67);
        assertThat(new RatingSummary("SHOPEE", (Long) null, (Double) null).count()).isZero();
    }
}
