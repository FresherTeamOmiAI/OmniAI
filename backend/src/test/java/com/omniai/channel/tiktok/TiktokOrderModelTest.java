package com.omniai.channel.tiktok;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Get Order Detail: đọc được {@code recipient_address} (US-26) mà đơn chưa có địa chỉ vẫn đọc như cũ. */
class TiktokOrderModelTest {

    @Test
    void readsRecipientAddressWhenPresent() {
        TiktokModels.OrderList list = TiktokModels.JSON.readValue("""
                {"orders":[{"id":"577","status":"AWAITING_SHIPMENT","user_id":"tt-9","create_time":1,"update_time":2,
                  "line_items":[],"recipient_address":{"name":"Lan","phone_number":"(+84)9***-**042",
                  "full_address":"Q1","region_code":"VN"}},
                 {"id":"578","status":"UNPAID","user_id":"tt-9","create_time":1,"update_time":2,"line_items":[]}]}
                """, TiktokModels.OrderList.class);

        assertThat(list.orders().get(0).recipientAddress().phoneNumber()).isEqualTo("(+84)9***-**042");
        assertThat(list.orders().get(1).recipientAddress()).isNull();
        assertThat(list.orders().get(1).userId()).isEqualTo("tt-9");
    }
}
