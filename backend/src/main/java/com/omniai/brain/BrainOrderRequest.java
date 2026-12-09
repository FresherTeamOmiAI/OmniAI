package com.omniai.brain;

/**
 * Khách nhờ lên đơn trong chat sàn ({@code ChatResponse.order_request} của ai-brain, T-59.3). Brain chọn SKU và số
 * lượng; hub lên đơn và ghép câu tóm tắt (decisions #110).
 */
public record BrainOrderRequest(String sku, int quantity) {
}
