package com.omniai.identity.match;

import com.omniai.common.ChannelType;
import org.junit.jupiter.api.BeforeAll;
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
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Điểm tương đồng danh tính (US-37, T-37.1): từng loại bằng chứng, và chạy trên dữ liệu tổng hợp
 * {@code shared/identity/pairs.jsonl} (T-37.2) với AC precision ≥ 0,9 ở ngưỡng mặc định.
 */
class IdentitySimilarityTest {

    private static final Path PAIRS = Path.of(System.getProperty("pairs", "../shared/identity/pairs.jsonl"));

    private static List<JsonNode> pairs;
    private final IdentitySimilarity similarity = new IdentitySimilarity();

    @BeforeAll
    static void load() throws IOException {
        JsonMapper json = JsonMapper.builder().build();
        pairs = new ArrayList<>();
        for (String line : Files.readAllLines(PAIRS, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                pairs.add(json.readTree(line));
            }
        }
    }

    // ---- trên dữ liệu tổng hợp ----

    @Test
    void precisionAtDefaultThresholdMeetsAcceptanceCriteria() {
        int tp = 0;
        int fp = 0;
        int fn = 0;
        for (JsonNode p : pairs) {
            boolean suggest = similarity.compare(profile(p.get("a")), profile(p.get("b"))).suggest();
            boolean same = p.get("label").asInt() == 1;
            if (suggest && same) {
                tp++;
            } else if (suggest) {
                fp++;
            } else if (same) {
                fn++;
            }
        }
        double precision = tp / (double) (tp + fp);
        double recall = tp / (double) (tp + fn);
        System.out.printf("US-37 ngưỡng %.2f: %d cặp, TP=%d FP=%d FN=%d, P=%.3f R=%.3f%n",
                similarity.threshold(), pairs.size(), tp, fp, fn, precision, recall);

        assertThat(pairs).hasSizeGreaterThanOrEqualTo(200);
        assertThat(precision).isGreaterThanOrEqualTo(0.9);
        // Không chỉ đúng nhờ gợi ý rất ít: phải bắt được phần lớn cặp cùng người.
        assertThat(recall).isGreaterThanOrEqualTo(0.7);
    }

    @Test
    void positivesScoreHigherThanNegativesOnAverage() {
        double pos = 0;
        double neg = 0;
        int np = 0;
        for (JsonNode p : pairs) {
            double s = similarity.compare(profile(p.get("a")), profile(p.get("b"))).score();
            if (p.get("label").asInt() == 1) {
                pos += s;
                np++;
            } else {
                neg += s;
            }
        }
        assertThat(pos / np).isGreaterThan(0.7);
        assertThat(neg / (pairs.size() - np)).isLessThan(0.1);
    }

    @Test
    void noEasyNegativeIsEverSuggestedEvenAtLowThreshold() {
        IdentitySimilarity loose = new IdentitySimilarity(0.5);
        for (JsonNode p : pairs) {
            if ("easy_negative".equals(p.get("kind").asString())) {
                assertThat(loose.compare(profile(p.get("a")), profile(p.get("b"))).suggest())
                        .as(p.get("id").asString()).isFalse();
            }
        }
    }

    @Test
    void precisionStaysAboveTargetForHigherThresholds() {
        // Ngưỡng cao hơn mặc định thì precision không được kém hơn mục tiêu: chỉnh ngưỡng lên không làm hỏng AC.
        for (double t : new double[]{0.5, 0.6, 0.7, 0.8, 0.85, 0.9, 0.95}) {
            IdentitySimilarity s = new IdentitySimilarity(t);
            int tp = 0;
            int fp = 0;
            for (JsonNode p : pairs) {
                if (s.compare(profile(p.get("a")), profile(p.get("b"))).suggest()) {
                    if (p.get("label").asInt() == 1) {
                        tp++;
                    } else {
                        fp++;
                    }
                }
            }
            int positives = (int) pairs.stream().filter(p -> p.get("label").asInt() == 1).count();
            double precision = tp / (double) Math.max(1, tp + fp);
            System.out.printf("US-37 ngưỡng %.2f: TP=%d FP=%d P=%.3f R=%.3f%n", t, tp, fp, precision,
                    tp / (double) positives);
            if (t >= IdentitySimilarity.DEFAULT_THRESHOLD) {
                assertThat(precision).as("ngưỡng %s", t).isGreaterThanOrEqualTo(0.9);
            }
        }
    }

    // ---- từng loại bằng chứng ----

    @Test
    void sameNameIgnoresAccentsCaseSpacingHonorificsAndOrder() {
        assertThat(codes(web("Nguyễn Thị Lan", null), shopee("NGUYEN  THI  LAN", null))).contains("NAME_SAME");
        assertThat(codes(web("Nguyễn Thị Lan", null), shopee("Lan Thị Nguyễn", null))).contains("NAME_SAME");
        assertThat(codes(web("Trần Thu Trâm", null), shopee("Trn Thu Trâm", null))).contains("NAME_SAME");
        assertThat(codes(web("Nguyễn Thị Lan", null), shopee("Nguyễn Lan", null))).contains("NAME_PARTIAL");
        assertThat(codes(web("Nguyễn Thị Lan", null), shopee("Chị Lan", null))).contains("NAME_GIVEN_ONLY");
        assertThat(codes(web("Nguyễn Thị Lan", null), shopee("Lan N", null))).contains("NAME_GIVEN_ONLY");
    }

    @Test
    void differentMiddleOrGivenNameCountsAgainst() {
        assertThat(codes(web("Lê Kim Huyền", null), shopee("Lê Phương Huyền", null))).contains("NAME_CONFLICT");
        assertThat(codes(web("Phạm Thị My", null), shopee("Vũ Ngọc Trang", null))).contains("NAME_DIFFERENT");
    }

    @Test
    void maskedPhoneComparesOnlyVisibleTail() {
        assertThat(codes(web(null, "0912345678"), shopee(null, "*******678"))).containsExactly("PHONE_TAIL_SAME");
        assertThat(codes(web(null, "0912345678"), shopee(null, "*******679"))).containsExactly("PHONE_DIFFERENT");
        assertThat(codes(web(null, "+84 912 345 678"), web(null, "0912345678"))).containsExactly("PHONE_SAME");
        // Chỉ lộ 2 số thì không đủ để so.
        assertThat(codes(web(null, "0912345678"), shopee(null, "********78"))).isEmpty();
        assertThat(codes(web(null, null), shopee(null, "*******678"))).isEmpty();
    }

    @Test
    void provinceAliasesAndDistrictPrefixes() {
        IdentityProfile a = place("Hồ Chí Minh", "Quận 1");
        assertThat(codes(a, place("TP.HCM", "Q1"))).containsExactly("PROVINCE_SAME", "DISTRICT_SAME");
        assertThat(codes(a, place("Sài Gòn", "quan 1"))).containsExactly("PROVINCE_SAME", "DISTRICT_SAME");
        assertThat(codes(place("Hà Nội", "Cầu Giấy"), place("Ha Noi", "Cau Giay")))
                .containsExactly("PROVINCE_SAME", "DISTRICT_SAME");
        assertThat(codes(a, place("Hà Nội", "Quận 1"))).containsExactly("PROVINCE_DIFFERENT");
        assertThat(codes(a, place("Hồ Chí Minh", "Quận 7"))).containsExactly("PROVINCE_SAME", "DISTRICT_DIFFERENT");
        // "DN" có thể là Đà Nẵng hay Đồng Nai: không biết thì không tính.
        assertThat(codes(place("Đà Nẵng", "Hải Châu"), place("DN", "Hải Châu"))).isEmpty();
    }

    @Test
    void sharedSkusAreCappedSoBestsellersCannotCarryAMatch() {
        IdentityProfile a = new IdentityProfile(ChannelType.WEB, null, null, null, null, null,
                Set.of("A", "B", "C", "D", "E"));
        IdentityProfile b = new IdentityProfile(ChannelType.SHOPEE, null, null, null, null, null,
                Set.of("A", "B", "C", "D", "E"));
        IdentitySimilarity.Match m = similarity.compare(a, b);
        assertThat(m.evidence()).containsExactly(new IdentitySimilarity.Evidence("SKU_SHARED", IdentitySimilarity.SKU_CAP));
        assertThat(m.suggest()).isFalse();
    }

    @Test
    void nameAndPhoneTailTogetherAreEnoughButNameAloneIsNot() {
        assertThat(similarity.compare(web("Nguyễn Thị Lan", "0912345678"), shopee("Nguyen Thi Lan", "*******678"))
                .suggest()).isTrue();
        assertThat(similarity.compare(web("Nguyễn Thị Lan", null), shopee("Nguyễn Thị Lan", null)).suggest()).isFalse();
        // Trùng tên nhưng SĐT lệch: người khác.
        assertThat(similarity.compare(web("Nguyễn Thị Lan", "0912345678"), shopee("Nguyễn Thị Lan", "*******111"))
                .score()).isLessThan(0.2);
    }

    @Test
    void missingFieldsAreNeutralAndThresholdIsValidated() {
        IdentityProfile empty = new IdentityProfile(ChannelType.WEB, null, null, null, null, null, null);
        IdentitySimilarity.Match m = similarity.compare(empty, empty);
        assertThat(m.evidence()).isEmpty();
        assertThat(m.score()).isCloseTo(1 / (1 + Math.exp(-IdentitySimilarity.PRIOR)),
                org.assertj.core.data.Offset.offset(1e-9));
        assertThatThrownBy(() -> new IdentitySimilarity(1.0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IdentitySimilarity(0)).isInstanceOf(IllegalArgumentException.class);
    }

    // ---- tiện ích ----

    private List<String> codes(IdentityProfile a, IdentityProfile b) {
        return similarity.compare(a, b).evidence().stream().map(IdentitySimilarity.Evidence::code).toList();
    }

    private static IdentityProfile web(String name, String phone) {
        return new IdentityProfile(ChannelType.WEB, name, phone, null, null, null, Set.of());
    }

    private static IdentityProfile shopee(String name, String phone) {
        return new IdentityProfile(ChannelType.SHOPEE, name, phone, null, null, null, Set.of());
    }

    private static IdentityProfile place(String province, String district) {
        return new IdentityProfile(ChannelType.TIKTOK, null, null, null, province, district, Set.of());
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
