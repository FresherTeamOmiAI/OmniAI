package com.omniai.rating;

import com.omniai.catalog.ProductErrors;
import com.omniai.catalog.ProductService;
import com.omniai.common.ChannelType;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;

/**
 * Admin xem đánh giá từ sàn theo sản phẩm (US-55, T-55.3). Nằm dưới {@code /api/admin/**} nên cần HTTP Basic admin.
 * Trả {@code {summary: [{channel, count, average}], ratings: {items, page, size, total}}}, mới nhất trước.
 */
@RestController
public class AdminRatingController {

    static final int MAX_SIZE = 100;

    private final ProductRatingService ratings;
    private final ProductService products;

    public AdminRatingController(ProductRatingService ratings, ProductService products) {
        this.ratings = ratings;
        this.products = products;
    }

    @GetMapping("/api/admin/products/{id}/ratings")
    public ProductRatingService.ProductRatings list(@PathVariable long id,
                                                    @RequestParam(required = false) String channel,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > MAX_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "page >= 0, size trong 1.." + MAX_SIZE);
        }
        try {
            products.get(id);
        } catch (ProductErrors.NotFound e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
        return ratings.ofProduct(id, channel(channel), page, size);
    }

    private static String channel(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ChannelType.valueOf(raw.trim().toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "kênh không hợp lệ: " + raw);
        }
    }
}
