package com.omniai.sim.tiktok.product;

import com.omniai.sim.tiktok.SimProperties;
import com.omniai.sim.tiktok.event.WebhookDispatcher;
import com.omniai.sim.tiktok.event.WebhookType;
import com.omniai.sim.tiktok.product.ProductModels.AuditFailedReason;
import com.omniai.sim.tiktok.product.ProductModels.StoredProduct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sàn duyệt sản phẩm (US-54, T-54.2): hub tạo/sửa sản phẩm thì sau {@code sim.audit.delay} simulator kiểm tiêu đề và
 * mô tả theo YAML luật kênh (cùng bộ với PolicyEngine của hub: link, số điện thoại, kênh khác, từ ngữ y khoa).
 * Có vi phạm thì {@code audit.status = FAILED} kèm {@code audit_failed_reasons}, không thì APPROVED; rồi bắn webhook
 * {@code PRODUCT_AUDIT_STATUS_CHANGE} (type 35) {@code {product_id, status, update_time}}. Hub đọc lý do bằng Get Product.
 * Hình dạng theo docs/channel-api/de-xuat-event-US54-US55.md.
 */
@Component
public class ProductAuditor implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ProductAuditor.class);
    static final String LISTING_PLATFORM = "TIKTOK_SHOP";

    /** Gợi ý sửa theo id luật; luật khác dùng câu chung. */
    private static final Map<String, String> SUGGESTIONS = Map.of(
            "no-external-link", "Xoá link ra ngoài sàn khỏi nội dung rồi gửi lại",
            "no-phone", "Xoá số điện thoại khỏi nội dung rồi gửi lại",
            "no-other-channel", "Không nhắc tới sàn hoặc kênh liên hệ khác trong nội dung",
            "no-medical-claim", "Mỹ phẩm không được nói công dụng chữa bệnh, dùng cách nói như \"hỗ trợ cải thiện\"");
    private static final String DEFAULT_SUGGESTION = "Sửa nội dung vi phạm rồi gửi lại";

    /** Một luật duyệt: lấy từ YAML luật kênh hoặc dựng sẵn. */
    record Rule(String id, String description, Pattern pattern) {
    }

    private final ProductCatalog catalog;
    private final WebhookDispatcher webhooks;
    private final SimProperties props;
    private final List<Rule> rules;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "product-audit");
        t.setDaemon(true);
        return t;
    });

    public ProductAuditor(ProductCatalog catalog, WebhookDispatcher webhooks, SimProperties props) {
        this.catalog = catalog;
        this.webhooks = webhooks;
        this.props = props;
        this.rules = loadRules(props.audit().policyFiles());
    }

    @EventListener
    public void onSubmitted(ProductCatalog.Submitted submitted) {
        scheduler.schedule(() -> conclude(submitted), props.audit().delay().toMillis(), TimeUnit.MILLISECONDS);
    }

    /** Ép kết quả (POST /sim/products/{id}/audit). reasons rỗng mà FAILED thì ghi một lý do chung. */
    public StoredProduct force(String productId, String status, List<String> reasons) {
        List<AuditFailedReason> failed = List.of();
        if (ProductCatalog.FAILED.equals(status)) {
            List<String> texts = reasons == null || reasons.isEmpty() ? List.of("Nội dung vi phạm chính sách sàn") : reasons;
            failed = List.of(new AuditFailedReason(LISTING_PLATFORM, "description", List.copyOf(texts),
                    List.of(DEFAULT_SUGGESTION)));
        }
        StoredProduct p = catalog.force(productId, status, failed);
        notifyHub(p);
        return p;
    }

    /** Lý do từ chối của sản phẩm theo luật đã nạp; rỗng là duyệt. */
    List<AuditFailedReason> review(StoredProduct p) {
        List<AuditFailedReason> out = new ArrayList<>();
        check("title", p.title(), out);
        check("description", p.description() == null ? "" : p.description().replaceAll("<[^>]+>", " "), out);
        return out;
    }

    List<Rule> rules() {
        return rules;
    }

    private void check(String position, String text, List<AuditFailedReason> out) {
        if (text == null || text.isBlank()) {
            return;
        }
        List<String> reasons = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();
        for (Rule rule : rules) {
            Matcher m = rule.pattern().matcher(text);
            if (m.find()) {
                reasons.add(rule.description() + " (\"" + m.group().trim() + "\")");
                String suggestion = SUGGESTIONS.getOrDefault(rule.id(), DEFAULT_SUGGESTION);
                if (!suggestions.contains(suggestion)) {
                    suggestions.add(suggestion);
                }
            }
        }
        if (!reasons.isEmpty()) {
            out.add(new AuditFailedReason(LISTING_PLATFORM, position, List.copyOf(reasons), List.copyOf(suggestions)));
        }
    }

    private void conclude(ProductCatalog.Submitted submitted) {
        try {
            catalog.get(submitted.productId()).ifPresent(p -> {
                List<AuditFailedReason> reasons = review(p);
                String status = reasons.isEmpty() ? ProductCatalog.APPROVED : ProductCatalog.FAILED;
                catalog.conclude(p.id(), submitted.version(), status, reasons).ifPresent(this::notifyHub);
            });
        } catch (RuntimeException e) {
            log.error("Duyệt sản phẩm {} lỗi: {}", submitted.productId(), e.toString(), e);
        }
    }

    private void notifyHub(StoredProduct p) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("product_id", p.id());
        data.put("status", p.audit().status());
        data.put("update_time", p.updateTime());
        webhooks.dispatch(props.shop().id(), WebhookType.PRODUCT_AUDIT_STATUS_CHANGE, data);
        log.info("Sản phẩm {} duyệt xong: {}", p.id(), p.audit().status());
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
                        "\\b(shopee|lazada|tiki|zalo|facebook|messenger|telegram)\\b"),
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
