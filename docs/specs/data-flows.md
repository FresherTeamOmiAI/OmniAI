# Luồng dữ liệu hub ↔ sàn: loại dữ liệu × sàn × endpoint / webhook

> Cập nhật: 2026-12-07 · T-29.4 tin chat chiều về qua inbox bền `inbound_event`; 2026-12-05 · T-48.3 (US-48) · Owner: HungDQ · tổng hợp từ code `dev` 5da9fe2
> Nguồn: `backend/src/main/java/com/omniai/channel/shopee/*`, `channel/tiktok/*`, `sync/*`, `order/*`, `rating/*`, `docs/channel-api/shopee.md`, `docs/channel-api/tiktok.md`

## Trách nhiệm
Hub (backend) là nguồn dữ liệu gốc (decisions #23). Bảng dưới cho biết mỗi loại dữ liệu đi/về qua **API nào của sàn** và **lớp nào của hub**. Shopee và TikTok Shop chạy 100% bằng simulator theo schema thật (decisions #22): `simulators/shopee` :8091, `simulators/tiktok-shop` :8090. Tên endpoint là của API thật; chỗ ghi **chưa đối chiếu** là giả định, chờ đối chiếu tài liệu sàn (`docs/channel-api/*`).

## Chiều đi (hub → sàn)

| Dữ liệu | Shopee (Open Platform v2) | TikTok Shop (API 202309) | Lớp ở hub | US · quyết định |
|---|---|---|---|---|
| Sản phẩm: tạo, sửa, ẩn/hiện, ảnh | `media_space/upload_image` → `product/add_item` (1 model mang giá + tồn) / `product/update_item` / `product/unlist_item` | `product/202309/images/upload` → `POST product/202309/products` (`idempotency_key`) / `PUT products/{id}` / `products/activate`, `products/deactivate` | `sync.ProductSyncService` + `ShopeeProductConnector`, `TiktokProductConnector` (aspect `PRODUCT`) | US-49, US-50 · #42, #73 |
| Giá theo kênh | `product/update_price` | `products/{id}/prices/update` | aspect `PRICE` (chỉ giá của đúng kênh đó) | US-50 · #43 |
| Tồn kho | `product/update_stock` | `products/{id}/inventory/update` | aspect `STOCK` (đổi tồn → mọi sàn chờ gửi) | US-50, US-51 · #43, #55 |
| Khuyến mãi | voucher `voucher/add_voucher`, `update_voucher`, `end_voucher`, `delete_voucher`, `get_voucher`; flash sale `discount/add_discount`, `add_discount_item`, `update_discount(_item)`, `end_discount`, `delete_discount(_item)`, `get_discount` | Activity: `promotion/202309/activities` (tạo, tìm), `activities/{id}` (sửa, xem), `activities/{id}/products` (thêm/bớt SKU), `activities/{id}/deactivate`; voucher = UNSUPPORTED | `sync.PromotionSyncService` + `ShopeePromotionConnector`, `TiktokPromotionConnector` (V31) | US-52 · #64, #75 |
| Trạng thái xử lý đơn: xác nhận | `logistics/get_shipping_parameter` → `logistics/ship_order` (pickup, khung giờ sớm nhất) | `fulfillment/202309/packages/{id}/ship` | `order.OrderStatusPusher`: `ShopeeOrderStatusPusher`, `TiktokOrderStatusPusher` | US-53 · #58, #65, #72 |
| Trạng thái xử lý đơn: huỷ | `order/cancel_order` (`OUT_OF_STOCK` kèm `item_list`) | `return_refund/202309/cancellations` (**chưa đối chiếu**) | như trên; sàn từ chối thì hub không đổi | US-53 · #58, #65, #72 |
| Câu trả lời chat của bot / nhân viên | `sellerchat/send_message` (ký) | `customer_service/202309/conversations/{id}/messages` | `ChannelSender`: `ShopeeSender`, `TiktokSender` (TikTok thử lại khi lỗi sau 200, V17) | US-21, US-25, US-35 · #41, #68, #76 |

## Chiều về (sàn → hub)

| Dữ liệu | Shopee | TikTok Shop | Lớp ở hub | US · quyết định |
|---|---|---|---|---|
| Tin chat của khách | push **code 10** → `POST /api/channels/shopee/push` (kiểm HMAC, ghi inbox `inbound_event`, trả 200 ngay, T-29.4) | webhook **type 14** `NEW_MESSAGE` (13 `NEW_CONVERSATION`) → `POST /api/channels/tiktok/webhook` (kiểm chữ ký, ghi inbox `inbound_event`, 200 ngay, T-29.4) | `ShopeeChatAdapter`, `TiktokChatAdapter` → `MessageRouter` | US-21, US-25 · #76 |
| Đơn hàng (kéo theo trừ tồn) | push **code 3** → `order/get_order_detail` | webhook **type 1** `ORDER_STATUS_CHANGE` → Get Order Detail `order/202507/orders` | `order.MarketplaceOrderService` (V25) → `MarketplaceStockListener` → `catalog.StockService` (V26) | US-51 · #55, #63 |
| Trạng thái duyệt / vi phạm sản phẩm | push **code 16** (`item_status`, `item_status_details[]`; thiếu thì `product/get_item_base_info`) **chưa đối chiếu** | webhook **type 35** `PRODUCT_AUDIT_STATUS_CHANGE` → Get Product `product/202309/products/{id}` (bản mới `202509`) | `sync.ProductReviewService` + `ShopeeReviewConnector`, `TiktokReviewConnector` (V29) | US-54 · #59, #67, #74 |
| Đánh giá sản phẩm | đọc chủ động 5 phút: `product/get_comment` (`cursor`, `more`) **chưa đối chiếu** | đọc chủ động 5 phút: `product/202309/reviews` (**API riêng của simulator**: TikTok không cho seller đọc đánh giá) | `rating.ProductRatingJob` + `ShopeeRatingSource`, `TiktokRatingSource` (V30) | US-55 · #61, #69 |
| Liên kết bằng mã đơn (khách tự nhập) | `order/get_order_detail` (`buyer_user_id`, `recipient_address`) | Get Order Detail (`recipient_address.phone_number`) | `identity` (`POST /api/me/order-claims`, V28) | US-26 · #57 |
| Uỷ quyền, token | `token/get`, `token/refresh` (simulator) | OAuth: `GET /api/admin/channels/tiktok/authorize` → callback `/api/channels/tiktok/oauth/callback`; webhook type 6/7 (huỷ / sắp hết uỷ quyền); `authorization/202309/shops`, `event/202309/webhooks` | `channel.credential` (V8, token lưu DB) | US-25 · #29 |

## Quy ước & bẫy
- **Mọi** push/webhook: kiểm chữ ký trên body gốc (so hằng thời gian, cửa sổ ±5 phút), chống trùng bằng `IdempotencyStore` (Redis, #66), trả 200 trước rồi xử lý nền. Đơn (code 3) và vi phạm (code 16) của Shopee xử lý ngay trong request (#76).
- Chiều đi luôn qua hàng đợi `product_channel_sync` / `promotion_channel_sync` (outbox): ghi cùng transaction với thay đổi trên hub, worker lấy bằng `FOR UPDATE SKIP LOCKED` + lease, thử lại có backoff, chống gửi trùng bằng hash nội dung (#42).
- Giá theo kênh chỉ gửi sang đúng kênh đó; kênh sở hữu (WEB) không có connector (UC-26).
- Nội dung đẩy ra sàn phải qua luật của kênh (UC-26, US-54): `sync.ContentPolicyCheck` (T-54.4, decisions #89), vi phạm thì không gửi, FAILED kèm lý do.
- Chiều về (tin chat): push / webhook ghi bảng `inbound_event` trước khi trả 200 (T-29.4, decisions #94), worker xử lý bằng SKIP LOCKED + lease, lỗi thì thử lại, hết lượt DEAD, nên app tắt giữa chừng không mất tin. Push đơn Shopee (code 3) và vi phạm (code 16) vẫn xử lý trong request (lỗi 500 để sàn gửi lại).
- Rủi ro đã biết: Shopee `add_item` không có idempotency key; cache `uri` ảnh TikTok / `image_id` Shopee chỉ trong bộ nhớ; danh mục, kho, kênh vận chuyển là giá trị giả định trong cấu hình.
