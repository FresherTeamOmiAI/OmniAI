package com.omniai.catalog;

import com.omniai.TestcontainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-58.14: nhóm hoạt chất phải giống nhau ở 3 nơi: ai-brain ({@code INCI_GROUPS}, nơi luật chạy), {@link ActiveGroups}
 * (thành phần admin gõ mới) và cột {@code ingredient.active_group} sau migration V15 / V24 / V43.
 * Trước V43 brain đã tính 6 dẫn xuất retinoid / BHA mà DB không gắn. Cấu hình như OmniAiApplicationTests (dùng chung context).
 */
@SpringBootTest
@Import(TestcontainersConfig.class)
class ActiveGroupsConsistencyTest {

    private static final Path BRAIN_RULES = Path.of("../ai-brain/app/rules/ingredients.py");
    private static final Pattern ENTRY = Pattern.compile("\"([^\"]+)\":\\s*\"([a-z_]+)\"");

    @Autowired
    JdbcTemplate jdbc;

    static Map<String, String> brainGroups() throws IOException {
        String source = Files.readString(BRAIN_RULES, StandardCharsets.UTF_8);
        int start = source.indexOf("INCI_GROUPS");
        String block = source.substring(start, source.indexOf('}', start));
        Map<String, String> groups = new HashMap<>();
        Matcher m = ENTRY.matcher(block);
        while (m.find()) {
            groups.put(m.group(1), m.group(2));
        }
        return groups;
    }

    @Test
    void javaListMatchesBrain() throws IOException {
        assertThat(brainGroups()).isNotEmpty().isEqualTo(ActiveGroups.BY_INCI);
    }

    @Test
    void migratedRowsMatchList() {
        Map<String, String> db = new HashMap<>();
        jdbc.query("SELECT lower(inci_name) AS name, active_group FROM ingredient WHERE active_group IS NOT NULL",
                rs -> {
                    db.put(rs.getString("name"), rs.getString("active_group"));
                });
        Map<String, String> present = new HashMap<>();
        jdbc.query("SELECT lower(inci_name) AS name FROM ingredient", rs -> {
            String group = ActiveGroups.of(rs.getString("name"));
            if (group != null) {
                present.put(rs.getString("name"), group);
            }
        });
        // Mọi tên trong danh sách có mặt ở DB đều được gắn đúng nhóm, và DB không gắn nhóm cho tên ngoài danh sách.
        assertThat(db).isEqualTo(present);
        // Catalog thật có các dẫn xuất này (V24), nên V43 phải đổi được dữ liệu.
        assertThat(db).containsEntry("capryloyl salicylic acid", "bha").containsEntry("hydroxypinacolone retinoate", "retinoid");
    }

    @Test
    void newIngredientGetsGroup() {
        assertThat(new Ingredient("Retinyl Acetate").getActiveGroup()).isEqualTo("retinoid");
        assertThat(new Ingredient(" Betaine Salicylate ").getActiveGroup()).isEqualTo("bha");
        assertThat(new Ingredient("Ethylhexyl Salicylate").getActiveGroup()).isNull();
        assertThat(new Ingredient("Sodium Ascorbyl Phosphate").getActiveGroup()).isNull();
    }
}
