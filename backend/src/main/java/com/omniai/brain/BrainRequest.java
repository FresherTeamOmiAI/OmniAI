package com.omniai.brain;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** Body gửi sang ai-brain POST /chat (snake_case cho khớp Pydantic). */
public record BrainRequest(
        @JsonProperty("message_id") String messageId,
        String channel,
        @JsonProperty("channel_owned") boolean channelOwned,
        @JsonProperty("user_id") String userId,
        @JsonProperty("customer_id") Long customerId,
        String text,
        List<BrainTurn> history,
        // Token ngữ cảnh khách do hub ký (T-24.6): brain gửi lại ở X-Customer-Context khi gọi /api/internal/customers/{id}/**.
        @JsonProperty("customer_context") String customerContext) {
}
