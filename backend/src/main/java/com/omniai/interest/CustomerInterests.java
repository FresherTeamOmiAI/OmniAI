package com.omniai.interest;

import com.omniai.catalog.Product;
import com.omniai.catalog.ProductRepository;
import com.omniai.common.ChannelType;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Sản phẩm khách quan tâm ở mọi kênh (US-59, T-59.2, decisions #112). Brain đọc để hiểu "tạo đơn cho tôi" là món nào
 * khi khách hỏi ở kênh khác; admin xem ở trang danh tính. Chỉ ghi cho khách đã biết là ai (customer_id).
 */
@Service
public class CustomerInterests {

    public static final int DEFAULT_LIMIT = 5;
    public static final int MAX_LIMIT = 20;
    /** Đọc dư để gộp các lần hỏi lại cùng 1 SKU mà vẫn đủ {@code limit} SKU khác nhau. */
    private static final int SCAN = 100;

    /** 1 SKU, lần gần nhất khách quan tâm. {@code name} null nếu sản phẩm đã ẩn. */
    public record Interest(String sku, String name, String channel, CustomerProductInterest.Kind kind, Instant at) {
    }

    public record InterestList(List<Interest> interests) {
    }

    private final CustomerProductInterestRepository repository;
    private final ProductRepository products;
    private final Clock clock;

    public CustomerInterests(CustomerProductInterestRepository repository, ProductRepository products, Clock clock) {
        this.repository = repository;
        this.products = products;
        this.clock = clock;
    }

    @Transactional
    public void record(Long customerId, String sku, ChannelType channel, CustomerProductInterest.Kind kind) {
        if (customerId == null || sku == null || sku.isBlank()) {
            return;
        }
        repository.save(new CustomerProductInterest(customerId, sku.trim().toUpperCase(Locale.ROOT), channel.name(),
                kind, clock.instant()));
    }

    /** SKU khác nhau, mới nhất trước, tối đa {@code limit} (1..{@value #MAX_LIMIT}). */
    @Transactional(readOnly = true)
    public InterestList recent(long customerId, int limit) {
        int wanted = Math.max(1, Math.min(MAX_LIMIT, limit));
        Map<String, CustomerProductInterest> latest = new LinkedHashMap<>();
        for (CustomerProductInterest row : repository.findByCustomerIdOrderByCreatedAtDescIdDesc(customerId,
                PageRequest.of(0, SCAN))) {
            latest.putIfAbsent(row.getSku(), row);
            if (latest.size() >= wanted) {
                break;
            }
        }
        Map<String, Product> bySku = products.findAllBySkuInAndActiveTrue(latest.keySet()).stream()
                .collect(Collectors.toMap(Product::getSku, Function.identity(), (a, b) -> a));
        List<Interest> result = new ArrayList<>();
        for (CustomerProductInterest row : latest.values()) {
            Product p = bySku.get(row.getSku());
            result.add(new Interest(row.getSku(), p == null ? null : p.getName(), row.getChannel(), row.getKind(),
                    row.getCreatedAt()));
        }
        return new InterestList(result);
    }
}
