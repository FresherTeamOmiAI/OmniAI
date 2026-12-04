package com.omniai.sim.shopee.review;

import com.omniai.sim.shopee.SimProperties;
import com.omniai.sim.shopee.common.ShopeeSign;
import com.omniai.sim.shopee.push.PushDispatcher;
import com.omniai.sim.shopee.store.ShopeeStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shopee duyệt sản phẩm (US-54, T-54.1, LucVT): sau add_item / update_item item vào {@code REVIEWING}; sau
 * {@code sim.review.delay} simulator kiểm tên và mô tả theo YAML luật kênh (cùng bộ với PolicyEngine của hub:
 * {@code common.yaml} + {@code shopee.yaml}). Vi phạm thì {@code BANNED} kèm {@code item_status_details}, không thì
 * về trạng thái shop muốn (NORMAL / UNLIST); rồi phát {@code violation_item_push} code 16
 * {@code {item_id, item_status, item_status_details[], update_time}} tới hub. Cách làm giống simulator TikTok
 * (decisions #67): chỉ phát kết luận, kết luận của lần duyệt cũ bị bỏ khi sửa đè.
 */
@Component
public class ItemReviewer implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ItemReviewer.class);
    public static final int VIOLATION_ITEM_PUSH = 16;
    static final String DEFAULT_SUGGESTION = "Sửa nội dung vi phạm rồi gửi lại";
    private static final Map<String, String> SUGGESTIONS = Map.of(
            "no-external-link", "Xoá link ra ngoài sàn khỏi tên / mô tả rồi gửi lại",
            "no-phone", "Xoá số điện thoại khỏi tên / mô tả rồi gửi lại",
            "no-other-channel", "Không nhắc tới sàn hoặc kênh liên hệ khác trong nội dung",
            "no-medical-claim", "Mỹ phẩm không được nói công dụng chữa bệnh, dùng cách nói như \"hỗ trợ cải thiện\"");

    /** Một luật duyệt: lấy từ YAML luật kênh hoặc dựng sẵn. */
    public record Rule(String id, String description, Pattern pattern) {
    }

    /** Một dòng {@code item_status_details}. */
    public record Violation(String violationType, String violationReason, String suggestion) {
    }

    private final ShopeeStore store;
    private final PushDispatcher pushes;
    private final SimProperties props;
    private final JsonMapper json;
    private final List<Rule> rules;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "item-review");
        t.setDaemon(true);
        return t;
    });

    public ItemReviewer(ShopeeStore store, PushDispatcher pushes, SimProperties props, JsonMapper json) {
        this.store = store;
        this.pushes = pushes;
        this.props = props;
        this.json = json;
        this.rules = loadRules(props.review().policyFiles());
    }

    /** Hẹn kết luận cho lần duyệt {@code version} của item. */
    public void submit(long itemId, int version) {
        scheduler.schedule(() -> conclude(itemId, version), props.review().delay().toMillis(), TimeUnit.MILLISECONDS);
    }

    /** Lý do vi phạm của tên + mô tả theo luật đã nạp; rỗng là đạt. */
    public List<Violation> review(String itemName, String description) {
        List<Violation> out = new ArrayList<>();
        check("item_name", itemName, out);
        check("description", description, out);
        return out;
    }

    /** Ép kết quả (POST /api/simulator/shopee/items/{id}/review). BANNED mà không có lý do thì ghi lý do chung. */
    public Optional<ShopeeStore.ReviewResult> force(long itemId, String itemStatus, List<String> reasons) {
        List<Violation> violations = new ArrayList<>();
        if (!"NORMAL".equals(itemStatus)) {
            List<String> texts = reasons == null || reasons.isEmpty() ? List.of("Nội dung vi phạm chính sách sàn") : reasons;
            for (String text : texts) {
                violations.add(new Violation("LISTING_VIOLATION", text, DEFAULT_SUGGESTION));
            }
        }
        Optional<ShopeeStore.ReviewResult> result = store.forceReview(props.shopId(), itemId, itemStatus,
                json.writeValueAsString(violations));
        result.ifPresent(this::notifyHub);
        return result;
    }

    public List<Rule> rules() {
        return rules;
    }

    private void check(String field, String text, List<Violation> out) {
        if (text == null || text.isBlank()) {
            return;
        }
        for (Rule rule : rules) {
            Matcher m = rule.pattern().matcher(text);
            if (m.find()) {
                out.add(new Violation(rule.id(), rule.description() + " ở " + field + " (\"" + m.group().trim() + "\")",
                        SUGGESTIONS.getOrDefault(rule.id(), DEFAULT_SUGGESTION)));
            }
        }
    }

    private void conclude(long itemId, int version) {
        try {
            store.itemDetail(props.shopId(), itemId).ifPresent(item -> {
                List<Violation> violations = review(item.itemName(), item.description());
                store.concludeReview(itemId, version, violations.isEmpty(), json.writeValueAsString(violations))
                        .ifPresent(this::notifyHub);
            });
        } catch (RuntimeException e) {
            log.error("Duyệt item {} lỗi: {}", itemId, e.toString(), e);
        }
    }

    private void notifyHub(ShopeeStore.ReviewResult result) {
        ObjectNode data = json.createObjectNode();
        data.put("item_id", result.itemId());
        data.put("item_status", result.itemStatus());
        ArrayNode details = data.putArray("item_status_details");
        details.addAll((ArrayNode) json.readTree(result.itemStatusDetails()));
        data.put("update_time", result.updateTime());
        ObjectNode push = json.createObjectNode();
        push.set("data", data);
        push.put("shop_id", props.shopId());
        push.put("code", VIOLATION_ITEM_PUSH);
        push.put("timestamp", Instant.now().getEpochSecond());
        String raw = json.writeValueAsString(push);
        String authorization = ShopeeSign.push(props.pushCallbackUrl(), raw, props.partnerKey());
        store.saveViolationPush(result.itemId(), result.itemStatus(), raw, authorization);
        pushes.dispatch(VIOLATION_ITEM_PUSH, Long.toString(result.itemId()), raw, authorization);
        log.info("Item {} duyệt xong: {}", result.itemId(), result.itemStatus());
    }

    // ---------- luật ----------

    static List<Rule> loadRules(List<String> files) {
        List<Rule> loaded = new ArrayList<>();
        for (String file : files == null ? List.<String>of() : files) {
            Path path = Path.of(file);
            if (!Files.isRegularFile(path)) {
                log.warn("Không thấy file luật {}, bỏ qua", path.toAbsolutePath().normalize());
                continue;
            }
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                Map<String, Object> doc = new Yaml().load(reader);
                Object list = doc == null ? null : doc.get("rules");
                if (list instanceof List<?> items) {
                    for (Object item : items) {
                        if (item instanceof Map<?, ?> r && r.get("pattern") != null) {
                            loaded.add(rule(String.valueOf(r.get("id")), String.valueOf(r.get("description")),
                                    String.valueOf(r.get("pattern"))));
                        }
                    }
                }
            } catch (IOException | RuntimeException e) {
                log.warn("Không đọc được file luật {}: {}", path, e.toString());
            }
        }
        if (loaded.isEmpty()) {
            log.warn("Không nạp được luật kênh nào, dùng luật duyệt dựng sẵn");
            return builtIn();
        }
        log.info("Duyệt sản phẩm theo {} luật: {}", loaded.size(), loaded.stream().map(Rule::id).toList());
        return List.copyOf(loaded);
    }

    static List<Rule> builtIn() {
        return List.of(
                rule("no-external-link", "Không gửi link ra ngoài sàn", "(https?://|www\\.)\\S+"),
                rule("no-phone", "Không cho/xin số điện thoại", "(\\+?84|0)([\\s.\\-]?\\d){8,10}"),
                rule("no-other-channel", "Không nhắc tới kênh bán/liên hệ khác",
                        "\\b(tiktok|lazada|tiki|zalo|facebook|messenger|telegram)\\b"),
                rule("no-medical-claim", "Mỹ phẩm không được quảng cáo như thuốc",
                        "\\b(điều trị|chữa khỏi|chữa|đặc trị|trị (mụn|nám|thâm|sẹo|tàn nhang))\\b"));
    }

    /** Cùng cờ với PolicyEngine của hub: không phân biệt hoa thường, Unicode. */
    private static Rule rule(String id, String description, String regex) {
        return new Rule(id, description, Pattern.compile(regex,
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS));
    }

    @Override
    public void destroy() {
        scheduler.shutdownNow();
    }
}
