package com.omniai.brain;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Token của lượt gọi LLM trong 1 câu trả lời ({@code Usage} của ai-brain, US-42 T-42.1). {@code outputTokens} gồm cả
 * token suy nghĩ. Câu không gọi LLM thì Brain không gửi (null).
 */
public record BrainUsage(String model,
                         @JsonProperty("input_tokens") int inputTokens,
                         @JsonProperty("output_tokens") int outputTokens) {
}
