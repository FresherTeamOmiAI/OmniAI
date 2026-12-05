package com.omniai.common;

/**
 * Số đo 1 câu bot trả lời (US-42, T-42.1), lưu cùng câu OUT để admin xem độ trễ và chi phí.
 *
 * @param latencyMs    từ lúc hub bắt đầu xử lý tin (sau chống trùng) tới lúc có câu trả lời đã qua policy, gồm thời
 *                     gian gọi AI Brain; không gồm thời gian gửi ra kênh
 * @param provider     {@code provider} của Brain ({@code gemini}, {@code groq}, {@code policy}, {@code none} khi Brain lỗi...)
 * @param model        model LLM; null khi câu không gọi LLM
 * @param inputTokens  null khi câu không gọi LLM
 * @param outputTokens null khi câu không gọi LLM
 */
public record ReplyMetrics(int latencyMs, String provider, String model, Integer inputTokens, Integer outputTokens) {
}
