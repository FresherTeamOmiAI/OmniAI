package com.omniai.order.chat;

import com.omniai.channel.shopee.ShopeeChannelProperties;
import com.omniai.channel.tiktok.TiktokProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Map;

/**
 * Gọi API riêng của 2 simulator để đặt đơn thay người mua (T-59.4, decisions #110): TikTok {@code POST /sim/orders},
 * Shopee {@code POST /api/simulator/shopee/orders}. Sàn thật không có API này, nên không ký và không đi qua
 * {@code TiktokApi} / {@code ShopeeApiClient}. Đơn mới về hub theo đường cũ (webhook / push code 3).
 */
@Component
public class SimulatorOrderGateway {

    /** Sàn trả lỗi nghiệp vụ (hết hàng, SKU chưa lên sàn...) hoặc không gọi được. */
    public static class OrderRejected extends RuntimeException {
        public OrderRejected(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final RestClient tiktok;
    private final RestClient shopee;

    public SimulatorOrderGateway(TiktokProperties tiktokProps, ShopeeChannelProperties shopeeProps) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(8));
        this.tiktok = RestClient.builder().baseUrl(tiktokProps.baseUrl()).requestFactory(factory).build();
        this.shopee = RestClient.builder().baseUrl(shopeeProps.getApiBaseUrl()).requestFactory(factory).build();
    }

    /** Trả {@code id} đơn TikTok. */
    public String placeTiktok(Map<String, Object> body) {
        return post(tiktok, "/sim/orders", body).path("id").asString("");
    }

    /** Trả {@code order_sn} đơn Shopee. */
    public String placeShopee(Map<String, Object> body) {
        JsonNode response = post(shopee, "/api/simulator/shopee/orders", body);
        String error = response.path("error").asString("");
        if (!error.isEmpty()) {
            throw new OrderRejected(response.path("message").asString(error), null);
        }
        return response.path("order_sn").asString("");
    }

    private static JsonNode post(RestClient client, String path, Map<String, Object> body) {
        try {
            JsonNode response = client.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(body)
                    .retrieve().body(JsonNode.class);
            if (response == null) {
                throw new OrderRejected("Sàn không trả nội dung", null);
            }
            return response;
        } catch (RestClientResponseException e) {
            throw new OrderRejected("HTTP " + e.getStatusCode().value() + ": " + e.getResponseBodyAsString(), e);
        } catch (RuntimeException e) {
            if (e instanceof OrderRejected rejected) {
                throw rejected;
            }
            throw new OrderRejected(e.toString(), e);
        }
    }
}
