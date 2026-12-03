package com.omniai.sim.tiktok.promotion;

import com.omniai.sim.tiktok.common.ApiResponse;
import com.omniai.sim.tiktok.promotion.PromotionModels.Activity;
import com.omniai.sim.tiktok.promotion.PromotionModels.ActivityRequest;
import com.omniai.sim.tiktok.promotion.PromotionModels.ActivityResult;
import com.omniai.sim.tiktok.promotion.PromotionModels.DeactivateResult;
import com.omniai.sim.tiktok.promotion.PromotionModels.ProductsRequest;
import com.omniai.sim.tiktok.promotion.PromotionModels.ProductsResult;
import com.omniai.sim.tiktok.promotion.PromotionModels.RemoveRequest;
import com.omniai.sim.tiktok.promotion.PromotionModels.SearchRequest;
import com.omniai.sim.tiktok.promotion.PromotionModels.SearchResult;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Promotion (docv2, T-52.3): path và version đúng theo từng trang. Đi qua GatewayFilter: Get/Search cần
 * {@code seller.promotion.info}, còn lại {@code seller.promotion.write}.
 */
@RestController
public class PromotionController {

    private final PromotionBook book;

    public PromotionController(PromotionBook book) {
        this.book = book;
    }

    @PostMapping("/promotion/202309/activities")
    public ApiResponse<ActivityResult> create(@RequestBody(required = false) ActivityRequest body) {
        return ApiResponse.ok(book.create(body));
    }

    @PutMapping("/promotion/202309/activities/{activityId}")
    public ApiResponse<ActivityResult> update(@PathVariable String activityId,
                                              @RequestBody(required = false) ActivityRequest body) {
        return ApiResponse.ok(book.update(activityId, body));
    }

    @PutMapping("/promotion/202309/activities/{activityId}/products")
    public ApiResponse<ProductsResult> updateProducts(@PathVariable String activityId,
                                                      @RequestBody(required = false) ProductsRequest body) {
        return ApiResponse.ok(book.updateProducts(activityId, body == null ? null : body.products()));
    }

    @DeleteMapping("/promotion/202309/activities/{activityId}/products")
    public ApiResponse<ProductsResult> removeProducts(@PathVariable String activityId,
                                                      @RequestBody(required = false) RemoveRequest body) {
        return ApiResponse.ok(book.removeProducts(activityId, body == null ? null : body.productIds(),
                body == null ? null : body.skuIds()));
    }

    @PostMapping("/promotion/202309/activities/{activityId}/deactivate")
    public ApiResponse<DeactivateResult> deactivate(@PathVariable String activityId) {
        return ApiResponse.ok(book.deactivate(activityId));
    }

    @GetMapping("/promotion/202309/activities/{activityId}")
    public ApiResponse<Activity> get(@PathVariable String activityId) {
        return ApiResponse.ok(book.get(activityId));
    }

    @PostMapping("/promotion/202309/activities/search")
    public ApiResponse<SearchResult> search(@RequestBody(required = false) SearchRequest body) {
        return body == null ? ApiResponse.ok(book.search(null, null, null, null))
                : ApiResponse.ok(book.search(body.status(), body.activityTitle(), body.pageSize(), body.pageToken()));
    }
}
