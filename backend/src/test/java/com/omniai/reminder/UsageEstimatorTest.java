package com.omniai.reminder;

import com.omniai.reminder.UsageEstimator.Kind;
import com.omniai.reminder.UsageEstimator.Planned;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-39.1, AC "10 ca mẫu đúng": ngày dùng hết theo dung tích / mức dùng của danh mục, nhắc hạn sau mở chỉ khi hết hạn
 * trước lúc dùng hết. Mua ngày 01/12/2026. Kỳ vọng tính tay từ bảng {@code DAILY_ML}.
 */
class UsageEstimatorTest {

    private static final LocalDate BOUGHT = LocalDate.of(2026, 12, 1);

    @ParameterizedTest(name = "{0}")
    @CsvSource(nullValues = "-", value = {
            // ca, danh mục, ml, PAO tháng, số lượng, ngày dùng hết, ngày hết hạn sau mở (- = không nhắc)
            "'sữa rửa mặt 150 ml: 150/2 = 75 ngày', cleanser,       150, 12, 1, 2027-02-14, -",
            "'kem chống nắng 50 ml: 50/1,2 = 41 ngày', sunscreen,       50, 12, 1, 2027-01-11, -",
            "'serum 30 ml: 30/0,6 = 50 ngày', serum,           30,  6, 1, 2027-01-20, -",
            "'kem dưỡng 50 ml: 50 ngày', moisturizer,     50, 12, 1, 2027-01-20, -",
            "'kem mắt 15 ml: 15/0,2 = 75 ngày', eye-cream,       15,  6, 1, 2027-02-14, -",
            "'dưỡng môi 10 ml: 10/0,15 = 66 ngày', lip-care,        10, 12, 1, 2027-02-05, -",
            "'toner 200 ml x 2 chai: 2 x 100 = 200 ngày', toner,          200, 12, 2, 2027-06-19, -",
            "'chấm mụn 30 ml: 300 ngày, PAO 6 tháng hết trước', spot-treatment, 30,  6, 1, 2027-09-27, 2027-06-01",
            "'mặt nạ 150 ml: 136 ngày, PAO 3 tháng hết trước', mask,           150,  3, 1, 2027-04-16, 2027-03-01",
            "'tẩy da chết 100 ml: 200 ngày, PAO 12 tháng', exfoliant,      100, 12, 1, 2027-06-19, -",
    })
    void tenSampleCases(String name, String category, int ml, int pao, int qty, LocalDate runOut, LocalDate expiry) {
        List<Planned> plan = UsageEstimator.plan(category, ml, pao, qty, BOUGHT);
        assertThat(plan).first().satisfies(p -> {
            assertThat(p.kind()).isEqualTo(Kind.REPURCHASE);
            assertThat(p.eventOn()).isEqualTo(runOut);
            assertThat(p.dueOn()).isEqualTo(runOut.minusDays(UsageEstimator.REPURCHASE_LEAD_DAYS));
        });
        if (expiry == null) {
            assertThat(plan).hasSize(1);
        } else {
            assertThat(plan).hasSize(2);
            assertThat(plan.get(1)).isEqualTo(new Planned(Kind.EXPIRY, expiry,
                    expiry.minusDays(UsageEstimator.EXPIRY_LEAD_DAYS)));
        }
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"fragrance, 50", "-, 50", "serum, -", "serum, 0"})
    void unknownCategoryOrSizeIsNotEstimated(String category, Integer ml) {
        assertThat(UsageEstimator.plan(category, ml, 12, 1, BOUGHT)).isEmpty();
    }

    @Test
    void reminderIsNeverDueBeforePurchase() {
        // 1 ml chấm mụn: 10 ngày, hiện từ 04/12 (sau ngày mua)
        assertThat(UsageEstimator.plan("spot-treatment", 1, null, 1, BOUGHT).get(0).dueOn())
                .isEqualTo(LocalDate.of(2026, 12, 4));
        // 1 ml sữa rửa mặt: hết sau 1 ngày, 1 - 7 < 0 nên hiện ngay ngày mua; PAO 0 thì không nhắc hạn
        List<Planned> plan = UsageEstimator.plan("cleanser", 1, 0, 1, BOUGHT);
        assertThat(plan).containsExactly(new Planned(Kind.REPURCHASE, BOUGHT.plusDays(1), BOUGHT));
    }
}
