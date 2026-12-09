package com.omniai.channel.shopee;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.Set;

/**
 * Gọi Shop API của Shopee Open Platform v2 (S2: simulator {@code simulators/shopee}, {@code SHOPEE_SIM_URL}).
 * Ký {@code partner_id + path + timestamp + access_token + shop_id} bằng partner key, đọc envelope
 * {@code {error, message, response}}. Dùng chung cho connector giá/tồn và chat. Owner: ChienPX, TuTM.
 */
@Component
public class ShopeeApiClient {

    /** Lỗi do dữ liệu, khóa, chữ ký: thử lại cũng vậy. Lỗi khác (error_server, error_busy...) thì thử lại. */
    static final Set<String> PERMANENT = Set.of("error_auth", "error_sign", "error_param", "error_permission",
            "error_param_shop_id_not_found", "error_item_not_found");

    /**
     * Lỗi sản phẩm ({@code product.*}, {@code error_invalid_*}) và khuyến mãi ({@code voucher.*}, {@code discount.*})
     * là lỗi dữ liệu / trạng thái, sửa ở hub rồi gửi lại.
     */
    static boolean permanent(String error) {
        return PERMANENT.contains(error) || error.startsWith("product.") || error.startsWith("error_invalid")
                || error.startsWith("voucher.") || error.startsWith("discount.");
    }

    /** Shopee trả lỗi (envelope có {@code error}), HTTP 5xx hoặc không gọi được. */
    public static final class ShopeeApiException extends RuntimeException {
        private final String error;
        private final boolean retryable;

        ShopeeApiException(String error, String message, boolean retryable) {
            super(message);
            this.error = error;
            this.retryable = retryable;
        }

        public String error() {
            return error;
        }

        public boolean retryable() {
            return retryable;
        }
    }

    private final ShopeeChannelProperties props;
    private final RestClient http;
    private final JsonMapper json;
    private final Clock clock;

    @Autowired
    public ShopeeApiClient(ShopeeChannelProperties props, JsonMapper json) {
        this(props, RestClient.create(), json, Clock.systemUTC());
    }

    ShopeeApiClient(ShopeeChannelProperties props, RestClient http, JsonMapper json, Clock clock) {
        this.props = props;
        this.http = http;
        this.json = json;
        this.clock = clock;
    }

    /** POST có ký. Trả {@code response} của envelope; lỗi thì ném {@link ShopeeApiException}. */
    public JsonNode post(String path, Object body) {
        return call(path, Map.of(), body);
    }

    /**
     * POST multipart có ký, 1 file (vd. {@code v2.media_space.upload_image} field {@code image}, T-49.2).
     */
    public JsonNode upload(String path, String field, byte[] data, String fileName) {
        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add(field, new ByteArrayResource(data) {
            @Override
            public String getFilename() {
                return fileName;
            }
        });
        return call(path, Map.of(), new Multipart(parts));
    }

    private record Multipart(MultiValueMap<String, Object> parts) {
    }

    /** GET có ký (vd. {@code v2.order.get_order_detail}, T-51.3). {@code params} là query ngoài phần ký. */
    public JsonNode get(String path, Map<String, String> params) {
        return call(path, params, null);
    }

    private JsonNode call(String path, Map<String, String> params, Object body) {
        long timestamp = clock.instant().getEpochSecond();
        String partnerId = Long.toString(props.getPartnerId());
        String shopId = Long.toString(props.getShopId());
        String sign = ShopeeSign.api(partnerId, path, timestamp, props.getAccessToken(), shopId, props.getPartnerKey());
        var builder = UriComponentsBuilder.fromUriString(props.getApiBaseUrl()).path(path)
                .queryParam("partner_id", partnerId).queryParam("timestamp", timestamp)
                .queryParam("access_token", props.getAccessToken()).queryParam("shop_id", shopId)
                .queryParam("sign", sign);
        params.forEach(builder::queryParam);
        var uri = builder.encode().build().toUri();
        String raw;
        try {
            var request = body == null ? http.get().uri(uri)
                    : body instanceof Multipart multipart
                    ? http.post().uri(uri).contentType(MediaType.MULTIPART_FORM_DATA).body(multipart.parts())
                    : http.post().uri(uri).contentType(MediaType.APPLICATION_JSON).body(json.writeValueAsString(body));
            raw = request
                    .exchange((req, response) -> {
                        int status = response.getStatusCode().value();
                        String text = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                        if (status >= 500) {
                            throw new ShopeeApiException("http_" + status, "Shopee " + path + " HTTP " + status, true);
                        }
                        return text;
                    });
        } catch (RestClientException e) {
            throw new ShopeeApiException("io", "Không gọi được Shopee " + path + ": " + e.getMessage(), true);
        }
        JsonNode root;
        try {
            root = json.readTree(raw);
        } catch (RuntimeException e) {
            throw new ShopeeApiException("invalid_response", "Shopee " + path + " trả body không phải JSON", true);
        }
        String error = root.path("error").asString("");
        if (!error.isEmpty()) {
            throw new ShopeeApiException(error,
                    "Shopee " + path + " lỗi " + error + ": " + root.path("message").asString(""),
                    !permanent(error));
        }
        return root.path("response");
    }
}
