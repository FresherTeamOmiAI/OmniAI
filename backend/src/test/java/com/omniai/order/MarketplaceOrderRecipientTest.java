package com.omniai.order;

import com.omniai.order.MarketplaceOrder.Recipient;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** T-37.3: người nhận của đơn sàn chỉ giữ phần cần để so danh tính, SĐT chỉ lộ 3 số cuối. */
class MarketplaceOrderRecipientTest {

    @Test
    void splitsProvinceAndDistrictFromFullAddressAndDropsStreet() {
        Recipient r = Recipient.of("  Nguyễn  Thị Lan ", "(+84)9***-**456", null, null,
                "12 Lê Lợi, Phường Bến Nghé, Quận 1, TP. Hồ Chí Minh, Việt Nam");
        assertThat(r).isEqualTo(new Recipient("Nguyễn Thị Lan", "*******456", "TP. Hồ Chí Minh", "Quận 1"));
    }

    @Test
    void explicitFieldsWinOverFullAddress() {
        Recipient r = Recipient.of("Lan", null, "Hà Nội", "Cầu Giấy", "Phường Bến Nghé, Quận 1, TP. Hồ Chí Minh");
        assertThat(r.province()).isEqualTo("Hà Nội");
        assertThat(r.district()).isEqualTo("Cầu Giấy");
        // Thiếu 1 trường thì chỉ trường đó lấy từ địa chỉ
        assertThat(Recipient.of(null, null, "Hà Nội", null, "Phường Bến Nghé, Quận 1, TP. Hồ Chí Minh").district())
                .isEqualTo("Quận 1");
    }

    @Test
    void twoLevelAddressAndProvinceOnly() {
        // Địa chỉ 2 cấp (từ 07/2025): đoạn kề tỉnh là phường / xã
        assertThat(Recipient.of(null, null, null, null, "Phường Sài Gòn, TP. Hồ Chí Minh, Vietnam"))
                .isEqualTo(new Recipient(null, null, "TP. Hồ Chí Minh", "Phường Sài Gòn"));
        assertThat(Recipient.of(null, null, null, null, "Đà Nẵng")).isEqualTo(new Recipient(null, null, "Đà Nẵng", null));
    }

    @Test
    void phoneKeepsOnlyLastThreeDigitsWhateverTheChannelSends() {
        assertThat(Recipient.of(null, "0912 345 678", null, null, null).phone()).isEqualTo("*******678");
        assertThat(Recipient.of(null, "84912345678", null, null, null).phone()).isEqualTo("*******678");
        assertThat(Recipient.of(null, "******78", null, null, null)).isNull(); // chỉ 2 số nhìn thấy
        assertThat(Recipient.of(null, "0912345***", null, null, null)).isNull(); // đuôi bị che
        // Đọc lại từ DB rồi tạo lại vẫn như cũ
        assertThat(new Recipient(null, "*******678", null, null).phone()).isEqualTo("*******678");
    }

    @Test
    void nothingUsefulMeansNoRecipient() {
        assertThat(Recipient.of(" ", "", null, " ", " , ,")).isNull();
        assertThat(Recipient.of(null, null, null, null, null)).isNull();
        assertThat(new Recipient(null, null, null, null).isEmpty()).isTrue();
    }

    @Test
    void longValuesAreCutToColumnSize() {
        assertThat(Recipient.of("x".repeat(150), null, null, null, null).name()).hasSize(100);
    }
}
