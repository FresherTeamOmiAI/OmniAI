package com.omniai.rating;

/** Số đánh giá và điểm trung bình (1–5, làm tròn 2 chữ số) của 1 sản phẩm trên 1 kênh. */
public record RatingSummary(String channel, long count, double average) {

    public RatingSummary {
        average = Math.round(average * 100) / 100.0;
    }

    /** Cho JPQL {@code new RatingSummary(channel, COUNT, AVG)}: COUNT là Long, AVG là Double. */
    public RatingSummary(String channel, Long count, Double average) {
        this(channel, count == null ? 0 : count, average == null ? 0 : average);
    }
}
