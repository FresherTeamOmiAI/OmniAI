package com.omniai.sim.tiktok.order;

import com.omniai.sim.tiktok.common.ApiResponse;
import com.omniai.sim.tiktok.order.OrderModels.OrderList;
import com.omniai.sim.tiktok.order.OrderModels.OrderPage;
import com.omniai.sim.tiktok.order.OrderModels.SearchRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;

/**
 * Orders (docv2, T-51.2): Get Order List và Get Order Detail, path và version đúng theo từng trang. Đi qua
 * GatewayFilter nên có kiểm chữ ký, token, scope {@code seller.order.info} và shop_cipher.
 */
@RestController
public class OrderController {

    private final OrderBook book;

    public OrderController(OrderBook book) {
        this.book = book;
    }

    @PostMapping("/order/202309/orders/search")
    public ApiResponse<OrderPage> search(@RequestParam(value = "page_size", defaultValue = "20") int pageSize,
                                         @RequestParam(value = "page_token", required = false) String pageToken,
                                         @RequestBody(required = false) SearchRequest body) {
        return ApiResponse.ok(book.search(body, pageSize, pageToken));
    }

    /** {@code ids} là danh sách cách nhau bởi dấu phẩy, tối đa 50. */
    @GetMapping("/order/202507/orders")
    public ApiResponse<OrderList> detail(@RequestParam(value = "ids", required = false) String ids) {
        return ApiResponse.ok(new OrderList(book.detail(ids == null || ids.isBlank() ? null
                : Arrays.stream(ids.split(",")).filter(s -> !s.isBlank()).toList())));
    }
}
