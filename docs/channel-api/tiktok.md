# TikTok Shop: bảng đối chiếu API cho simulator và đồng bộ hub ↔ kênh

> Cập nhật: 2026-12-09 · T-59.4 hub gửi tin `ORDER_CARD` sau câu tóm tắt đơn lên thay khách, `/sim/orders` nhận phí ship / giảm giá / voucher / hạn giao, `GET /sim/orders/{id}`; 2026-12-08 · T-58.4 câu nhân viên gửi CUSTOMER_SERVICE, sản phẩm bị xoá trên sàn thì tạo lại, activity bật lại có tiêu đề mới; 2026-12-07 · T-25.5 URL nhóm Event / Finance, ghi rõ URL đã tra cho Customer Service, Seller, Return & Refund (không có trang riêng tải được), kết luận đánh giá (mục 7.2), số decisions của V8; 2026-12-03 · T-55.2 simulator có `GET /product/202309/reviews` + `/sim/reviews` (mục 7.2); 2026-12-03 · US-29 chống trùng bằng Redis, fault trùng/trễ/xáo thứ tự (mục 5, 9); US-54 simulator tự duyệt sản phẩm, webhook PRODUCT_AUDIT_STATUS_CHANGE (mục 5, 9); 2026-12-03 · US-53 Ship Package (docv2) và Cancel Order (chưa đối chiếu) trên simulator, hub xác nhận / huỷ đơn; 2026-12-03 · US-52 simulator Promotion (Activity API), hub đẩy flash sale ra TikTok; voucher không có API tạo; 2026-12-03 · T-55.3 hub đọc đánh giá qua API riêng của simulator `GET /product/202309/reviews` (mục 7.2); 2026-12-03 · T-54.3 hub xử lý webhook PRODUCT_AUDIT_STATUS_CHANGE (type 35) và gọi Get Product (mục 5); 2026-12-01 · US-51 simulator Orders (Get Order List/Detail) + webhook ORDER_STATUS_CHANGE, hub lấy chi tiết đơn (mục 5, 7); 2026-11-18 · US-50 simulator nhận Products (mục 7); 2026-11-18 · T-25.4 mục 6, 9: thử lại và handoff khi gửi lỗi; 2026-11-11 · commit 0821a35 · Owner: TuTM · T-25.3 (US-25)
> DTO chi tiết từng API (request, response, mã lỗi): [tiktok-dto.md](tiktok-dto.md), sinh bằng `tools/channel-api/extract_tiktok_dto.py`.

## 1. Nguồn và độ tin cậy

| Nguồn | Ngày lấy | Ghi chú |
|---|---|---|
| TikTok Shop Partner Center, API Reference (`https://partner.tiktokshop.com/docv2`), các nhóm Authorization, Seller, Event, Customer Service, Products, Orders, Promotion, Fulfillment | 2026-11-11 | TuTM lưu 169 trang thành `.md` (thư mục `tịktok_api`, **không commit** vì là tài liệu của TikTok). Trang docv2 chỉ hiện khi chạy JavaScript, công cụ tự động không tải được. Path, version, scope, trường và mã lỗi trong file này lấy đúng từ các trang đó. |
| Hiểu biết chung về TikTok Shop Open API | | Dùng cho phần **thư mục không có**. Mỗi chỗ như vậy đánh dấu **(chưa đối chiếu)**. Code gom các giá trị này vào một chỗ: `TiktokErrorCode`, `TiktokSigner`, `WebhookType` (ở cả hub lẫn simulator). |

### URL từng trang (lấy 2026-11-18)
Thư mục đã lưu không ghi URL của chính trang, nên bảng dưới chỉ gồm các trang **được link chéo** từ trang khác trong thư mục (38 id khác nhau). Nhóm chưa có dòng nào thì ghi rõ. Mở bằng trình duyệt (cần JavaScript); `curl`/công cụ tự động chỉ nhận khung HTML 99 byte (đã thử 2026-11-18).

| Nhóm | Trang | URL |
|---|---|---|
| Authorization | Get Access Token | https://partner.tiktokshop.com/docv2/page/678e3a3292b0f40314a92d75 |
| Authorization | Get Authorized Shops | https://partner.tiktokshop.com/docv2/page/6507ead7b99d5302be949ba9 |
| Authorization | Partner authorization guide; hướng dẫn theo `user_type` 0 / 1 / 3 | https://partner.tiktokshop.com/docv2/page/669a301bd92cd602fd403ff9, https://partner.tiktokshop.com/docv2/page/678e3a344ddec3030b238fa0, https://partner.tiktokshop.com/docv2/page/678e3a362dccb8030ea6f98c, https://partner.tiktokshop.com/docv2/page/678e3a3978f4c20311b8b555 |
| Products | Create Product | https://partner.tiktokshop.com/docv2/page/6502fc8da57708028b42b18a |
| Products | Get Product | https://partner.tiktokshop.com/docv2/page/6509d85b4a0bb702c057fdda |
| Products | Get Categories / Get Attributes / Get Category Rules / Get Brands | https://partner.tiktokshop.com/docv2/page/6509c89d0fcef602bf1acd9b, https://partner.tiktokshop.com/docv2/page/6509c5784a0bb702c0561cc8, https://partner.tiktokshop.com/docv2/page/6509c0febace3e02b74594a9, https://partner.tiktokshop.com/docv2/page/6503075656e2bb0289dd5d01 |
| Products | Upload Product Image / Upload Product File | https://partner.tiktokshop.com/docv2/page/6509df95defece02be598a22, https://partner.tiktokshop.com/docv2/page/6509dffdc16ffe02b8dc10c5 |
| Products | Product Pricing (giá theo vùng) | https://partner.tiktokshop.com/docv2/page/67e1288d76cfee049d9af858 |
| Products | Webhook Product Status Change | https://partner.tiktokshop.com/docv2/page/650956aff1fd3102b90b6261 |
| Orders | Trang trạng thái đơn (`AWAITING_SHIPMENT`) | https://partner.tiktokshop.com/docv2/page/650b1b4bbace3e02b76d1011 |
| Orders | Danh sách lý do huỷ đơn | https://partner.tiktokshop.com/docv2/page/67e61eee427345048595487d (slug `https://partner.tiktokshop.com/docv2/page/cancel-reasons`) |
| Fulfillment | Get Package Detail / Ship Package / Get Warehouse List | https://partner.tiktokshop.com/docv2/page/650aa39fbace3e02b75d8617, https://partner.tiktokshop.com/docv2/page/650aa4f1defece02be6e7cb1, https://partner.tiktokshop.com/docv2/page/650aa418defece02be6e66b6 |
| Promotion | Update Activity Product | https://partner.tiktokshop.com/docv2/page/650d32c42aaa3602b86ccb5c |
| Event | Webhook Reverse Status Update (huỷ, hoàn tiền, trả hàng; bản tài liệu cũ `/doc`) | https://partner.tiktokshop.com/doc/page/63fd7459715d622a338c5437 (lấy 2026-12-07 qua link trong tài liệu connector DataVirtuality) |
| Event | Webhooks overview + NEW_MESSAGE | https://partner.tiktokshop.com/docv2/page/66143486ef8a1202dc323258 (id lấy từ link chéo, xem dưới) |
| Finance (không dùng) | Get Statement Transactions | https://partner.tiktokshop.com/docv2/page/650a6749defece02be67da87 (lấy 2026-12-07, cùng nguồn) |
| Customer Service, Seller | **Không tìm được URL trang riêng.** Đã tra 2026-12-07: tìm web `partner.tiktokshop.com docv2 Send Message customer_service`, `docv2 Get Active Shops seller 202309`: không có kết quả trên partner.tiktokshop.com (docv2 chỉ hiện khi chạy JavaScript nên công cụ tìm kiếm không đánh chỉ mục). Path và trường của 2 nhóm này vẫn đúng theo 169 trang đã lưu (mục 1) | |
| Return & Refund | **Không tìm được URL trang docv2.** Đã tra 2026-11-18 (4 URL slug ở mục 7.1, chỉ nhận khung JavaScript) và 2026-12-07 (tìm web `docv2 Cancel Order return_refund 202309`: chỉ có tài liệu bên thứ ba; trang useresponse nay cần đăng nhập). Path theo bên thứ ba, xem mục 7.1 | |

Các trang **chưa có trong thư mục**, cần mở docv2 để đối chiếu (mục 9):
- Get Access Token / Refresh Access Token (`docv2/page/678e3a3292b0f40314a92d75`)
- Sign your API request
- Webhooks overview + payload NEW_MESSAGE (`docv2/page/66143486ef8a1202dc323258`)
- Common error codes
- Rate limit
- Return & Refund

## 2. Hub và simulator

```
Seller (trình duyệt) --ủy quyền--> Simulator :8090 --redirect code--> Hub :8080 /api/channels/tiktok/oauth/callback
Buyer (bench, /sim/buyer/messages) -> Simulator --webhook NEW_MESSAGE (ký)--> Hub /api/channels/tiktok/webhook
Hub --Send Message (ký, access token)--> Simulator /customer_service/202606/conversations/{id}/messages
```

Simulator (`simulators/tiktok-shop`) giữ đúng path, version, tham số và envelope của TikTok. Hub chỉ cần đổi `TIKTOK_SIM_URL` là trỏ sang host thật (decisions #22: dự án không chạy live).

## 3. Quy ước chung của mọi API

- Base URL thật: `https://open-api.tiktokglobalshop.com`. Trên simulator: `http://localhost:8090`.
- Query bắt buộc: `app_key`, `timestamp` (Unix giây, UTC), `sign`. API dữ liệu shop còn cần `shop_cipher` (lấy từ Get Authorized Shops).
- Header: `content-type: application/json`, `x-tts-access-token: <access_token>`.
- Response luôn có dạng `{code, message, request_id, data}`. `code = 0` là thành công. Lỗi nghiệp vụ vẫn trả HTTP 200 kèm `code ≠ 0`. Hub log `request_id` để tra cứu.
- **Ký request (chưa đối chiếu):**
  1. Lấy mọi query param trừ `sign` và `access_token`, sắp theo key tăng dần.
  2. Nối thành chuỗi `key1value1key2value2...`, đặt `path` lên đầu.
  3. Nếu body không phải `multipart/form-data` thì nối thêm body thô.
  4. Bọc `app_secret` ở hai đầu, tính `HMAC-SHA256(key = app_secret)` rồi xuất hex chữ thường.
- **Phân trang:** dùng cursor `page_size` + `page_token`. Response trả `next_page_token`, chuỗi rỗng nghĩa là hết. Mỗi API có giới hạn riêng:

  | API | Giới hạn |
  |---|---|
  | Get Conversations | `page_size` 1–20 |
  | Get Conversation Messages | `page_size` 1–10, `sort_field` = `create_time` hoặc `index` |
  | Search Products | tổng kết quả ≤ 10.000, `seller_skus`/`sku_ids` ≤ 10 phần tử |
  | Search Promotion Activities | `page_token + page_size` < 10.000 |

- **Lọc:** khoảng thời gian dùng cặp `*_ge`/`*_le` (Products) hoặc `*_ge`/`*_lt` (Orders), tính bằng Unix giây. Ngoài ra lọc theo trạng thái (`status`, `order_status`, `audit_status`).
- **Thời gian:** CS và Orders tính bằng giây; Event (`create_time` của webhook) tính bằng **mili giây**. Hub phải đổi đơn vị theo từng API.

## 4. Ủy quyền OAuth2 và quản lý token

| Bước | API | Ghi chú |
|---|---|---|
| 1 | Seller mở URL ủy quyền (thật: `services.tiktokshop.com/open/authorize?service_id=...`; sim: `GET /oauth/authorize?app_key&state`) | Hub sinh `state` ngẫu nhiên và lưu lại để chống CSRF |
| 2 | Redirect về `redirect_uri?code=<auth_code>&state=` | Hub kiểm `state`. Code chỉ dùng được 1 lần |
| 3 | `GET /api/v2/token/get?app_key&app_secret&auth_code&grant_type=authorized_code` (host thật `auth.tiktok-shops.com`) **(chưa đối chiếu)** | Trả `access_token`, `access_token_expire_in` (thời điểm hết hạn, Unix giây), `refresh_token`, `refresh_token_expire_in`, `open_id`, `seller_name`, `seller_base_region`, `user_type`, `granted_scopes[]` |
| 4 | Get Authorized Shops `GET /authorization/202309/shops` | Lấy `shops[].id`, `cipher` |
| 5 | Update Shop Webhook `PUT /event/202309/webhooks` | Đăng ký nhận NEW_MESSAGE, NEW_CONVERSATION, SELLER_DEAUTHORIZATION, UPCOMING_AUTHORIZATION_EXPIRATION |
| Làm mới | `GET /api/v2/token/refresh?app_key&app_secret&refresh_token&grant_type=refresh_token` **(chưa đối chiếu)** | Trả về cặp token mới |

Hub lưu token trong bảng `channel_credential` (V8; comment trong file V8 ghi "decisions #27", số đúng là **#29**. Không sửa file migration vì Flyway tính checksum cả comment, DB đã chạy sẽ báo lỗi validate). Cách hub xử lý:
- Access token còn dưới 5 phút thì refresh trước khi gọi API.
- Gặp lỗi token thì refresh 1 lần rồi gọi lại.
- Mỗi shop chỉ 1 luồng được refresh tại một thời điểm, các luồng khác chờ kết quả.
- Refresh token hết hạn hoặc nhận webhook SELLER_DEAUTHORIZATION thì đặt `status` = `NEEDS_REAUTH` / `REVOKED` và ngừng gọi API.

Scope cần cấp: `seller.authorization.info`, `seller.customer_service`; từ S3 thêm `seller.product.basic`, `seller.product.write`, `seller.order.info`, `seller.promotion.info`, `seller.promotion.write`, `seller.fulfillment.basic`.

## 5. Webhook

- Đăng ký theo `event_type` (Event API). Có 17 loại, xem [tiktok-dto.md](tiktok-dto.md#update-shop-webhook).
- **Envelope (chưa đối chiếu):** `{type: int, tts_notification_id: string, shop_id: string, timestamp: int (giây), data: object}`.
  - Mã `type` mà hub dùng: 1 ORDER_STATUS_CHANGE, 6 SELLER_DEAUTHORIZATION, 7 UPCOMING_AUTHORIZATION_EXPIRATION, 13 NEW_CONVERSATION, 14 NEW_MESSAGE, 35 PRODUCT_AUDIT_STATUS_CHANGE.
  - `data` của PRODUCT_AUDIT_STATUS_CHANGE (**chưa đối chiếu**, US-54): hub chỉ đọc `product_id` (thêm `update_time` nếu có) rồi gọi Get Product `GET /product/202309/products/{product_id}` lấy `status`, `update_time`, `audit.status`, `audit_failed_reasons[]` (theo [tiktok-dto.md](tiktok-dto.md#get-product)). Simulator cần trả các field này (T-54.2).
  - `data` của ORDER_STATUS_CHANGE (**chưa đối chiếu**, lấy theo trang Event): `{order_id, order_status, is_on_hold_order, update_time}`. Hub chỉ dùng `order_id` rồi gọi Get Order Detail (decisions #63).
  - `data` của NEW_MESSAGE: `{message_id, conversation_id, type, content (chuỗi JSON), create_time, is_visible, index, sender{im_user_id, role}}`, cùng dạng với message trong Get Conversation Messages.
- **Chữ ký (chưa đối chiếu):** header `Authorization` = hex(`HMAC-SHA256(key = app_secret, msg = app_key + raw_body)`).
  - Hub kiểm trên **body thô**, so bằng thời gian hằng (`MessageDigest.isEqual`). Sai thì trả 401.
  - Hub từ chối `timestamp` lệch quá 5 phút để chống gửi lại (replay).
- **Phản hồi < 3 giây:** hub kiểm chữ ký rồi chống trùng, đưa việc vào hàng đợi async và trả **200 ngay**. Gọi AI Brain và gửi tin chạy ở luồng khác. Hàng đợi đầy thì trả 503 để sàn gửi lại.
- **Chống trùng (idempotency):**
  - Theo `tts_notification_id` (sàn gửi lại cùng sự kiện).
  - Theo `CHANNEL:message_id` trong `MessageRouter` (cùng tin đến qua 2 sự kiện khác nhau).
  - Thêm theo `shop_id:message_id` ở `TiktokWebhookProcessor` để không gửi Send Message 2 lần.
  - Cả ba lưu trong Redis (T-29.1, `omniai:idem:*`, giữ 24 h), nên chạy nhiều instance hub vẫn đúng. Redis lỗi thì tạm dùng bộ nhớ (decisions #66).
- **PRODUCT_AUDIT_STATUS_CHANGE (type 35, US-54, số type chưa đối chiếu):** `data = {product_id, status: APPROVED|FAILED, update_time}`. Simulator bắn sau khi tự duyệt sản phẩm (T-54.2); hub đọc lý do bằng Get Product (`audit`, `audit_failed_reasons`).
- **Retry của simulator:** không nhận 2xx hoặc quá 3 giây thì gửi lại tối đa 3 lần, có backoff. Mỗi lần giao đều ghi log ở `GET /sim/deliveries`.

## 6. Rate limit

- TikTok giới hạn QPS theo từng API và từng app **(chưa đối chiếu)**. CS còn có quota **10.000 request/ngày** (mã `45101004`, có trong thư mục).
- **Simulator:** tối đa **50 request đồng thời** cho mỗi app (`sim.rate-limit.max-concurrent`). Vượt thì trả HTTP 429 kèm `code` rate limit.
- **Hub:** tự giới hạn số request đồng thời dưới 50. Gặp 429 thì `TiktokApi` retry có backoff, tối đa 3 lần. Vẫn lỗi thì lượt gửi tin đó tính là lỗi tạm thời: `TiktokWebhookProcessor` thử lại cả lượt (mặc định 4 lần, backoff 2 s gấp đôi), hết lượt thì câu trả lời ghi `FAILED` + handoff (T-25.4).

## 7. Danh sách API

Cột "Sim S2": ✅ = simulator có code (S2; Products ở S4, US-50: Edit chưa có Partial Edit, Activate/Deactivate chưa có Delete/Recover). Các API khác chỉ ghi DTO, code theo US ở cột cuối.

| Nhóm | API | Method + path | Scope | Đi/Về | Sim S2 | US |
|---|---|---|---|---|---|---|
| Authorization | Get Access Token / Refresh | `GET /api/v2/token/get`, `/refresh` (chưa đối chiếu) | | | ✅ | 25 |
| Authorization | Get Authorized Shops | `GET /authorization/202309/shops` | seller.authorization.info | | ✅ | 25 |
| Seller | Get Active Shops | `GET /seller/202309/shops` | seller.shop.info | | | 49 |
| Event | Get / Update / Delete Shop Webhooks | `GET`/`PUT`/`DELETE /event/202309/webhooks` | seller.authorization.info | | ✅ | 25 |
| Customer Service | Get Conversations | `GET /customer_service/202309/conversations` | seller.customer_service | Về: hội thoại | ✅ | 25, 11 |
| Customer Service | Get Conversation | `GET /customer_service/202601/conversations/{id}` | seller.customer_service | Về | | 14 |
| Customer Service | Get Conversation Messages | `GET /customer_service/202309/conversations/{id}/messages` | seller.customer_service | Về | ✅ | 25, 11 |
| Customer Service | Create Conversation | `POST /customer_service/202309/conversations` | seller.customer_service | Đi | ✅ | 25 |
| Customer Service | Send Message | `POST /customer_service/202606/conversations/{id}/messages` | seller.customer_service | Đi: câu trả lời | ✅ | 25 |
| Customer Service | Mark Buyer Messages as Read | `POST /customer_service/202309/conversations/{id}/messages/read` | seller.customer_service | Đi | ✅ | 25 |
| Customer Service | Upload Image for Buyer Messages | `POST /customer_service/202309/images/upload` | seller.customer_service | Đi | | 47 |
| Customer Service | Get/Update Agent Settings | `GET`/`PUT /customer_service/202309/agents/settings` | seller.customer_service | | | 14 |
| Products | Search Products | `POST /product/202502/products/search` | seller.product.basic | Về: trạng thái duyệt | | 49, 54 |
| Products | Get Product | `GET /product/202309/products/{id}` | seller.product.basic | Về | ✅ (S4) | 49, 54 |
| Products | Create Product | `POST /product/202309/products` (có `idempotency_key`) | seller.product.write | Đi: sản phẩm | ✅ (S4) | 49 |
| Products | Edit / Partial Edit Product | `PUT /product/202509/products/{id}`, `POST .../partial_edit` | seller.product.write | Đi | ✅ (S4) | 49 |
| Products | Update Inventory | `POST /product/202309/products/{id}/inventory/update` | seller.product.write | Đi: tồn kho | ✅ (S4) | 50 |
| Products | Update Price | `POST /product/202309/products/{id}/prices/update` | seller.product.write | Đi: giá | ✅ (S4) | 50 |
| Products | Inventory Search | `POST /product/202309/inventory/search` | seller.product.basic | Về: đối soát tồn kho | | 50 |
| Products | Activate / Deactivate / Delete / Recover | `POST /product/202309/products/activate`, `/deactivate`, `DELETE /product/202309/products`, `POST .../recover` | seller.product.basic/delete | Đi: ẩn/hiện | ✅ (S4) | 49 |
| Products | Get Categories / Category Attributes / Category Rules / Brands / Recommend Category | `GET /product/202309/categories...`, `GET /product/202309/brands`, `POST /product/202309/categories/recommend` | seller.product.basic | | | 49 |
| Products | Upload Product Image | `POST /product/202309/images/upload` | seller.product.basic | Đi: ảnh | ✅ (S4) | 47, 49 |
| Orders | Get Order List | `POST /order/202309/orders/search` | seller.order.info | Về: đơn hàng | ✅ (S5, sim; hub chưa gọi) | 51 |
| Orders | Get Order Detail | `GET /order/202507/orders?ids=` | seller.order.info | Về | ✅ (S5) | 51 |
| Fulfillment | Ship Package | `POST /fulfillment/202309/packages/{package_id}/ship` | seller.fulfillment.basic | Đi: shop xác nhận giao đơn | ✅ (S6) | 53 |
| Orders | Get Order Price Details | `GET /order/202407/orders/{id}/price_detail` | seller.order.info | Về | | 51 |
| Promotion | Create / Update / Get / Search Activity | `/promotion/202309/activities...` | seller.promotion.write/info | Đi: khuyến mãi | ✅ (S6) | 52 |
| Promotion | Update / Remove Activity Products, Deactivate, Republish | `PUT`/`DELETE .../activities/{id}/products`, `POST .../deactivate`, `POST /promotion/202607/.../republish` | seller.promotion.write | Đi | ✅ (S6, trừ Republish) | 52 |
| Promotion | Get Coupon / Search Coupon List | `GET /promotion/202406/coupons/{id}`, `POST .../coupons/search` | seller.promotion.info | Về: voucher để bot nhắc. **Không có API tạo coupon**: voucher hub không đẩy ra TikTok được (decisions #64) | | 52 |
| Fulfillment | Search Package / Get Package Detail / Ship Package | `POST /fulfillment/202309/packages/search`, `GET .../packages/{id}`, `POST .../packages/{id}/ship` | seller.fulfillment.basic | Đi: trạng thái đơn | | 53 |

Các enum chính:
- `order_status`: UNPAID, ON_HOLD, AWAITING_SHIPMENT, PARTIALLY_SHIPPING, AWAITING_COLLECTION, IN_TRANSIT, DELIVERED, COMPLETED, CANCELLED.
- `activity_type`: FIXED_PRICE, DIRECT_DISCOUNT, FLASHSALE, SHIPPING_DISCOUNT, BUY_MORE_SAVE_MORE, GIFT_WITH_PURCHASE, BUY_X_GET_Y.
- Trạng thái sản phẩm: DRAFT, PENDING, FAILED, ACTIVATE, SELLER_DEACTIVATED, PLATFORM_DEACTIVATED, FREEZE, DELETED.
- `audit_status`: AUDITING, FAILED, APPROVED.
- Message `type` ở chiều về: TEXT, IMAGE, ALLOCATED_SERVICE, NOTIFICATION, BUYER_ENTER_FROM_*, PRODUCT_CARD, ORDER_CARD... Bot chỉ trả lời TEXT.

**Không đưa vào** (có trong thư mục nhưng không cần cho shop mỹ phẩm local ở VN):
- Global Product, Replicate: chỉ dành cho seller xuyên biên giới.
- FBT (Fulfillment by TikTok), Logistics, First Mile, customs, invoice: shop demo không giao hàng thật (SRS).
- Size chart, SKPP, Opportunity, SEO words, Image translation, Diagnose: tối ưu listing, ngoài phạm vi.
- Compliance (manufacturer, responsible person): yêu cầu riêng của EU.
- Blind box, POD, External order references: không có nghiệp vụ tương ứng.
- Get Customer Service Performance, Search Sessions, End Session: để dành cho dashboard nếu cần ở US-14.

### 7.1 Huỷ đơn, trả hàng (Return & Refund, US-53) **(chưa đối chiếu)**
Huỷ đơn **không** nằm trong nhóm Orders (Orders chỉ có danh sách lý do huỷ ở trang https://partner.tiktokshop.com/docv2/page/67e61eee427345048595487d). TikTok để huỷ đơn, trả hàng, hoàn tiền ở nhóm **Return & Refund**. Thư mục đã lưu không có nhóm này, docv2 không đọc được bằng công cụ tự động, nên bảng dưới lấy từ tài liệu tích hợp của bên thứ ba ([useresponse: Claims Handle](https://help.useresponse.com/hemi/knowledge-base/article/marketplaces-tiktok-marketplace-integration-v2-tiktok-order-management-tiktok-claims-handle), [useresponse: Cancel Order](https://help.useresponse.com/hemi/knowledge-base/article/marketplaces-tiktok-marketplace-integration-v2-tiktok-order-management-tiktok-cancel-order_1), lấy 2026-11-18). **Phải đối chiếu docv2 trước khi code US-53.**

| API | Method + path | Đi/Về | Nguồn |
|---|---|---|---|
| Cancel Order (seller huỷ) | `POST /return_refund/202309/cancellations` | Đi: hub huỷ đơn. **Đã code (S6, T-53.2)** theo giả định body `{order_id, cancel_reason}`, lý do `seller_cancel_out_of_stock` / `seller_cancel_buyer_request` / `seller_cancel_unreachable_address`, scope `seller.return_refund.basic` | useresponse Cancel Order |
| Search Cancellations | `POST /return_refund/202309/cancellations/search` | Về: yêu cầu huỷ của buyer | useresponse Claims Handle |
| Approve Cancellation | `POST /return_refund/202309/cancellations/{cancel_id}/approve` | Đi: chấp nhận huỷ | useresponse Claims Handle |
| Reject Cancellation | (chưa có nguồn) | Đi | |
| Search Returns | `POST /return_refund/202309/returns/search` (suy từ Search Cancellations, chưa có nguồn) | Về: yêu cầu trả hàng | |
| Create Return | `POST /return_refund/202309/returns` | Đi | useresponse Cancel Order |
| Webhook trạng thái huỷ / trả | `CANCELLATION_STATUS_CHANGE`, `RETURN_STATUS_CHANGE` (số `type` chưa có nguồn) | Về | mục 8 |

URL docv2 đã thử (2026-11-18, chỉ nhận khung JavaScript): `https://partner.tiktokshop.com/docv2/page/search-cancellations-202309`, `https://partner.tiktokshop.com/docv2/page/cancel-order-202309`, `https://partner.tiktokshop.com/docv2/page/search-returns-202309`, `https://partner.tiktokshop.com/docv2/page/cancel-reasons`.

### 7.2 Đánh giá sản phẩm (US-55)
Kết quả tra lại 2026-12-07 (T-25.5): vẫn **không có API đánh giá cho seller** trong Partner API theo mọi nguồn tìm được; phạm vi US-55 phần TikTok đã chốt là giả lập trên simulator (API riêng `GET /product/202309/reviews`, bên dưới).
**Không thấy API đánh giá** trong 10 nhóm đã lưu (Authorization, Seller, Event, Customer Service, Products, Orders, Promotion, Fulfillment, Fulfillment by TikTok, Logistics; `grep -ri review` trên 169 trang chỉ ra "review" theo nghĩa duyệt sản phẩm, duyệt yêu cầu bồi thường). Tìm web 2026-11-18: API đánh giá chính thức duy nhất thấy được là **Research API** của TikTok for Developers (`POST https://open.tiktokapis.com/v2/research/tts/review/`, scope `research.data.basic`, [trang tài liệu](https://developers.tiktok.com/docs/en/research-api-specs-query-tiktok-shop-reviews)). API này dành cho nghiên cứu, không phải API của seller, nên không dùng được cho hub. Các dịch vụ "TikTok Shop reviews API" khác là scraper không chính thức.
**Kết luận tạm:** chưa có bằng chứng Partner API có đánh giá cho seller. Chưa kết luận "không có" vì chưa mở được mục lục docv2. Nếu đúng là không có thì US-55 (S8) đổi thành chỉ giả lập trên simulator hoặc bỏ kênh TikTok, PO quyết.
**Hub đã làm (T-55.3):** gọi `GET /product/202309/reviews?product_id=&page_token=&page_size=`, đây là **API riêng của simulator**, không phải API TikTok (`TiktokShopClient.listReviews`, hình dạng ở [de-xuat-event-US54-US55.md](de-xuat-event-US54-US55.md)). Simulator đã có (T-55.2): mới trước, `page_size` 1..50, `next_page_token` rỗng khi hết, kèm `total_count`; tạo đánh giá bằng `POST /sim/reviews` hoặc form trong chi tiết sản phẩm ở `:8090/ui`. Fixture chung `shared/channel-fixtures/tiktok/list-reviews.response.json`. Nếu PO bỏ kênh TikTok khỏi US-55 thì chỉ cần bỏ bean `TiktokRatingSource`.

## 8. Gợi ý thêm (thiếu hoặc chưa hợp lý) và lý do

| Gợi ý | Lý do |
|---|---|
| Bổ sung trang **Get/Refresh Access Token, Sign request, Webhooks overview + NEW_MESSAGE, Common error codes, Rate limit** | Simulator không chạy được nếu thiếu các phần này. Hiện dùng hiểu biết chung, đánh dấu chưa đối chiếu |
| Bổ sung **Return & Refund**: Cancel Order, Search Cancellations, webhook `CANCELLATION_STATUS_CHANGE` | Trụ E cần "đơn hàng kể cả xác nhận/hủy" (US-53), nhưng hủy đơn **không nằm** trong nhóm Orders. Bản nháp ở mục 7.1 |
| **Không có API đánh giá sản phẩm** trong các nhóm đã đọc | US-55 (đánh giá về hub, S8) cần xác minh lại. Không có API thì đổi phạm vi US-55 hoặc chỉ giả lập. Kết quả tra ở mục 7.2 |
| Đăng ký `PRODUCT_AUDIT_STATUS_CHANGE`, `PRODUCT_STATUS_CHANGE` | Trạng thái duyệt/vi phạm sản phẩm về hub (US-54) mà không phải poll Search Products |
| **Thẻ đơn sau câu tóm tắt đơn** (T-59.4, decisions #111): hub gửi thêm Send Message `type=ORDER_CARD`, `content {"order_id"}`, role ROBOT (`TiktokShopClient.sendOrderCard`); lỗi chỉ ghi log | Luật TikTok xoá mọi URL trong câu chữ, nên link đơn đi bằng thẻ như sàn thật. UI simulator vẽ thẻ là link `#order=<id>` mở dialog đơn (giá, giảm giá, mã voucher, phí ship, tổng, hạn giao). Đơn được tạo qua `POST /sim/orders` (API điều khiển, **không có trên sàn thật**, decisions #110) |
| **Câu bot gửi `sender_role=ROBOT`, câu nhân viên gõ (US-35) gửi `CUSTOMER_SERVICE`** (`TiktokShopClient.sendText` / `sendAgentText`, T-58.4) | Người mua thấy câu nào là người thật trả lời. Trước 08/12 câu nhân viên cũng là ROBOT (TC-35-08 Playwright tìm ra) |
| **Edit Product / Update Price / Inventory báo sản phẩm không còn** (`12052032`, `12019150`, simulator `12052260`) thì tạo lại sản phẩm, lưu mã mới (`ListingGoneException`, T-58.4) | Seller xoá sản phẩm hoặc simulator khởi động lại: trước đây hub giữ `product_id` cũ và lỗi mãi |
| **Bật lại khuyến mãi đã tắt thì activity mới có tiêu đề `<tên> #<id>-<giờ base36>`** (T-58.4) | Activity cũ vẫn giữ tiêu đề trên sàn, tạo trùng bị `17029004 Duplicate activity title` |
| **Bỏ qua tin của SHOP, ROBOT, SYSTEM, CUSTOMER_SERVICE** và tin `is_visible=false` | NEW_MESSAGE bắn cả cho tin shop vừa gửi. Không lọc thì bot tự trả lời chính mình (vòng lặp vô hạn) |
| Hub tự nhớ tin đã gửi (theo `message_id` của buyer) | Send Message không có idempotency key, nên retry sau timeout có thể làm khách nhận 2 tin |
| Sắp tin theo `index`, không theo thứ tự webhook đến | Webhook có thể đến sai thứ tự; tài liệu nói `index` tăng theo thời gian (không tăng chặt) |
| Kiểm `can_send_message` hoặc xử lý `45109001` trước khi gửi | Sàn không cho shop gửi tin trong mọi hội thoại (luật 30/60 ngày). Lỗi này thì chuyển nhân viên, không retry |
| Theo dõi quota CS 10.000 request/ngày (`45101004`) | Đồng bộ lại (backfill) hội thoại bằng Get Messages có thể dùng hết quota |
| Kiểm `timestamp` của webhook | Chữ ký đúng vẫn có thể bị gửi lại (replay) |
| Khóa refresh token theo shop | Hai luồng cùng refresh sẽ làm refresh token cũ mất hiệu lực, luồng chậm hơn bị lỗi |
| Dùng `idempotency_key` khi Create Product | Retry tạo sản phẩm không tạo ra bản trùng (US-49) |
| Cập nhật tồn kho bằng `sku_warehouse_stock_update_mode = INCREMENTAL` | Tài liệu khuyên **không** dùng FULL để đồng bộ tồn kho (FULL bỏ liên kết kho) |

## 9. Kịch bản biên (simulator phải giả lập được)

| Ca | Simulator trả về | Hub xử lý | Test |
|---|---|---|---|
| Access token hết hạn / sai | `code` token (chưa đối chiếu: 105002 / 105001) | Refresh 1 lần rồi gọi lại | `TiktokTokenManagerTest`, `/sim/faults` |
| Refresh token hết hạn | `code` refresh (chưa đối chiếu) | `NEEDS_REAUTH`, handoff | như trên |
| Sai scope | `code` scope (chưa đối chiếu: 105005) | Không retry, câu trả lời `FAILED` + handoff | `TiktokWebhookIT` |
| Sai chữ ký / `app_key` / timestamp lệch | `code` 106001 / 106002 (chưa đối chiếu) | Lỗi cấu hình, không retry | sim `GatewayTest` |
| invalid_params: thiếu `type`/`content`, TEXT > 2000 ký tự, `page_size` ngoài khoảng | `45101002` (CS) | Không retry, log | sim `CustomerServiceTest` |
| Nội dung nhạy cảm | `45101006` | Gửi `fallback_message` của kênh | sim |
| Không được gửi trong hội thoại | `45109001` | Không retry, câu trả lời `FAILED` + handoff | `TiktokWebhookIT` |
| Shop không có quyền với hội thoại | `45102007` | Không retry, `FAILED` + handoff | `TiktokWebhookIT` |
| Send Message lỗi mạng / 5xx / `36009003` sau khi đã trả 200 | | Thử lại tới 4 lần (backoff 2 s gấp đôi), hết lượt thì `FAILED` + handoff | `TiktokWebhookIT` |
| Hàng đợi xử lý của hub đầy | | Trả 503 (`busy`), bỏ đánh dấu `tts_notification_id` để lần gửi lại được nhận | `TiktokWebhookIT` |
| Vượt 50 request đồng thời | HTTP 429 | Backoff, tối đa 3 lần | sim `RateLimitTest` |
| Webhook trùng / trễ / hub trả 5xx | Gửi lại tối đa 3 lần | Chống trùng theo `tts_notification_id` | hub `TiktokWebhookIT` |
| Fault US-29: mỗi webhook N bản song song, trễ, xáo thứ tự (`/sim/faults` `webhook_duplicates`, `webhook_delay_ms`, `webhook_reorder_ms`) | | Mỗi tin buyer đúng 1 câu trả lời (Redis, T-29.1) | hub `TiktokWebhookIT.duplicatedAndShuffled...`, sim `WebhookTest`, `bench.faults` |
| Sản phẩm vi phạm (link, SĐT, kênh khác, từ ngữ y khoa) | Get Product `audit.status=FAILED` + `audit_failed_reasons`, webhook type 35, sản phẩm `FAILED` | Hiện trạng thái và lý do (T-54.3, LucVT) | sim `ProductAuditTest` |
| Brain chậm > 3 s | | Webhook vẫn trả 200 ngay, tin gửi sau | như trên |

**Xung đột tồn kho** (thiết kế cho US-50/51, chưa code ở S2):
- *Tình huống:* buyer đặt hàng (sàn giữ hàng cho đơn, bắn ORDER_STATUS_CHANGE) đúng lúc hub gọi Update Inventory với số lượng tuyệt đối. Update Inventory đặt `quantity` tuyệt đối cho từng kho, kể cả ở chế độ INCREMENTAL, nên giá trị hub tính trước khi có đơn sẽ ghi đè lên phần sàn vừa trừ.
- *Mã lỗi sàn đã có trong tài liệu:*
  - `12052561`: không đủ tồn kho cho phần đã giữ.
  - `12052165`: không đủ để giữ cho chiến dịch.
  - `12052393`: sản phẩm đang khóa vì khuyến mãi.
  - `12052037`: thao tác thất bại, cần kiểm tra lại tồn kho trước khi thử lại.
- *Simulator (S5):* tách `available` và `reserved`.
  - Đơn mới chuyển hàng từ `available` sang `reserved` dưới khóa.
  - Update Inventory với `quantity` nhỏ hơn `reserved` thì trả `12052561`.
  - Có cờ trễ để đặt đơn chen vào giữa lúc hub đọc và lúc hub ghi.
- *Hub:* hub là nguồn gốc, tồn kho đẩy lên sàn = tồn hub − đơn đã nhận nhưng chưa trừ.
  - Gặp `12052561`/`12052037`: gọi Inventory Search để đọc lại, tính lại rồi gửi lại (tối đa 3 lần).
  - Mỗi SKU chỉ 1 luồng đẩy tồn kho tại một thời điểm. Đơn mới đến thì đẩy lại.
  - Test: 2 luồng chạy song song (đặt đơn và cập nhật tồn kho), cuối cùng tồn sàn = tồn hub − đơn và không bao giờ âm.

## 10. Khác Shopee (để ChienPX đối chiếu với `shopee.md`, chưa đối chiếu)

| Điểm | TikTok Shop | Shopee Open Platform |
|---|---|---|
| Định danh shop | `shop_cipher` trong query | `shop_id` trong query |
| Chữ ký request | HMAC-SHA256, gồm path + query đã sắp xếp + body, bọc secret | HMAC-SHA256 trên `partner_id + path + timestamp + access_token + shop_id` |
| Version | Nằm trong path, theo từng API (`202309`, `202606`...) | `/api/v2/...` |
| Webhook | Đăng ký qua API Event theo từng shop | Cấu hình push trên console của app |
| Envelope | `{code, message, request_id, data}` | `{error, message, request_id, response}` |
