package com.omniai.metrics;

import com.omniai.common.ChannelType;
import com.omniai.conversation.ConversationFilter;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Độ trễ và chi phí của bot (US-42, T-42.1). Đọc số đo đã lưu cùng câu bot ({@code conversation_message.latency_ms},
 * token, V37); chỉ tính câu do AI Brain trả lời. Phân vị tính bằng {@code percentile_cont} của Postgres. Ngày theo giờ
 * Việt Nam. Chi phí = token × bảng giá {@link MetricsProperties}; free tier thì chi phí thật là 0đ.
 */
@Service
public class MetricsService {

    static final int MAX_DAYS = 92;

    /** Số liệu của 1 nhóm câu trả lời. Phân vị, trung bình null khi không có câu nào. */
    public record Summary(long replies, long conversations, Double p50Ms, Double p95Ms, Double avgMs, Long maxMs,
                          long llmReplies, long inputTokens, long outputTokens, double estimatedCostVnd,
                          double costVnd, Double costPerConversationVnd, Double estimatedCostPerConversationVnd) {
    }

    public record ChannelSummary(ChannelType channel, Summary summary) {
    }

    public record DailyPoint(LocalDate date, ChannelType channel, long replies, Double p50Ms, Double p95Ms,
                             double estimatedCostVnd) {
    }

    public record ModelUsage(String model, long replies, long inputTokens, long outputTokens, double estimatedCostVnd) {
    }

    public record Report(LocalDate from, LocalDate to, ChannelType channel, boolean freeTier, double usdVnd,
                         Summary overall, List<ChannelSummary> byChannel, List<DailyPoint> daily,
                         List<ModelUsage> models) {
    }

    private record Latency(long replies, long conversations, Double p50, Double p95, Double avg, Long max) {
    }

    private record Tokens(long replies, long input, long output, double cost) {
        Tokens plus(Tokens o) {
            return new Tokens(replies + o.replies, input + o.input, output + o.output, cost + o.cost);
        }
    }

    private static final Tokens NONE = new Tokens(0, 0, 0, 0);

    private static final String LATENCY_COLUMNS = """
            count(*) AS replies, count(DISTINCT m.conversation_id) AS conversations,
            percentile_cont(0.5) WITHIN GROUP (ORDER BY m.latency_ms) AS p50,
            percentile_cont(0.95) WITHIN GROUP (ORDER BY m.latency_ms) AS p95,
            avg(m.latency_ms) AS avg_ms, max(m.latency_ms) AS max_ms""";

    private static final String FROM = """
             FROM conversation_message m JOIN conversation c ON c.id = m.conversation_id
            WHERE m.direction = 'OUT' AND m.latency_ms IS NOT NULL
              AND m.created_at >= :from AND m.created_at < :to
              AND (CAST(:channel AS VARCHAR) IS NULL OR c.channel = :channel)""";

    private static final String DAY = "CAST(m.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh' AS DATE)";

    private final NamedParameterJdbcTemplate jdbc;
    private final MetricsProperties props;

    public MetricsService(NamedParameterJdbcTemplate jdbc, MetricsProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    /**
     * @param from ngày đầu (giờ VN), gồm cả ngày đó
     * @param to   ngày cuối (giờ VN), gồm cả ngày đó
     */
    @Transactional(readOnly = true)
    public Report report(LocalDate from, LocalDate to, ChannelType channel) {
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from phải <= to");
        }
        if (from.plusDays(MAX_DAYS).isBefore(to)) {
            throw new IllegalArgumentException("Khoảng ngày tối đa " + MAX_DAYS + " ngày");
        }
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("from", OffsetDateTime.ofInstant(from.atStartOfDay(ConversationFilter.ZONE).toInstant(), ZoneOffset.UTC))
                .addValue("to", OffsetDateTime.ofInstant(to.plusDays(1).atStartOfDay(ConversationFilter.ZONE).toInstant(), ZoneOffset.UTC))
                .addValue("channel", channel == null ? null : channel.name());

        Latency overallLatency = jdbc.queryForObject("SELECT " + LATENCY_COLUMNS + FROM, p, (rs, i) -> latency(rs));
        Map<ChannelType, Latency> latencyByChannel = new EnumMap<>(ChannelType.class);
        jdbc.query("SELECT c.channel, " + LATENCY_COLUMNS + FROM + " GROUP BY c.channel", p,
                rs -> {
                    latencyByChannel.put(ChannelType.valueOf(rs.getString("channel")), latency(rs));
                });

        // Token theo (kênh, model) rồi nhân bảng giá; gộp lên kênh và toàn bộ.
        Map<ChannelType, Tokens> tokensByChannel = new EnumMap<>(ChannelType.class);
        Map<String, Tokens> tokensByModel = new TreeMap<>();
        jdbc.query("""
                SELECT c.channel, m.llm_model, count(*) AS replies, coalesce(sum(m.input_tokens), 0) AS input,
                       coalesce(sum(m.output_tokens), 0) AS output""" + FROM + """
                 AND m.llm_model IS NOT NULL GROUP BY c.channel, m.llm_model""", p, rs -> {
            String model = rs.getString("llm_model");
            Tokens t = tokens(rs, model);
            tokensByChannel.merge(ChannelType.valueOf(rs.getString("channel")), t, Tokens::plus);
            tokensByModel.merge(model, t, Tokens::plus);
        });
        Tokens overallTokens = tokensByChannel.values().stream().reduce(NONE, Tokens::plus);

        List<ChannelSummary> byChannel = new ArrayList<>();
        latencyByChannel.forEach((ch, lat) -> byChannel.add(new ChannelSummary(ch,
                summary(lat, tokensByChannel.getOrDefault(ch, NONE)))));
        byChannel.sort(Comparator.comparing(ChannelSummary::channel));

        List<ModelUsage> models = new ArrayList<>();
        tokensByModel.forEach((model, t) -> models.add(new ModelUsage(model, t.replies(), t.input(), t.output(),
                round(t.cost()))));

        return new Report(from, to, channel, props.freeTier(), props.usdVnd(), summary(overallLatency, overallTokens),
                byChannel, daily(p), models);
    }

    private List<DailyPoint> daily(MapSqlParameterSource p) {
        Map<String, Double> cost = new HashMap<>();
        jdbc.query("SELECT " + DAY + """
                 AS day, c.channel, m.llm_model, count(*) AS replies, coalesce(sum(m.input_tokens), 0) AS input,
                       coalesce(sum(m.output_tokens), 0) AS output""" + FROM + """
                 AND m.llm_model IS NOT NULL GROUP BY 1, c.channel, m.llm_model""", p, rs -> {
            cost.merge(rs.getDate("day") + "|" + rs.getString("channel"), tokens(rs, rs.getString("llm_model")).cost(),
                    Double::sum);
        });
        return jdbc.query("SELECT " + DAY + " AS day, c.channel, " + LATENCY_COLUMNS + FROM
                + " GROUP BY 1, c.channel ORDER BY 1, c.channel", p, (rs, i) -> {
            Date day = rs.getDate("day");
            String ch = rs.getString("channel");
            return new DailyPoint(day.toLocalDate(), ChannelType.valueOf(ch), rs.getLong("replies"),
                    rounded(rs, "p50"), rounded(rs, "p95"), round(cost.getOrDefault(day + "|" + ch, 0d)));
        });
    }

    private Summary summary(Latency lat, Tokens t) {
        double estimated = round(t.cost());
        double actual = props.freeTier() ? 0 : estimated;
        Double perConv = lat.conversations() == 0 ? null : round(actual / lat.conversations());
        Double estPerConv = lat.conversations() == 0 ? null : round(estimated / lat.conversations());
        return new Summary(lat.replies(), lat.conversations(), lat.p50(), lat.p95(), lat.avg(), lat.max(),
                t.replies(), t.input(), t.output(), estimated, actual, perConv, estPerConv);
    }

    private Tokens tokens(ResultSet rs, String model) throws SQLException {
        long in = rs.getLong("input");
        long out = rs.getLong("output");
        return new Tokens(rs.getLong("replies"), in, out, props.costVnd(model, in, out));
    }

    private static Latency latency(ResultSet rs) throws SQLException {
        long replies = rs.getLong("replies");
        Long max = replies == 0 ? null : rs.getLong("max_ms");
        return new Latency(replies, rs.getLong("conversations"), rounded(rs, "p50"), rounded(rs, "p95"),
                rounded(rs, "avg_ms"), max);
    }

    private static Double rounded(ResultSet rs, String col) throws SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : Math.round(v * 10) / 10d;
    }

    /** VND làm tròn 2 chữ số (chi phí / câu thường dưới 1đ). */
    private static double round(double vnd) {
        return Math.round(vnd * 100) / 100d;
    }
}
