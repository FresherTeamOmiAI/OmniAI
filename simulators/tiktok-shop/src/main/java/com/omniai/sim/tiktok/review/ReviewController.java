package com.omniai.sim.tiktok.review;

import com.omniai.sim.tiktok.common.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Đánh giá sản phẩm (US-55, T-55.2). {@code GET /product/202309/reviews} đi qua cổng ký như API Products (scope
 * {@code seller.product.basic}) nhưng <b>không phải API TikTok</b>, chỉ có ở simulator. {@code /sim/reviews} là API
 * điều khiển để test case và demo tạo đánh giá thay buyer.
 */
@RestController
public class ReviewController {

    private final ReviewBook book;

    public ReviewController(ReviewBook book) {
        this.book = book;
    }

    @GetMapping("/product/202309/reviews")
    public ApiResponse<ReviewBook.ReviewPage> list(@RequestParam(name = "product_id", required = false) String productId,
                                                   @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                                   @RequestParam(name = "page_token", required = false) String pageToken) {
        return ApiResponse.ok(book.page(productId, pageSize, pageToken));
    }

    @PostMapping("/sim/reviews")
    public ReviewBook.Review add(@RequestBody(required = false) ReviewBook.NewReview body) {
        return book.add(body);
    }

    @GetMapping("/sim/reviews")
    public List<ReviewBook.Review> all() {
        return book.all();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, String>> invalid(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", "invalid_request", "message", e.getMessage()));
    }
}
