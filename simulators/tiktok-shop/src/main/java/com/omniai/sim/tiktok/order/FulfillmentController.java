package com.omniai.sim.tiktok.order;

import com.omniai.sim.tiktok.common.ApiResponse;
import com.omniai.sim.tiktok.order.OrderModels.CancelRequest;
import com.omniai.sim.tiktok.order.OrderModels.CancelResult;
import com.omniai.sim.tiktok.order.OrderModels.ShipRequest;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Shop xử lý đơn (T-53.2): Ship Package (docv2 Fulfillment 202309, scope {@code seller.fulfillment.basic}) và Cancel
 * Order (Return &amp; Refund 202309, scope {@code seller.return_refund.basic}; path, body và scope CHƯA ĐỐI CHIẾU docv2).
 */
@RestController
public class FulfillmentController {

    private final OrderBook book;

    public FulfillmentController(OrderBook book) {
        this.book = book;
    }

    @PostMapping("/fulfillment/202309/packages/{packageId}/ship")
    public ApiResponse<Map<String, Object>> ship(@PathVariable String packageId,
                                                 @RequestBody(required = false) ShipRequest body) {
        book.shipPackage(packageId);
        return ApiResponse.okEmpty();
    }

    @PostMapping("/return_refund/202309/cancellations")
    public ApiResponse<CancelResult> cancel(@RequestBody(required = false) CancelRequest body) {
        return ApiResponse.ok(book.cancelBySeller(body == null ? null : body.orderId(), body == null ? null : body.cancelReason()));
    }
}
