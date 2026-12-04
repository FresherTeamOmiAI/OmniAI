package com.omniai.channel.shopee;

import com.omniai.order.MarketplaceOrder;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** T-37.3: get_order_detail có xin {@code recipient_address}, connector giữ người nhận để so danh tính. */
class ShopeeOrderConnectorTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void asksForRecipientAddress() {
        assertThat(ShopeeOrderConnector.OPTIONAL_FIELDS.split(",")).contains("recipient_address", "buyer_user_id");
    }

    @Test
    void readsStateAndCityAsProvinceAndDistrict() {
        MarketplaceOrder o = ShopeeOrderConnector.toMarketplace(json.readTree("""
                {"order_sn":"2512A","order_status":"READY_TO_SHIP","buyer_user_id":88,"create_time":1,"update_time":2,
                 "item_list":[],"recipient_address":{"name":"Lan N.","phone":"******456","state":"TP. Hồ Chí Minh",
                 "city":"Quận 3","district":"Phường 7","full_address":"12 Lê Lợi, Phường 7, Quận 3, TP. Hồ Chí Minh"}}"""));

        assertThat(o.recipient()).isEqualTo(new MarketplaceOrder.Recipient("Lan N.", "*******456", "TP. Hồ Chí Minh", "Quận 3"));
    }

    @Test
    void simulatorWithoutAddressKeepsNameAndPhone() {
        // simulator Shopee: region VN, full_address rỗng
        MarketplaceOrder o = ShopeeOrderConnector.toMarketplace(json.readTree("""
                {"order_sn":"2512B","order_status":"READY_TO_SHIP","buyer_user_id":88,"item_list":[],
                 "recipient_address":{"name":"Lan","phone":"84*******456","region":"VN","full_address":""}}"""));
        assertThat(o.recipient()).isEqualTo(new MarketplaceOrder.Recipient("Lan", "*******456", null, null));

        MarketplaceOrder none = ShopeeOrderConnector.toMarketplace(json.readTree(
                "{\"order_sn\":\"2512C\",\"order_status\":\"UNPAID\",\"item_list\":[]}"));
        assertThat(none.recipient()).isNull();
    }

    @Test
    void multiLineOrderMapsEveryLine() {
        // T-51.1: simulator phát đơn nhiều dòng qua item_list
        MarketplaceOrder o = ShopeeOrderConnector.toMarketplace(json.readTree("""
                {"order_sn":"2512D","order_status":"READY_TO_SHIP","total_amount":748000,"item_list":[
                 {"item_id":1,"item_sku":"LUMI-SUN-01","item_name":"Kem","model_sku":"","model_quantity_purchased":2,
                  "model_original_price":299000,"model_discounted_price":299000},
                 {"item_id":2,"item_sku":"LUMI-SER-02","item_name":"Serum","model_sku":"LUMI-SER-02-30",
                  "model_quantity_purchased":1,"model_original_price":150000,"model_discounted_price":150000}]}"""));

        assertThat(o.lines()).containsExactly(new MarketplaceOrder.Line("LUMI-SUN-01", "Kem", 299_000, 2),
                new MarketplaceOrder.Line("LUMI-SER-02-30", "Serum", 150_000, 1));
        assertThat(o.totalAmount()).isEqualTo(748_000);
    }
}
