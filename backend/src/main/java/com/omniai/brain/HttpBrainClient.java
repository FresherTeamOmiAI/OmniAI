package com.omniai.brain;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.omniai.common.CustomerContextTokens;
import com.omniai.common.InternalTokenFilter;
import com.omniai.common.CanonicalMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

@Component
public class HttpBrainClient implements BrainClient {

    private static final Logger log = LoggerFactory.getLogger(HttpBrainClient.class);

    private final RestClient restClient;
    private final CustomerContextTokens contextTokens;
    private final String internalToken;

    /**
     * {@code internalToken} (INTERNAL_API_TOKEN) gửi ở header X-Internal-Token: brain đã đặt token thì từ chối /chat
     * không có token (T-24.6, decisions #86), nên chỉ hub gọi được brain với customer_id bất kỳ.
     */
    public HttpBrainClient(@Value("${omniai.brain.url}") String brainUrl,
                           @Value("${omniai.brain.timeout:10s}") Duration timeout,
                           @Value("${omniai.internal.token:}") String internalToken,
                           CustomerContextTokens contextTokens) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        this.restClient = RestClient.builder().baseUrl(brainUrl).requestFactory(factory).build();
        this.contextTokens = contextTokens;
        this.internalToken = internalToken == null ? "" : internalToken.trim();
    }

    @Override
    public BrainResponse ask(CanonicalMessage message, List<BrainTurn> history) {
        BrainRequest request = new BrainRequest(
                message.messageId(),
                message.channel().name(),
                message.channel().isOwned(),
                message.channelUserId(),
                message.customerId(),
                message.text(),
                history == null ? List.of() : history,
                message.customerId() == null ? null : contextTokens.issue(message.customerId()).orElse(null));
        try {
            BrainResponse response = restClient.post()
                    .uri("/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> {
                        if (!internalToken.isEmpty()) {
                            h.set(InternalTokenFilter.HEADER, internalToken);
                        }
                    })
                    .body(request)
                    .retrieve()
                    .body(BrainResponse.class);
            return response != null ? response : BrainResponse.unavailable();
        } catch (RestClientException e) {
            // AI Brain lỗi/không chạy -> không để khách chờ, chuyển nhân viên.
            log.warn("Không gọi được AI Brain: {}", e.getMessage());
            return BrainResponse.unavailable();
        }
    }

    /** Body / kết quả của POST /rewrite (US-28). */
    record RewriteRequest(@JsonProperty("message_id") String messageId, String channel, String text,
                          List<String> rules) {
    }

    record RewriteResponse(String reply) {
    }

    @Override
    public Optional<String> rewrite(CanonicalMessage message, String draft, List<String> rules) {
        try {
            RewriteResponse response = restClient.post()
                    .uri("/rewrite")
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> {
                        if (!internalToken.isEmpty()) {
                            h.set(InternalTokenFilter.HEADER, internalToken);
                        }
                    })
                    .body(new RewriteRequest(message.messageId(), message.channel().name(), draft, rules))
                    .retrieve()
                    .body(RewriteResponse.class);
            return response == null || response.reply() == null || response.reply().isBlank()
                    ? Optional.empty() : Optional.of(response.reply().strip());
        } catch (RestClientException e) {
            log.warn("AI Brain không viết lại được câu {}: {}", message.messageId(), e.getMessage());
            return Optional.empty();
        }
    }
}
