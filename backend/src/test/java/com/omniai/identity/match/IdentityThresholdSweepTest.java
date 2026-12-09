package com.omniai.identity.match;

import com.omniai.common.ChannelType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bench danh tính (T-40.1, US-40): quét ngưỡng 0,50–0,95 của {@link IdentitySimilarity} trên
 * {@code shared/identity/pairs.jsonl} (300 cặp có nhãn), tính TP / FP / FN / TN, precision, recall, F1 cho từng ngưỡng
 * và ghi CSV ({@code -Dsweep.out}, mặc định {@code target/identity-threshold-sweep.csv}).
 * {@code tools/identity/threshold_chart.py} vẽ biểu đồ SVG từ CSV này; bảng số ở {@code docs/testcases/US-40.md}.
 */
class IdentityThresholdSweepTest {

    private static final Path PAIRS = Path.of(System.getProperty("pairs", "../shared/identity/pairs.jsonl"));
    private static final Path OUT = Path.of(System.getProperty("sweep.out", "target/identity-threshold-sweep.csv"));

    record Row(double threshold, int tp, int fp, int fn, int tn) {
        double precision() {
            return tp + fp == 0 ? 1.0 : tp / (double) (tp + fp);
        }

        double recall() {
            return tp + fn == 0 ? 0.0 : tp / (double) (tp + fn);
        }

        double f1() {
            double p = precision();
            double r = recall();
            return p + r == 0 ? 0.0 : 2 * p * r / (p + r);
        }
    }

    /** Điểm tính 1 lần mỗi cặp; ngưỡng chỉ so điểm (cùng phép so {@code score >= threshold} với {@code compare}). */
    static List<Row> sweep(List<double[]> scored) {
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i <= 9; i++) {
            double t = Math.round((0.50 + 0.05 * i) * 100) / 100.0;
            int tp = 0;
            int fp = 0;
            int fn = 0;
            int tn = 0;
            for (double[] s : scored) {
                boolean suggest = s[0] >= t;
                boolean same = s[1] == 1;
                if (suggest && same) {
                    tp++;
                } else if (suggest) {
                    fp++;
                } else if (same) {
                    fn++;
                } else {
                    tn++;
                }
            }
            rows.add(new Row(t, tp, fp, fn, tn));
        }
        return rows;
    }

    @Test
    void sweepThresholdsAndWriteCsv() throws IOException {
        JsonMapper json = JsonMapper.builder().build();
        IdentitySimilarity similarity = new IdentitySimilarity();
        List<double[]> scored = new ArrayList<>();
        for (String line : Files.readAllLines(PAIRS, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode p = json.readTree(line);
            double score = similarity.compare(profile(p.get("a")), profile(p.get("b"))).score();
            scored.add(new double[]{score, p.get("label").asInt()});
        }
        List<Row> rows = sweep(scored);

        StringBuilder csv = new StringBuilder("threshold,tp,fp,fn,tn,precision,recall,f1\n");
        for (Row r : rows) {
            csv.append(String.format(Locale.ROOT, "%.2f,%d,%d,%d,%d,%.4f,%.4f,%.4f%n", r.threshold(), r.tp(), r.fp(),
                    r.fn(), r.tn(), r.precision(), r.recall(), r.f1()));
        }
        if (OUT.getParent() != null) {
            Files.createDirectories(OUT.getParent());
        }
        Files.writeString(OUT, csv, StandardCharsets.UTF_8);
        System.out.print("US-40 quét ngưỡng (" + scored.size() + " cặp):\n" + csv);

        assertThat(scored).hasSize(300);
        assertThat(rows).hasSize(10);
        Row atDefault = rows.stream().filter(r -> r.threshold() == IdentitySimilarity.DEFAULT_THRESHOLD).findFirst()
                .orElseThrow();
        // AC của US-37 giữ nguyên ở ngưỡng mặc định
        assertThat(atDefault.precision()).isGreaterThanOrEqualTo(0.9);
        assertThat(atDefault.recall()).isGreaterThanOrEqualTo(0.7);
        for (int i = 1; i < rows.size(); i++) {
            // Ngưỡng tăng thì số gợi ý không tăng: recall không tăng
            assertThat(rows.get(i).recall()).isLessThanOrEqualTo(rows.get(i - 1).recall());
        }
        for (Row r : rows) {
            assertThat(r.tp() + r.fp() + r.fn() + r.tn()).isEqualTo(300);
        }
    }

    @Test
    void sweepCountsMatchCompare() {
        // 3 điểm: 0,49 (dưới mọi ngưỡng), 0,80 (đúng bằng mặc định → gợi ý), 0,96 (trên mọi ngưỡng)
        List<Row> rows = sweep(List.of(new double[]{0.49, 1}, new double[]{0.80, 0}, new double[]{0.96, 1}));
        Row at80 = rows.stream().filter(r -> r.threshold() == 0.80).findFirst().orElseThrow();
        assertThat(at80).isEqualTo(new Row(0.80, 1, 1, 1, 0));
        Row at85 = rows.stream().filter(r -> r.threshold() == 0.85).findFirst().orElseThrow();
        assertThat(at85).isEqualTo(new Row(0.85, 1, 0, 1, 1));
        assertThat(at85.precision()).isEqualTo(1.0);
        assertThat(at85.recall()).isEqualTo(0.5);
        assertThat(at85.f1()).isCloseTo(2 / 3.0, org.assertj.core.data.Offset.offset(1e-9));
    }

    private static IdentityProfile profile(JsonNode n) {
        Set<String> skus = new LinkedHashSet<>();
        n.get("skus").forEach(s -> skus.add(s.asString()));
        return new IdentityProfile(ChannelType.valueOf(n.get("channel").asString()), text(n, "name"), text(n, "phone"),
                text(n, "email"), text(n, "province"), text(n, "district"), skus);
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asString();
    }
}
