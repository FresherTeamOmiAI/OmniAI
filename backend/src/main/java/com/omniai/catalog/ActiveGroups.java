package com.omniai.catalog;

import java.util.Locale;
import java.util.Map;

/**
 * Nhóm hoạt chất của luật thành phần theo đúng tên INCI chuẩn (T-58.14, decisions #102). Bản Java của
 * {@code INCI_GROUPS} trong ai-brain/app/rules/ingredients.py: brain là nơi dùng luật, DB chỉ lưu để tra cứu
 * ("sản phẩm nào có retinoid"). {@code ActiveGroupsConsistencyTest} giữ 2 danh sách và migration V15 / V24 / V43 khớp nhau.
 * So đúng tên (không so chuỗi con) để lọc UV "Ethylhexyl Salicylate" không bị tính là BHA (decisions #54, #78).
 */
public final class ActiveGroups {

    public static final Map<String, String> BY_INCI = Map.ofEntries(
            Map.entry("retinol", "retinoid"),
            Map.entry("retinal", "retinoid"),
            Map.entry("retinaldehyde", "retinoid"),
            Map.entry("tretinoin", "retinoid"),
            Map.entry("adapalene", "retinoid"),
            Map.entry("retinyl palmitate", "retinoid"),
            Map.entry("retinyl propionate", "retinoid"),
            Map.entry("retinyl linoleate", "retinoid"),
            Map.entry("retinyl acetate", "retinoid"),
            Map.entry("hydroxypinacolone retinoate", "retinoid"),
            Map.entry("glycolic acid", "aha"),
            Map.entry("lactic acid", "aha"),
            Map.entry("mandelic acid", "aha"),
            Map.entry("salicylic acid", "bha"),
            Map.entry("capryloyl salicylic acid", "bha"),
            Map.entry("betaine salicylate", "bha"),
            Map.entry("benzoyl peroxide", "bpo"),
            Map.entry("ascorbic acid", "vitamin_c"),
            Map.entry("azelaic acid", "azelaic"));

    private ActiveGroups() {
    }

    /** Nhóm của 1 tên INCI chuẩn, null nếu không thuộc nhóm nào. */
    public static String of(String inciName) {
        return inciName == null ? null : BY_INCI.get(inciName.strip().toLowerCase(Locale.ROOT));
    }
}
