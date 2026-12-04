# Hợp đồng API

> Cập nhật: 2026-12-04 · T-21.6 push Shopee trả 200 `{error:""}` ngay (bỏ `final_text`), hàng đợi đầy 503 `busy`; `/api/simulator/shopee/webchat` thêm `wait_ms`; 2026-12-04 · T-55.1 simulator Shopee `get_comment`, `/api/simulator/shopee/comments`; 2026-12-04 · T-53.3 Shopee xác nhận (`get_shipping_parameter` + `ship_order`) / huỷ (`cancel_order`) đơn; 2026-12-04 · T-45.4 `/api/me/data/export` thêm `linkSuggestions`; 2026-12-03 · T-35.1, T-35.2 `/api/conversations/queue`, `/{id}/claim`, `/{id}/release`, `/{id}/reply`, `ConversationView.handoffStatus/handoffReason/handoffAt/assignedTo`, `MessageView.author/agentName`, frame `agent` của `/ws/chat`; T-55.2 `GET /product/202309/reviews`, `/sim/reviews` của simulator TikTok; 2026-12-03 · T-29.2 `/sim/faults` của 2 simulator thêm trùng N bản, xáo thứ tự; T-54.2 Get Product của simulator TikTok có `audit`, `audit_failed_reasons`, webhook PRODUCT_AUDIT_STATUS_CHANGE, `POST /sim/products/{id}/audit`; 2026-12-03 · T-37.4 gợi ý liên kết xác suất `GET /api/me/link-suggestions`, `POST .../{id}/confirm`, `POST .../{id}/reject`, lỗi `409 suggestion_stale`; 2026-12-03 · T-37.3 `/api/me/data/export`: đơn có `recipient`; 2026-12-03 · T-53.2 TikTok có `OrderStatusPusher` (Ship Package, Cancel Order); simulator TikTok `POST /fulfillment/202309/packages/{id}/ship`, `POST /return_refund/202309/cancellations`, đơn có `packages[]`; 2026-12-03 · T-52.3 Promotion của simulator TikTok (`/promotion/202309/activities...`, scope `seller.promotion.info/.write`), `/sim/promotions`; T-52.1 `/api/admin/sync/promotions`; 2026-12-03 · T-55.3 `GET /api/admin/products/{id}/ratings` (đánh giá từ sàn theo sản phẩm); 2026-12-03 · T-54.3 `GET /api/admin/sync/reviews/by-ids` (trạng thái duyệt trên sàn, `ReviewView`); 2026-12-01 · T-53.1 admin đơn sàn `GET /api/admin/orders`, `POST .../{id}/confirm`, `POST .../{id}/cancel`; 2026-12-01 · T-26.1 liên kết bằng mã đơn `POST /api/me/order-claims`; simulator Shopee: đơn có `buyer_user_id`, `recipient_address` (SĐT che, lộ 3 số cuối); 2026-12-01 · T-30.1 dữ liệu cá nhân `/api/me/data`, `/api/me/data/export`, `DELETE /api/me/identities/{id}`, `POST /api/me/data/erase`; 2026-12-01 · T-51.2 Orders của simulator TikTok (`/order/202309/orders/search`, `/order/202507/orders`, scope `seller.order.info`) và `/sim/orders`; T-51.3 hub nhận webhook type 1 và push Shopee code 3 rồi lưu đơn; 2026-12-01 · T-22.3 nhận mã OMNI trong chat sàn ngay trong `MessageRouter`, câu bot trả, tin sàn mang `customerId`; 2026-11-20 · T-33.1 khuyến mãi theo kênh `GET /api/promotions`, `/api/admin/promotions`, lịch sử giá `/api/admin/products/{id}/price-history` (decisions #53); 2026-11-19 · T-23.1 lịch sử đơn mọi kênh `GET /api/me/orders`, `GET /api/internal/customers/{id}/orders`, `OrderView.externalOrderId`; 2026-11-19 · T-43.3 `ChatResponse.products`, `BotReply.products` (thẻ gợi ý, chỉ WEB); 2026-11-18 · T-22.1 mã liên kết OMNI `/api/me/link-codes`, `/api/me/link-requests`, `/api/internal/link-codes/claim`; T-19.3 API hồ sơ da `/api/me/profile` (JWT) và `/api/internal/customers/{id}/profile` (`X-Internal-Token`); T-21.5, T-21.6 simulator Shopee tách ra `simulators/shopee` (:8091, trang `/ui`); bonus: API `/sim/ui/*` và trang `/ui` của simulator TikTok; T-49.3 sửa ghi chú `/api/admin/sync/channels` (đã có SHOPEE, TIKTOK); T-50.1–T-50.4 API Products của simulator TikTok, `aspect` và `/link` của đồng bộ; 2026-11-18 · T-49.1 `/api/admin/sync/**` trạng thái đồng bộ sản phẩm ra sàn; T-14.2 lọc `/api/conversations` theo ngày, vi phạm, handoff; `ConversationView` thêm số liệu; T-25.4 `MessageView.deliveryStatus`, `deliveryAttempts`; 2026-11-13 · T-04.1 ghi chú JSON sau V15; T-09.3 `/api/orders`; T-09.2 bộ lọc `GET /api/products`; T-04.1 `prices` theo kênh, `GET /api/admin/sales-channels` (decisions #32); trước đó US-11 (T-11.2), US-25, T-47.1
> Nguồn: `backend/.../channel/simulator/*`, `channel/web/*`, `channel/tiktok/*`, `catalog/ProductController.java`, `catalog/AdminProductController.java`, `catalog/ProductRequest.java`, `promotion/PromotionController.java`, `promotion/AdminPromotionController.java`, `promotion/PromotionRequest.java`, `promotion/PromotionView.java`, `conversation/ConversationController.java`, `brain/*`, `common/*`, `ai-brain/app/main.py`, `ai-brain/app/schemas.py`, `shared/schemas/canonical-message.schema.json`, `web/src/shared/types.ts`

JSON phía backend dùng **camelCase**. Riêng hợp đồng backend → ai-brain dùng **snake_case**.

## Backend (cổng 8080)

| Method | Path | Request | Response | Ghi chú |
|---|---|---|---|---|
| POST | `/api/simulator/{channel}/messages` | `{messageId?, userId*, text*}` | `BotReply` | `channel` viết thường: web, shopee, tiktok. Bỏ trống `messageId` thì server tự sinh UUID; gửi trùng `messageId` thì nhận lại kết quả cũ. Dùng cho bench và trang `/admin/policy`. |
| GET | `/api/products?skinType=&category=&minPrice=&maxPrice=&page=&size=&sort=` | | `PageResponse<ProductCard>` = `{items, page, size, total}`, `ProductCard` = `{id, sku, brand, name, category, skinTypes, imageUrl, prices, stock}` (từ T-43.1; INCI, mô tả, nguồn, barcode chỉ có ở `GET /api/products/{id}`) | Chỉ trả sản phẩm `active=true`. Lọc tuỳ chọn, kết hợp AND (T-09.2): `skinType` 1 loại da (`oily, dry, combination, sensitive, normal`, khớp nguyên giá trị trong `skinTypes`); `category` 1 danh mục; `minPrice`/`maxPrice` theo **giá web** (`prices.WEB`, VND, gồm cả mốc). Không phân biệt hoa thường, bỏ trống = không lọc. Giá trị ngoài từ vựng, giá âm, `minPrice > maxPrice` thì `400` ProblemDetail có `errors[{field, message}]`; sai kiểu số thì `400`. Mặc định size 20, sort `id`; `size` > 100 bị hạ về 100; sort chỉ theo `id`, `name`, `createdAt`, field khác `400` ở `errors[].field = sort` (US-43). JSON ≥ 1 KB nén gzip khi request có `Accept-Encoding: gzip`. |
| GET | `/api/products/sku/{sku}` | | `{sku, brand, name, category, prices, stock}` hoặc 404 | Giá theo kênh và tồn của SKU đang bán (US-15). AI Brain gọi endpoint này. SKU ẩn hoặc không có thì 404. |
| GET | `/api/products/{id}` | | `Product` hoặc 404 | Sản phẩm `active=false` cũng trả 404 (SRS G-06). |
| WS | `/ws/chat` | text frame `{messageId, text}` | text frame `BotReply` (`finalText` rỗng + `handoff=true` khi nhân viên đang lo hội thoại, US-35), hoặc `{error:"invalid_message", messageId}`, hoặc frame chủ động `{messageId: "agent-…", channel: "WEB", finalText, agent: true, handoff: false, products: []}` khi admin trả lời thay bot | Kênh WEB. Origin cho phép: `WEB_ALLOWED_ORIGINS`. JSON hỏng hoặc text rỗng/null thì server trả frame lỗi, không im lặng; `messageId` lấy từ tin gửi lên, là `null` nếu JSON hỏng. Session vẫn mở. Widget có timeout 12 s (lớn hơn `omniai.brain.timeout` 10 s): hết giờ thì báo "Shop đang bận". **Đăng nhập (US-13):** mở `/ws/chat?token=<JWT>`; token hợp lệ thì `channelUserId` = customer id, hội thoại `web:c<customerId>` (nối lại vẫn cùng hội thoại), `customerId` vào `CanonicalMessage`. Thiếu/sai/hết hạn token thì vẫn nối như khách vãng lai (`channelUserId` = session id). |
| GET | `/actuator/health`, `/actuator/info` | | | |

## Đăng nhập người mua (US-13, T-13.1)

Đăng ký = đăng nhập bằng email + OTP 6 số (SRS UC-07, NFR-08). Email được trim + viết thường. `/api/auth/**` mở công khai; `/api/me` cần `Authorization: Bearer <token>` (JWT HS256, `sub` = customer id, claim `email`, `iss=omniai`, hạn 7 ngày), thiếu/sai/hết hạn thì `401`. JWT **không** mở được `/api/admin/**` (admin vẫn Basic, decisions #39). Nguồn: `identity/AuthController.java`, `AuthExceptionHandler.java`.

| Method | Path | Request | Response | Ghi chú |
|---|---|---|---|---|
| POST | `/api/auth/otp` | `{email*, consent*}` | `202 {expiresInSeconds: 300, resendAfterSeconds: 60}` | `consent` phải là `true` (đồng ý xử lý dữ liệu cá nhân). Mã gửi qua email (`OTP_SENDER=smtp`) hoặc in ra log backend (`log`, mặc định dev). Gửi mã mới thì mã cũ mất hiệu lực |
| POST | `/api/auth/otp/verify` | `{email*, code*}` (`code` 6 chữ số) | `200 {token, expiresAt, customer: {id, email, displayName}, newCustomer}` | Đúng mã: tạo `customer` nếu chưa có, gắn `channel_identity` WEB (`linked_by=OTP`, `consent_at`). Mã dùng 1 lần |
| GET | `/api/me` | Bearer | `{id, email, displayName}` | Khách không còn trong DB thì `401` |

Lỗi là ProblemDetail có `code`: `400` sai dữ liệu (`errors[{field, message}]`), `401 otp_invalid` (kèm `attemptsLeft`), `401 otp_expired` (chưa gửi mã / hết 5 phút / đã dùng), `423 otp_locked` (sai 5 lần, khoá email 15 phút, chặn cả gửi mã), `429 otp_rate_limited` (gửi lại < 60 s hoặc đã 5 mã trong 1 giờ), `503 otp_send_failed` (SMTP lỗi). `423`/`429` có `retryAfterSeconds` và header `Retry-After`.

## Hồ sơ da (US-19, T-19.3, SRS UC-13)

1 khách 1 hồ sơ, dùng chung mọi kênh đã liên kết. Dữ liệu sức khoẻ: mọi lần ghi phải có `consent: true` (decisions #48). Nguồn: `profile/*`.

- `SkinProfileRequest = {skinType?, skinConcerns?: [mã], allergies?: [chuỗi], pregnant?, consent*}`. `skinType` ∈ bảng `skin_type` (`oily, dry, combination, sensitive, normal`, không phân biệt hoa thường) hoặc rỗng; `skinConcerns` ∈ bảng `skin_concern` (bỏ trùng); `allergies` ≤ 10 mục, mỗi mục 1–60 ký tự sau khi trim, bỏ trùng không phân biệt hoa thường, giữ thứ tự; `pregnant` = mang thai **hoặc** cho con bú, null = false. PUT thay toàn bộ hồ sơ.
- `SkinProfileView = {customerId, skinType, skinConcerns, allergies, pregnant, source: FORM|CHAT, healthConsentAt, updatedAt}`. `healthConsentAt` = lần đồng ý đầu, không đổi khi sửa.
- Sai dữ liệu → `400` ProblemDetail `errors[{field, message}]` (`consent`, `skinType`, `skinConcerns[i]`, `allergies`, `allergies[i]`). Chưa khai → `404`.

| Method | Path | Ai gọi | Response | Ghi chú |
|---|---|---|---|---|
| GET | `/api/me/profile` | Web, `Authorization: Bearer <JWT>` | `SkinProfileView` / `404` | Thiếu/sai token, Basic admin, hoặc khách đã bị xoá → `401` |
| PUT | `/api/me/profile` | Web | `SkinProfileView` | `source = FORM` |
| DELETE | `/api/me/profile` | Web | `204` | Rút consent: xoá hồ sơ. Không có hồ sơ vẫn `204` |
| GET | `/api/internal/customers/{customerId}/profile` | ai-brain, header `X-Internal-Token` | `SkinProfileView` / `404` | `customerId` = `ChatRequest.customer_id`. Khách không có → `404` |
| PUT | `/api/internal/customers/{customerId}/profile` | ai-brain | `SkinProfileView` | `source = CHAT`. Chỉ gọi sau khi khách xác nhận hồ sơ và đồng ý trong chat (UC-13 bước 2, T-19.1) |

`/api/internal/**`: header `X-Internal-Token` phải bằng env `INTERNAL_API_TOKEN` của backend (ai-brain đặt cùng giá trị). Thiếu, sai, server chưa đặt token, hay dùng Basic admin / JWT khách → `401` (không có body).

## Mã liên kết OMNI (US-22, T-22.1, SRS UC-08)

Gắn danh tính Shopee/TikTok vào khách đã đăng nhập web (decisions #49). Nguồn: `identity/LinkCodeService.java`, `MeLinkController.java`, `InternalLinkController.java`, `LinkExceptionHandler.java`.

1. Web lấy mã `OMNI-XXXXXX` (6 ký tự `A–Z`, `2–9`, bỏ `O`, `I`), hạn 15 phút. Lấy mã mới thì mã cũ chưa ai gõ bị thu hồi. Backend chỉ lưu SHA-256 nên không xem lại mã cũ được.
2. Khách gõ mã trong chat sàn. Adapter tìm mã bằng regex `(?i)\bOMNI-[A-HJ-NP-Z2-9]{6}\b` (`LinkCodes.PATTERN`) rồi gọi thẳng `LinkCodeService.claim` trong `MessageRouter` (T-22.3, `channel/LinkCodeChat`, decisions #62). API nội bộ `claim` vẫn giữ cho simulator/công cụ ngoài. Mã dùng 1 lần.
   - Câu có mã không đi AI Brain. Bot trả câu cố định (vẫn qua PolicyEngine, không nhắc "web"): nhận mã, mã sai kèm số lượt còn lại, hết hạn/đã dùng, tạm khoá kèm số phút, đã liên kết rồi, hoặc lỗi hệ thống thì bảo gửi lại.
   - Mã trong log hội thoại bị che thành `OMNI-******`.
3. Web hiện yêu cầu "Liên kết tài khoản Shopee ***abc?". Khách tick consent và xác nhận trong 15 phút kể từ lúc gõ mã thì `channel_identity` được gắn: `linked_by = LINK_CODE`, `confidence = 1.0`, `consent_at`.
4. Sau commit, `LinkCodeService` phát `identity.ChannelIdentityLinked`; `channel/LinkConfirmedNotifier` gửi chủ động câu "đã liên kết" vào đúng hội thoại sàn qua `ChannelSender` (Shopee `send_message`, TikTok Send Message). Nơi gửi chỉ nhớ trong bộ nhớ 15 phút: app restart thì bỏ qua câu báo này.

| Method | Path | Ai gọi | Body | Response | Ghi chú |
|---|---|---|---|---|---|
| POST | `/api/me/link-codes` | Web, `Bearer <JWT>` | – | `201 {code, expiresAt, expiresInSeconds: 900}` | T-22.2 |
| GET | `/api/me/link-requests` | Web | – | `200 [{id, channel, channelUser: "***abc", claimedAt, confirmBefore}]` | Chỉ yêu cầu đang chờ, còn hạn xác nhận |
| POST | `/api/me/link-requests/{id}/confirm` | Web | `{consent*}` | `200 {channel, channelUser, linkedAt}` | T-22.4. `consent` khác `true` → `400 errors[{field: consent}]` |
| POST | `/api/me/link-requests/{id}/reject` | Web | – | `204` | |
| POST | `/api/me/order-claims` | Web, US-26 | `{channel*: SHOPEE\|TIKTOK, orderId*: 4-64 ký tự [A-Za-z0-9_-], phoneLast3*: 3 chữ số, consent*: true}` | `200 {channel, channelUser (che), linkedAt}` | Hub tra đơn qua Order API của sàn (`OrderOwnerLookup`): người mua của đơn được gắn vào khách nếu 3 số cuối SĐT nhận hàng khớp (`linked_by=ORDER_CLAIM`, decisions #57). Người mua đã gắn chính khách này thì trả lại liên kết cũ |
| GET | `/api/me/link-suggestions` | Web, US-37 (T-37.4) | | `200 [{id, channel: SHOPEE\|TIKTOK, orderCount, lastOrderAt, score, reasons: ["NAME_SAME", "PHONE_TAIL_SAME", ...]}]`, điểm cao trước | "Có phải bạn cũng mua ở X?" (UC-11). Mốc so: hồ sơ web + các tài khoản sàn khách đã liên kết; chỉ trả người mua sàn chưa gắn ai, điểm ≥ 0,8 (`IdentitySimilarity`), khách chưa từ chối. **Không gắn gì** cho tới khi khách xác nhận. Không trả mã người mua, tên, SĐT người nhận (decisions #71). Chưa liên kết sàn nào thì thường rỗng |
| POST | `/api/me/link-suggestions/{id}/confirm` | Web, US-37 | `{consent*: true}` | `200 {channel, channelUser (che), linkedAt}` | Tính lại điểm, vẫn đạt mới gắn (`linked_by=PROBABILISTIC_CONFIRMED`, `confidence` = điểm), ghi consent `CHANNEL_LINK`. `404` gợi ý không có / của khách khác / đã trả lời; `409 suggestion_stale` điểm không còn đạt; `409 identity_already_linked` người mua đã thuộc khách khác |
| POST | `/api/me/link-suggestions/{id}/reject` | Web, US-37 | | `204` | Không gợi ý lại người mua này cho khách. `404` như trên |
| POST | `/api/internal/link-codes/claim` | T-22.3, header `X-Internal-Token` | `{channel*: SHOPEE\|TIKTOK, channelUserId*, code*}` | `200 {status: "PENDING_CONFIRMATION", confirmBefore}` | `code` nhận chữ thường, khoảng trắng, thiếu tiền tố `OMNI-` |

Lỗi là ProblemDetail có `code`:
- `404 link_code_invalid`: không có mã này; kèm `attemptsLeft`.
- `404 order_claim_invalid` (order-claims): không có đơn, SĐT không khớp hoặc đơn không có người mua (gộp chung để không lộ đơn nào tồn tại); kèm `attemptsLeft`. Sai 5 lần/giờ/khách thì `423 link_locked`.
- `503 order_lookup_unavailable` (order-claims): Order API của sàn lỗi hoặc shop chưa kết nối; không tính lần sai.
- `409 suggestion_stale` (link-suggestions confirm, US-37): dữ liệu đơn đã đổi, điểm tính lại dưới ngưỡng; web tải lại danh sách.
- `410 link_code_expired`:
  - claim: mã hết hạn, đã thu hồi hoặc đã được gõ; kèm `attemptsLeft`.
  - confirm/reject: yêu cầu đã xử lý hoặc quá hạn xác nhận.
- `423 link_locked`: danh tính kênh thất bại 5 lần trong 1 giờ (cửa sổ trượt); kèm `retryAfterSeconds` và header `Retry-After`.
- `409 identity_already_linked`: danh tính kênh đã gắn khách (claim), hoặc đã gắn khách khác (confirm). Không gộp.
- `400 errors[{field, message}]`: sai body, hoặc `channel = WEB`.
- `404`: yêu cầu không có hoặc của khách khác.
- `401`: thiếu JWT/token, hoặc khách đã bị xoá.

Sau khi liên kết, `MessageRouter` tìm khách bằng `ChannelIdentityRepository.findByChannelAndExternalId(channel, channelUserId)` để điền `CanonicalMessage.customerId` cho mọi tin sàn (T-22.3): hội thoại lưu `customer_id`, AI Brain nhận `customer_id`.

## Dữ liệu cá nhân (US-30, T-30.1, SRS UC-12)

Nguồn: `privacy/PersonalDataService.java`, `MePrivacyController.java`, `PrivacyExceptionHandler.java`. Cần JWT người mua; khách = `sub`. Quy tắc xoá: decisions #56.

| Method | Path | Body | Trả về |
|---|---|---|---|
| GET | `/api/me/data` | | `{customer: {id, email, displayName, phone, createdAt}, identities: [{id, channel, externalId, linkedBy, consentAt, createdAt, unlinkable}], hasSkinProfile, conversations, messages, orders, consents: [{type, action, at}]}`. "Của khách" theo cùng quy ước lịch sử đơn (decisions #52): hội thoại có `customer_id` hoặc của danh tính sàn đang gắn |
| GET | `/api/me/data/export` | | File JSON (`Content-Disposition: attachment`): `{exportedAt, customer, identities, skinProfile, conversations: [{id, channel, startedAt, lastMessageAt, messages: [{direction, text, at}]}], orders: [{id, channel, externalOrderId, status, totalAmount, createdAt, recipient, items: [...]}], linkSuggestions: [{channel, score, reasons, status, createdAt, decidedAt}], consents}`. `recipient` = `{name, phone, province, district}` của đơn sàn (SĐT đã che), null với đơn web hoặc sàn chưa trả (T-37.3). `linkSuggestions` = gợi ý liên kết hub đã đưa và quyết định của khách (US-37, T-45.4), không có mã / đơn của người mua được gợi ý. Câu bot chỉ xuất câu khách thực nhận (không xuất `raw_text`, bỏ câu bị chặn) |
| DELETE | `/api/me/identities/{id}` | | `204`. Gỡ danh tính sàn: `customer_id`, `linked_by`, `confidence`, `consent_at` về NULL; hội thoại của danh tính đó bỏ `customer_id`; log `CHANNEL_LINK WITHDRAWN`. `409` với danh tính WEB, `404` nếu không phải của khách |
| POST | `/api/me/data/erase` | `{confirmEmail}` | `200 {conversations, ordersAnonymized, identities}`. Xác nhận bước 2: email phải trùng email tài khoản (không phân biệt hoa thường), sai thì `400` và không đổi gì. Sau khi xoá, token cũ gọi `/api/me/**` nhận `401` |

Rút đồng ý dữ liệu sức khoẻ = `DELETE /api/me/profile` (log `HEALTH_DATA WITHDRAWN`). `consents[].type`: `PERSONAL_DATA` (đăng nhập web), `CHANNEL_LINK` (liên kết sàn), `HEALTH_DATA` (hồ sơ da); `action`: `GRANTED | WITHDRAWN`.

## Đơn sàn cho admin (`/api/admin/orders`, US-53, T-53.1)

Nguồn: `order/AdminMarketplaceOrderController.java`, `AdminMarketplaceOrderService.java`, cổng `OrderStatusPusher`. Basic ADMIN. Quy tắc: decisions #58.

| Method | Path | Body | Trả về |
|---|---|---|---|
| GET | `/api/admin/orders?channel=&status=&page=&size=` | | `PageResponse` của `{id, channel, externalOrderId, buyer (che, vd. ***677), status (gốc của sàn), totalAmount, createdAt, updatedAt, items: [{sku, productName, unitPrice, quantity, onHub}], canConfirm, canCancel}`. Chỉ đơn sàn (không có WEB), mới nhất trước, `size` tối đa 100 |
| POST | `/api/admin/orders/{id}/confirm` | | Đơn sau khi sàn nhận: `status` = trạng thái pusher trả (Shopee `PROCESSED`, TikTok `AWAITING_COLLECTION`). Chỉ khi đơn `READY_TO_SHIP` / `AWAITING_SHIPMENT`. TikTok (T-53.2, `channel/tiktok/TiktokOrderStatusPusher`): Get Order Detail lấy `packages[0].id` rồi Ship Package (`handover_method` PICKUP). Shopee (T-53.3, `channel/shopee/ShopeeOrderStatusPusher`): `GET v2.logistics.get_shipping_parameter` lấy địa chỉ lấy hàng (ưu tiên `default_address` + `pickup_address`) và khung giờ sớm nhất, rồi `POST v2.logistics.ship_order {order_sn, pickup: {address_id, pickup_time_id}}` (decisions #72) |
| POST | `/api/admin/orders/{id}/cancel` | `{reason: OUT_OF_STOCK \| CUSTOMER_REQUEST \| UNDELIVERABLE_AREA}` | Đơn `CANCELLED`; hub cộng lại tồn đã trừ (1 lần) và đẩy ra mọi sàn. Chỉ khi chưa giao cho vận chuyển (`UNPAID`, `ON_HOLD`, `READY_TO_SHIP`, `AWAITING_SHIPMENT`, `PROCESSED`, `AWAITING_COLLECTION`). TikTok (T-53.2): Cancel Order `{order_id, cancel_reason}` với `OUT_OF_STOCK` → `seller_cancel_out_of_stock`, `CUSTOMER_REQUEST` → `seller_cancel_buyer_request`, `UNDELIVERABLE_AREA` → `seller_cancel_unreachable_address` (**chưa đối chiếu** docv2, decisions #65). Shopee (T-53.3): `POST v2.order.cancel_order {order_sn, cancel_reason}`, mã lý do giữ nguyên; `OUT_OF_STOCK` kèm `item_list [{item_id, model_id}]` lấy từ `get_order_detail` |

Lỗi ProblemDetail có `code`: `404 order_not_found`; `409 order_action_not_allowed` (sai trạng thái / sai lý do); `503 channel_not_supported` (sàn chưa có `OrderStatusPusher`); `502 marketplace_rejected` (sàn từ chối hoặc lỗi, hub không đổi gì).

## Admin sản phẩm (`/api/admin/**`, US-08, T-08.1)

Cần header `Authorization: Basic` với `ADMIN_USERNAME`/`ADMIN_PASSWORD` (SRS Q-01), sai hoặc thiếu thì `401`. `401` có header `WWW-Authenticate: Basic`, trừ khi request gửi `X-Requested-With: XMLHttpRequest` (web admin luôn gửi để trình duyệt không bật hộp đăng nhập). Mọi đường khác vẫn mở. Ví dụ chạy tay: Postman `backend/http/OmniAI-admin-products.postman_collection.json`, REST Client `backend/http/admin-products.http` (hướng dẫn: `docs/testcases/US-08.md`).

| Method | Path | Request | Response | Ghi chú |
|---|---|---|---|---|
| GET | `/api/admin/products?q=&active=&page=&size=&sort=` | | `PageResponse<Product>` | **Gồm cả sản phẩm ẩn.** `q` tìm trong sku/tên (contains, không phân biệt hoa thường). `active` bỏ trống = tất cả. Mặc định size 20, sort `id`, tối đa 100/trang. Sort chỉ theo `id`, `name`, `createdAt`, field khác `400` |
| GET | `/api/admin/products/{id}` | | `Product` | Kể cả sản phẩm ẩn. Không có thì `404` |
| POST | `/api/admin/products` | `ProductRequest` | `201` + `Location`, `Product` | Trùng SKU thì `409`. `active` bỏ trống = `true` |
| PUT | `/api/admin/products/{id}` | `ProductRequest` | `Product` | Sửa toàn bộ. `sku` phải giữ nguyên, khác thì `400`. `active` bỏ trống = giữ nguyên |
| PATCH | `/api/admin/products/{id}/active` | `{active*}` | `Product` | Ẩn/hiện. **Không có DELETE** (G-07) |
| GET | `/api/admin/sales-channels` | | `[SalesChannel]` | `SalesChannel = {code, name, owned, active}`, kênh sở hữu trước. Form admin sinh ô giá theo danh sách này (V13) |

- `ProductRequest`: các field của `Product` trừ `id`, `updatedAt`. Bắt buộc: `sku, name, brand, category, skinTypes, ingredientsInci, sizeMl, paoMonths, prices, stock`.
- `prices`: object `{<mã kênh>: giá VND}`, vd. `{"WEB": 350000, "SHOPEE": 364000, "TIKTOK": 340000}` (thay `priceWeb/priceShopee/priceTiktok` từ V13, decisions #32). Phải có **mọi kênh đang active**; thiếu kênh hoặc mã kênh lạ thì `400` ở field `prices[<MÃ>]`, giá null/âm thì `400` ở `prices[<MÃ>]`. Mã kênh được viết hoa. Kênh không active không bắt buộc; kênh không gửi lên thì giữ giá cũ.
- Server chuẩn hóa trước khi kiểm: trim, Unicode NFC, `sku` viết hoa, `category`/`skinTypes`/`skinConcerns`/`usageTime` viết thường và bỏ trùng, INCI nối bằng `", "`, chuỗi rỗng thành `null`.
- Luật kiểm giống `tools/catalog/validate_catalog.py` (`catalog/CatalogVocabulary.java`): dạng SKU, bộ từ vựng ở [data-model.md](data-model.md), INCI ≥ 2 thành phần, giá/tồn kho ≥ 0, dung tích/PAO > 0, độ dài cột, tên/mô tả không có claim y khoa ("trị mụn", "đặc trị", "chữa"...).
- Lỗi dạng ProblemDetail (RFC 9457, `application/problem+json`): `{type, title, status, detail, instance, errors?}`. `400` sai dữ liệu có `errors: [{field, message}]`; `400` JSON hỏng hoặc sai kiểu; `404`; `409` trùng SKU.

## Đồng bộ khuyến mãi ra sàn (`/api/admin/sync/promotions`, US-52, T-52.1)

Nguồn: `sync/PromotionSyncService.java`, `PromotionSyncWorker.java`, `AdminPromotionSyncController.java`, `channel/tiktok/TiktokPromotionConnector.java`. Basic ADMIN. Admin tạo / sửa / bật / tắt / xoá khuyến mãi của kênh sàn (`PromotionChanged`) thì dòng `promotion_channel_sync` về PENDING; khuyến mãi tự hết hạn thì worker tự xếp lệnh tắt. Worker cùng nhịp `omniai.sync.*` với đồng bộ sản phẩm (thử lại 4 lần, backoff gấp đôi).

| Method | Path | Response | Ghi chú |
|---|---|---|---|
| GET | `/api/admin/sync/promotions?ids=1,2` | `[PromotionSyncView]` | 1..100 id; khuyến mãi kênh WEB không có dòng |
| POST | `/api/admin/sync/promotions/{id}/retry` | `PromotionSyncView` | Về PENDING, đếm lại từ 0; `404` nếu chưa có dòng |
| GET | `/api/admin/sync/promotions/channels` | `["TIKTOK"]` | Kênh có connector khuyến mãi |

`PromotionSyncView = {promotionId, channel, desired: LIVE|OFF, status: PENDING|SYNCED|FAILED|UNSUPPORTED, externalId, attempts, lastError, syncedAt, updatedAt}`. TikTok: flash sale → activity `FLASHSALE` / `VARIATION`, giá theo SKU (chỉ SKU đã lên TikTok, mã lấy từ dòng PRODUCT của `product_channel_sync`), tiêu đề `<tên ≤ 40> #<id>`; voucher → `UNSUPPORTED` (TikTok không có API tạo coupon). Shopee: `UNSUPPORTED` tới khi có T-52.2 (decisions #64).

## Đồng bộ sản phẩm ra sàn (`/api/admin/sync/**`, US-49, T-49.1)
Cần Basic ADMIN. Màn admin ở T-49.3.

| Method | Path | Response | Ghi chú |
|---|---|---|---|
| GET | `/api/admin/sync/channels` | `["SHOPEE", ...]` | Kênh có connector: `SHOPEE` (giá, tồn sau khi liên kết), `TIKTOK` (cần shop đã ủy quyền mới gửi). Màn admin sinh cột đồng bộ theo danh sách này (T-49.3) |
| GET | `/api/admin/sync/products/by-ids?ids=1,2,3` | `[SyncView]` | 1–100 id, cho 1 trang bảng sản phẩm. Sản phẩm/kênh chưa từng xếp hàng thì không có dòng |
| GET | `/api/admin/sync/reviews/by-ids?ids=1,2,3` | `[ReviewView]` | US-54, T-54.3: trạng thái duyệt trên sàn, 1–100 id, tối đa 1 dòng / kênh. Sàn chưa báo gì thì không có dòng |
| GET | `/api/admin/sync/products?status=&channel=&page=&size=` | `PageResponse<SyncView>` | Lọc `PENDING | SYNCED | FAILED` (không phân biệt hoa thường), mới cập nhật trước. `size` 1–100. Sai thì `400` |
| POST | `/api/admin/sync/products/{productId}/{channel}/retry` | `SyncView` | Về `PENDING`, `attempts = 0`, gửi ở lượt quét kế. Chưa có dòng thì `404` |
| POST | `/api/admin/sync/products/resync?channel=SHOPEE` | `{queued}` | Xếp lại mọi sản phẩm của kênh (kể cả nội dung không đổi). Kênh không có connector hoặc tạm ngừng thì `400` |

- `SyncView = {productId, channel, aspect: PRODUCT|PRICE|STOCK, status, attempts, lastError?, externalId?, syncedAt?, nextAttemptAt, updatedAt}`. `externalId` = mã sản phẩm phía sàn sau lần tạo đầu. `attempts` = số lần đã gửi cho bản đang chờ (SYNCED: số lần của lượt thành công).
- `POST /api/admin/sync/products/{productId}/{channel}/link` body `{externalId}` (1–64 ký tự) → `[SyncView]` của sản phẩm trên kênh đó: liên kết với mã sản phẩm đã có trên sàn rồi xếp gửi giá, tồn (US-50). Kênh không có connector, sản phẩm không bán ở kênh: `400`. `.../retry` nhận thêm `?aspect=PRODUCT|PRICE|STOCK` (mặc định PRODUCT). `by-ids` trả tối đa 3 dòng / kênh.
- `ReviewView = {productId, channel, status: REVIEWING|APPROVED|REJECTED|BANNED, channelStatus, reasons: [{position?, reason?, suggestion?}], channelUpdatedAt, updatedAt}`. `channelStatus` là giá trị gốc của sàn (TikTok `audit.status` hoặc `status` khi sàn khoá; Shopee `item_status`). Lý do chỉ có khi REJECTED/BANNED, tối đa 20, mỗi chuỗi ≤ 1.000 ký tự.
- Hợp đồng cho connector (`sync/ProductChannelConnector`): `aspects()`, `ready()`, `pushPrice(ProductSnapshot, externalId)`, `pushStock(...)` (US-50); `push(ProductSnapshot, externalId)` tạo khi `externalId == null`, sửa khi có, trả mã phía sàn; ném `SyncException(retryable=false)` khi thử lại vô ích. `ProductSnapshot = {productId, channel, sku, name, brand, category, description, ingredientsInci, sizeMl, imageKeys[], imageUrls[], price (của kênh), stock, active}`.

## Đơn hàng (`/api/orders`, T-09.3, SRS UC-06)
Cần đăng nhập người mua: `Authorization: Bearer <JWT>` (cùng chuỗi filter với `/api/me`, decisions #40). Thiếu/sai/hết hạn token, Basic admin, hoặc token của khách đã bị xoá → `401`. Đơn gắn `customer_id` = `sub` của token (SRS G-04). Nguồn: `order/OrderController.java`, `OrderService.java`.

| Method | Path | Body | Trả về | Ghi chú |
|---|---|---|---|---|
| POST | `/api/orders` | `{items: [{productId*, quantity*}]}` | `201` + `Location`, `OrderView` | Tạo đơn **DEMO** trên kênh WEB: không thanh toán, không giao, **không trừ tồn kho** (G-04). 1–20 dòng, `quantity` 1–10; dòng trùng `productId` được gộp (tổng vẫn <= 10). Sản phẩm không có / đang ẩn → `400` ở `items[i].productId`; hết hàng / không đủ hàng / tổng > 10 → `400` ở `items[i].quantity` |
| GET | `/api/orders/{id}` | | `OrderView` | Chỉ chủ đơn xem được. Không có, của khách khác, hoặc đơn S2 không gắn khách → `404` (không lộ đơn có tồn tại) |
| GET | `/api/me/orders?limit=` | | `OrderHistoryView` | T-23.1: đơn của khách ở **mọi kênh đã liên kết**, mới nhất trước. `limit` 1–50 (mặc định 10), sai → `400 errors[limit]`. Khách đã bị xoá → `401` |
| GET | `/api/internal/customers/{customerId}/orders?limit=` | | `OrderHistoryView` | T-23.1, cho tool `get_orders_all_channels` (T-23.2). Header `X-Internal-Token`; `customerId` = `ChatRequest.customer_id`. Khách không có → `404` |

- `OrderHistoryView` (T-23.1): `orders: OrderView[]` (mới nhất trước), `linkedChannels: string[]` (các kênh khách đang có danh tính, A→Z, ví dụ `["SHOPEE", "WEB"]`), `hasMore` (còn đơn cũ hơn ngoài `limit`). Đơn WEB lấy theo `customer_id`; đơn sàn chỉ hiện khi danh tính sàn của người mua (`channel_code`, `buyer_external_id`) **đang** gắn với khách: chưa liên kết hoặc đã gỡ thì không hiện (decisions #52).
- `OrderView`: `id, status ("DEMO"), channel ("WEB"), externalOrderId (mã đơn sàn, web = null; T-23.1), items[{productId, sku, name, unitPrice, quantity, lineTotal}], total, createdAt, notice` (`notice` = "Đơn thử nghiệm: không thanh toán, không giao hàng."). `unitPrice`, `name`, `sku` là bản chụp lúc đặt.
- Lỗi theo ProblemDetail như API sản phẩm: `400` có `errors[{field, message}]` (field dạng `items[0].quantity`), JSON hỏng `400`, `404`.

## Khuyến mãi (`/api/promotions`, `/api/admin/promotions`, US-33, T-33.1, SRS UC-21)
Mỗi khuyến mãi thuộc 1 kênh. **VOUCHER**: mã + giảm số tiền cố định cho đơn từ `minOrderAmount`, áp cả shop trên kênh. **FLASH_SALE**: giá sale riêng từng SKU, không có mã. Mốc giờ trả dạng `+07:00`; request nhận ISO có offset hoặc không offset (hiểu là giờ `Asia/Ho_Chi_Minh`). `status` tính lúc đọc: `SCHEDULED`, `ACTIVE` (`startsAt ≤ now < endsAt`), `EXPIRED`, `DISABLED` (decisions #53). Nguồn: `promotion/*`.

| Method | Path | Body | Trả về | Ghi chú |
|---|---|---|---|---|
| GET | `/api/promotions?channel=*&sku=&upcomingDays=` | | `PromotionView[]` | **Công khai** (store, tool `get_promotions` US-34). Đang chạy + bắt đầu trong `upcomingDays` ngày (0–30, mặc định 0). **Hết hạn, đã tắt thì không trả.** `sku`: chỉ flash sale có SKU đó (`items` lọc còn SKU đó) cùng voucher của kênh. Bỏ dòng của sản phẩm ẩn. Kênh lạ, SKU không bán, `upcomingDays` sai → `400`; kênh tạm ngừng → `[]` |
| GET | `/api/admin/promotions?channel=&status=&page=&size=` | | `PageResponse<PromotionView>` | Admin (Basic). Gồm cả hết hạn, đã tắt. Mặc định sort `startsAt` giảm dần |
| GET | `/api/admin/promotions/{id}` | | `PromotionView` | Không có → `404` |
| POST | `/api/admin/promotions` | `PromotionRequest` | `201` + `Location`, `PromotionView` | `endsAt` phải ở tương lai. Trùng `voucherCode` trong kênh → `409` |
| PUT | `/api/admin/promotions/{id}` | `PromotionRequest` | `PromotionView` | Sửa toàn bộ, kể cả khuyến mãi đã hết hạn (gia hạn) |
| PATCH | `/api/admin/promotions/{id}/enabled` | `{enabled*}` | `PromotionView` | Tắt / bật lại. Bật lại flash sale vẫn kiểm chồng thời gian |
| DELETE | `/api/admin/promotions/{id}` | | `204` | Xoá cứng |
| GET | `/api/admin/products/{id}/ratings?channel=&page=&size=` | | `{summary: [{channel, count, average}], ratings: PageResponse<{id, channel, rating, content, buyerName, externalOrderId, channelCreatedAt}>}` | US-55, T-55.3: đánh giá của khách trên sàn, mới nhất trước (`page` mặc định 0, `size` 20, tối đa 100). `summary` luôn tính trên mọi kênh, `average` làm tròn 2 chữ số. `channel` không phân biệt hoa thường, kênh lạ → `400`; sai `page`/`size` → `400`; không có sản phẩm → `404`. `buyerName` đã che (`L***`) |
| GET | `/api/admin/products/{id}/price-history?channel=&page=&size=` | | `PageResponse<{channel, oldPrice, newPrice, changedAt}>` | Lịch sử giá niêm yết, mới nhất trước (mặc định 50/trang). `oldPrice` null = giá đầu (mốc V23 hoặc lúc tạo). Sản phẩm không có → `404`, kênh lạ → `400` |

- `PromotionRequest`: `channel*, type* (VOUCHER|FLASH_SALE), name*, startsAt*, endsAt*, enabled (mặc định true)`; VOUCHER thêm `voucherCode*` (3–20 chữ/số, tự viết hoa), `discountAmount*` (> 0), `minOrderAmount` (mặc định 0), không có `items`; FLASH_SALE thêm `items*: [{sku, salePrice}]` (1–200 dòng, SKU đang bán, không lặp, `0 < salePrice <` giá niêm yết ở kênh) và không có 3 trường của voucher. Một SKU không được nằm trong 2 flash sale đang bật cùng kênh mà giao thời gian (`400` ở `items[i].sku`, nói rõ khuyến mãi nào).
- `PromotionView`: `id, channel, type, name, voucherCode, discountAmount, minOrderAmount, startsAt, endsAt, status, enabled, items[{productId, sku, name, listPrice, salePrice, discountPercent}]`. `listPrice` = giá niêm yết **hiện tại** ở kênh; `discountPercent` = % giảm làm tròn xuống, không âm (UC-17 so ngưỡng 10%). Voucher: `items = []`.
- Lỗi theo ProblemDetail như API sản phẩm (`errors[{field, message}]`, field dạng `items[0].salePrice`).
- Sự kiện `promotion.PromotionChanged(promotionId, channelCode, deleted)` phát khi tạo, sửa, bật/tắt, xoá (cho US-52). Tự hết hạn thì không có sự kiện.

## Hội thoại (`/api/conversations`, US-11, T-11.2)

Cần Basic ADMIN giống `/api/admin/**` (hội thoại là dữ liệu cá nhân, decisions #31); thiếu/sai thì `401`. Dữ liệu do `MessageRouter` ghi cho mọi kênh. Màn admin xem hội thoại ở US-14 (S3).

| Method | Path | Request | Response | Ghi chú |
|---|---|---|---|---|
| GET | `/api/conversations?channel=&from=&to=&hasViolation=&handoff=&page=&size=` | | `PageResponse<ConversationView>` | Mới nhất trước (`lastMessageAt` giảm dần). Bộ lọc kết hợp AND (T-14.2). `channel` không phân biệt hoa thường (`web`, `SHOPEE`), bỏ trống = mọi kênh, kênh lạ `400`. `from`/`to`: ngày `yyyy-MM-dd` **giờ VN**, gồm cả 2 mốc, lấy hội thoại có hoạt động trong khoảng (`startedAt` < hết ngày `to`, `lastMessageAt` ≥ đầu ngày `from`); sai định dạng hoặc `from > to` thì `400`. `hasViolation=true`: có ≥ 1 câu OUT bị chặn hoặc có luật vi phạm (trong khoảng ngày nếu có). `handoff=true`: có ≥ 1 câu OUT `handoff`. `size` mặc định 20, 1–100, ngoài khoảng hoặc `page` < 0 thì `400`. Không nhận `sort` |
| GET | `/api/conversations/{id}/messages?page=&size=` | | `PageResponse<MessageView>` | Theo thời gian tăng dần. `size` mặc định 50, tối đa 100. Không có hội thoại thì `404` |
| GET | `/api/conversations/queue?page=&size=` | | `PageResponse<ConversationView>` | Hàng chờ nhân viên (US-35, T-35.1): `handoffStatus` WAITING hoặc ASSIGNED, `handoffAt` tăng dần (chờ lâu nhất trước) |
| POST | `/api/conversations/{id}/claim` | | `ConversationView` | Admin (tên đăng nhập Basic) nhận hội thoại → ASSIGNED; đang NONE thì `handoffReason = ADMIN`. Chính admin đó nhận lại: không đổi. Admin khác đã nhận: `409 {error: assigned_to_other, assignedTo}`. Không có: `404 {error: not_found}` |
| POST | `/api/conversations/{id}/release` | | `ConversationView` | Trả cho bot → NONE, xoá người nhận; tin khách sau đó lại đi AI Brain |
| POST | `/api/conversations/{id}/reply` | `{text*}` (1–2000 ký tự) | `MessageView` (`author = AGENT`) | T-35.2: chưa nhận thì tự nhận (người khác đã nhận → 409). Câu qua `PolicyEngine` của kênh như câu bot: bị **chặn** cả câu → `422 {error: policy_blocked, violations[]}`, không gửi; bị che/thay thì gửi bản đã sửa. Gửi bằng `ChannelSender`: SHOPEE `send_message` tới `channelUserId`; TIKTOK Send Message vào `shopId` + `tiktokConversationId` lấy từ metadata đã lưu; WEB đẩy frame tới mọi tab đang mở của hội thoại. Kênh lỗi hoặc khách web không còn mở chat: `502 {error: not_delivered}`, không lưu. Text rỗng/quá dài: `400 {error: invalid_request}` |

- `ConversationView = {id, channel, conversationId, channelUserId, customerId?, startedAt, lastMessageAt, messageCount, flaggedCount, handoffCount, lastText?, handoffStatus, handoffReason?, handoffAt?, assignedTo?}`. `handoffStatus`: `NONE` (bot trả lời) / `WAITING` (chờ nhân viên, bot im) / `ASSIGNED` (admin đã nhận); `handoffReason`: `BRAIN_ERROR`, `CUSTOMER_REQUEST`, `DELIVERY_FAILED`, `ADMIN` (US-35). `flaggedCount` = số câu OUT bị chặn hoặc có vi phạm, `handoffCount` = số câu OUT chuyển nhân viên, `lastText` = tin cuối (IN hoặc OUT); 3 trường này tính bằng 1 câu SQL cho cả trang. `conversationId` = `CanonicalMessage.conversationId` (id phía kênh), `id` là id trong hub dùng cho `/messages`. `messageCount` đếm cả IN lẫn OUT.
- `MessageView = {id, direction: IN|OUT, messageId, text, rawText?, violations[], blocked, handoff, deliveryStatus?, deliveryAttempts, createdAt, author, agentName?}`. `author`: `BOT` (AI Brain, câu cố định của hub) hoặc `AGENT` (admin trả lời thay bot, `agentName` = tên đăng nhập; `rawText` = câu admin gõ trước luật kênh). `deliveryStatus` chỉ có ở câu OUT của kênh gửi async (TikTok): `RETRYING` đang thử lại, `SENT` sàn đã nhận, `FAILED` không gửi được (kèm `handoff=true`); null với kênh đồng bộ (T-25.4). IN: `text` là tin khách, `rawText` null. OUT: `text` = `finalText` (khách nhận), `rawText` = câu AI gốc, `violations[]` = `PolicyViolation`. `messageId` của OUT là id tin khách mà nó trả lời.
- Lỗi `400`/`404` trả theo xử lý lỗi mặc định của Spring (`ResponseStatusException`), chưa phải ProblemDetail như admin sản phẩm.

## Kênh TikTok Shop (US-25)

Hub nói chuyện với sàn theo **đúng hợp đồng TikTok Shop** (snake_case, envelope `{code, message, request_id, data}`, ký HMAC-SHA256). API simulator đã code, DTO và mã lỗi: [../channel-api/tiktok.md](../channel-api/tiktok.md), [../channel-api/tiktok-dto.md](../channel-api/tiktok-dto.md). Endpoint của hub:

| Method | Path | Request | Response | Ghi chú |
|---|---|---|---|---|
| POST | `/api/channels/tiktok/webhook` | Body thô `{type, tts_notification_id, shop_id, timestamp, data}`, header `Authorization` = hex(HMAC-SHA256(app_secret, app_key + body)) | `200 {code:0, message:"success"}` | Sai/thiếu chữ ký, timestamp lệch > 5 phút: `401 {error}`. Body hỏng: `400`. Hàng đợi đầy: `503` (sàn gửi lại). Trùng `tts_notification_id`: vẫn 200, không xử lý lại. Brain và gửi tin chạy sau khi đã trả 200 |
| GET | `/api/channels/tiktok/oauth/callback?code&state` | | `{shops:[CredentialView]}` | Sàn redirect về sau khi seller đồng ý. `state` sai/hết hạn (10 phút)/đã dùng: `400 invalid_state`. Sàn lỗi: `502` |
| GET | `/api/admin/channels/tiktok/authorize` | Basic | `{authorizeUrl, stateExpiresAt}` | Mở `authorizeUrl` bằng trình duyệt để ủy quyền |
| GET | `/api/admin/channels/tiktok/credentials` | Basic | `[CredentialView]` | `CredentialView = {shopId, shopName, status, accessExpiresAt, refreshExpiresAt, scopes}`, **không** trả token |

Simulator Products (US-50, scope `seller.product.write` / `.basic`, đi qua cổng ký như CS): `POST /product/202309/images/upload` (multipart `data` + `use_case`, ký không gồm body, không cần `shop_cipher`) → `{uri, url, height, width, use_case}`; `POST /product/202309/products` và `PUT /product/202509/products/{id}` → `{product_id, skus[{id, seller_sku}], warnings}`; `POST /product/202309/products/{id}/prices/update`, `/inventory/update`; `POST /product/202309/products/activate|deactivate`; `GET /product/202309/products/{id}` (có `audit{status}` AUDITING/APPROVED/FAILED và `audit_failed_reasons[{listing_platform, position: title|description, reasons[], suggestions[]}]`, T-54.2). Tạo/sửa sản phẩm thì `audit.status = AUDITING`; sau `sim.audit.delay` simulator kiểm tiêu đề và mô tả (bỏ thẻ HTML) theo `shared/policies/common.yaml` + `tiktok.yaml` (link, SĐT, kênh khác, từ ngữ y khoa), rồi bắn webhook type 35 `PRODUCT_AUDIT_STATUS_CHANGE {product_id, status, update_time}`. FAILED thì `status` sản phẩm thành `FAILED` (không đặt đơn được); sửa lại sạch thì APPROVED và bán lại. Kiểm: `category_id` trong `sim.products.categories` (`12052023`), ảnh phải đã upload (`12052300`, thiếu `12052028`), giá VND nguyên dương (`12052073`, tiền tệ khác `12052084`), đúng 1 kho `sim.products.warehouse-id` (`12052097`), tồn 0–99.999 (`12052055`), `package_weight` > 0 (`12019011`), sản phẩm/SKU không có (`12052260`/`12052032`/`12052556`). `idempotency_key` trùng thì trả lại sản phẩm cũ.

Simulator Orders (US-51, T-51.2, scope `seller.order.info`, qua cổng ký): `POST /order/202309/orders/search?page_size=1..100&page_token=` body `{order_status?, create_time_ge?, create_time_lt?, update_time_ge?, update_time_lt?, buyer_user_id?}` → `{orders[], next_page_token, total_count}` (mới trước); `GET /order/202507/orders?ids=a,b` (1..50 id, id không có thì bỏ qua; thiếu → `36009004`) → `{orders[]}`. Đơn: `id, status, user_id, buyer_message, buyer_email, create_time, paid_time, update_time, payment{currency, sub_total, shipping_fee, seller_discount, platform_discount, total_amount, original_total_product_price}, recipient_address{name, phone_number (đã che), full_address, region_code}` (không có khi UNPAID/ON_HOLD), `line_items[]{id, sku_id, product_id, product_name, sku_name, seller_sku, original_price, sale_price, currency, display_status}`: **mỗi đơn vị hàng 1 line item**, không có `quantity`. Webhook ORDER_STATUS_CHANGE (`type` 1) mỗi khi đơn tạo hoặc đổi trạng thái: `data {order_id, order_status, is_on_hold_order, update_time}` (**chưa đối chiếu** docv2 Event).

Hub nhận webhook `type` 1 ở cùng `/api/channels/tiktok/webhook` (trả 200 rồi xử lý nền), gọi Get Order Detail rồi lưu đơn qua `order.MarketplaceOrderService` (T-51.3): 1 đơn mỗi (kênh, mã đơn), line item gộp theo `seller_sku` (= SKU hub), dữ liệu có `update_time` cũ hơn lần ghi trước bị bỏ qua. Hub đăng ký thêm `ORDER_STATUS_CHANGE` khi seller ủy quyền.

Simulator Promotion (US-52, T-52.3, qua cổng ký; Get/Search cần `seller.promotion.info`, còn lại `seller.promotion.write`): `POST /promotion/202309/activities` `{title*, activity_type* FLASHSALE|FIXED_PRICE|DIRECT_DISCOUNT, product_level PRODUCT|VARIATION, duration_type, begin_time*, end_time*}` → `{activity_id, title, status, create_time, update_time}`; `PUT /promotion/202309/activities/{id}` (sửa tên, thời gian; activity đang chạy không đổi được giờ bắt đầu); `PUT .../{id}/products` `{products[{id, quantity_limit, quantity_per_user, skus[{id, activity_price_amount}]}]}` → `{activity_id, title, status, update_time, total_count}`; `DELETE .../{id}/products` `{product_ids?, sku_ids?}`; `POST .../{id}/deactivate`; `GET .../{id}` (`products` phẳng theo SKU); `POST /promotion/202309/activities/search` `{status?, activity_title?, page_size?, page_token?}`. Trạng thái `NOT_START|ONGOING|EXPIRED|DEACTIVATED` tính theo giờ. Mã lỗi docv2: `17029002` tiêu đề > 50, `17029003` trống, `17029004` trùng, `17029005` bắt đầu trước hiện tại, `17029009` không có, `17029010` đã tắt, `17029012` đã hết hạn, `17029016` SKU sai, `17029017` sản phẩm không thuộc shop, `17029022` SKU đang ở activity khác giao thời gian, `17029023` gỡ SKU không có, `17029033` `products` rỗng, `17029034` giá ≥ giá SKU hoặc ≤ 0.

Simulator xử lý đơn (US-53, T-53.2, qua cổng ký): Get Order Detail có thêm `packages[{id}]` (1 package / đơn), `rts_time`, `cancellation_initiator`, `cancel_reason`. `POST /fulfillment/202309/packages/{package_id}/ship` `{handover_method?}` (scope `seller.fulfillment.basic`, docv2): đơn `AWAITING_SHIPMENT` → `AWAITING_COLLECTION`, ghi `rts_time`, bắn webhook; package không có → `11001002`, đơn không ở `AWAITING_SHIPMENT` → `11006013`. `POST /return_refund/202309/cancellations` `{order_id, cancel_reason: seller_cancel_out_of_stock|seller_cancel_buyer_request|seller_cancel_unreachable_address}` (scope `seller.return_refund.basic`; path, body, scope, mã lý do **chưa đối chiếu**) → `{cancel_id, cancel_status: CANCELLATION_REQUEST_COMPLETE}`: huỷ ngay đơn `UNPAID|ON_HOLD|AWAITING_SHIPMENT|AWAITING_COLLECTION`, trả hàng về tồn, bắn webhook; sai → `36009004`.

Simulator (cổng 8090) có thêm API điều khiển `/sim/*` (không có trên sàn thật, JSON snake_case): `POST /sim/buyer/messages {buyer_user_id*, nickname?, text*, wait_ms?}` → `{conversation_id, message_id, tts_notification_id, new_conversation, reply?, reply_latency_ms?}`; `GET|POST /sim/faults` (`api_latency_ms, webhook_delay_ms, webhook_duplicate` (cách bật cũ: true = 1 bản trùng)`, webhook_duplicates` (0..5 bản gửi thêm, song song, T-29.2)`, webhook_reorder_ms` (mỗi bản chờ thêm ngẫu nhiên 0..n ms)`, sensitive_words[], revoked_scopes[], block_sending`; giá trị đầu và sau `/sim/reset` lấy từ `sim.faults.*`); `POST /sim/products/{product_id}/audit {status*: FAILED|APPROVED, reasons?[]}`; `POST /sim/reviews {product_id*, rating* 1..5, content? ≤ 2000, order_id?, sku_id?, buyer_nickname?}` → review (T-55.2: tạo đánh giá thay buyer; có `order_id` thì đơn phải có sản phẩm đó, SKU và tên buyer lấy từ đơn; sai → 400), `GET /sim/reviews` (mọi đánh giá, mới trước); `GET /product/202309/reviews?product_id*&page_size (1..50, mặc định 20)&page_token` → `{reviews[{review_id, product_id, sku_id, order_id, rating, content, buyer_nickname, create_time}], next_page_token, total_count}`: **không phải API TikTok** (TikTok không cho seller đọc đánh giá), đi qua cổng ký, scope `seller.product.basic`, mới trước, `next_page_token` rỗng khi hết; sai `page_size`/`page_token` `36009004`, sản phẩm không có `12052260` (T-54.2: ép kết quả duyệt, bắn webhook ngay; status khác → 400, không có sản phẩm → 404); `POST /sim/tokens/expire?kind=access|refresh`; `GET /sim/deliveries`; `GET /sim/products` (sản phẩm hub đã đẩy, US-50); `POST /sim/orders {buyer_user_id*, items*[{seller_sku, quantity 1..20}], buyer_message?, status? UNPAID|AWAITING_SHIPMENT}` → đơn (T-51.2: giữ hàng = trừ tồn SKU, giá = giá SKU trên sàn; SKU chưa có/đang ẩn/không đủ tồn → `400 {error: invalid_request, message}`); `POST /sim/orders/{id}/status {status*}` (đổi trạng thái, bắn webhook; `CANCELLED` trả hàng về tồn; đơn đã CANCELLED/COMPLETED → 400); `GET /sim/orders`; `GET /sim/promotions` (khuyến mãi hub đã tạo, T-52.3); `POST /sim/reset` (xoá cả sản phẩm, đơn, khuyến mãi và log API của `/ui`). Trang `/ui` có tab **Đơn hàng** (T-51.5): chọn SKU đang bán, số lượng, buyer, trạng thái đầu → đặt đơn; bảng đơn kèm đổi trạng thái. Trang kiểm tra trực quan `GET /ui/index.html` (`/` và `/ui` chuyển hướng tới đây) đọc thêm: `GET /sim/ui/overview` (shop, token đã che, webhook đã đăng ký, bộ đếm), `GET /sim/ui/conversations` (mọi hội thoại kèm toàn bộ tin, cũ → mới), `GET /sim/ui/api-calls?after=<id>` (≤ 500 request hub gọi vào API mở và API token, kể cả bị cổng chặn: method, path, query đã che `app_secret`, HTTP, `code`, body ≤ 16 KB), `POST /sim/ui/api-calls/clear`, `GET /sim/ui/images?uri=` (byte ảnh hub đã upload, 404 nếu không có).

Simulator Shopee là app riêng ở **cổng 8091** (`simulators/shopee`, decisions #44), hub gọi qua `SHOPEE_SIM_URL`. JSON snake_case. API Shopee có ký (`partner_id, timestamp, access_token, shop_id, sign` trên query):

| Method | Path | Request | Response | Ghi chú |
|---|---|---|---|---|
| POST | `/api/v2/product/update_price` | body Shopee `price_list` + query chữ ký | `{error, message, request_id, warning, response}` | Nhận giá (T-50.3). Sai chữ ký thì `error=error_sign`, số cũ giữ nguyên. |
| POST | `/api/v2/product/update_stock` | body Shopee `stock_list` + query chữ ký | như trên | Nhận tồn kho (T-50.3). |
| GET | `/api/v2/order/get_order_detail` | query `order_sn_list`, `response_optional_fields` + chữ ký | `{response.order_list[]}` | Chi tiết đơn simulator đã phát. Hub gọi khi nhận push code 3 (`ShopeeOrderConnector`, T-51.3) với `response_optional_fields=buyer_user_id,item_list,total_amount`; SKU hub = `model_sku`, không có thì `item_sku`. US-26: xin `buyer_user_id,recipient_address` thì có `buyer_user_id`, `recipient_address.phone` (che, lộ 3 số cuối, vd. `*******456`), `buyer_username` khi xin. |
| POST | `/api/v2/sellerchat/send_message` | `{to_id, message_type, content}` + chữ ký | `{response.message_id, conversation_id, content}` | Hub trả lời khách (`ShopeeChatClient`, T-21.6). Bản giả lập, xem [shopee.md](../channel-api/shopee.md). |
| GET | `/api/v2/sellerchat/get_message` | query `conversation_id` + chữ ký | `{response.messages[]}` | Đọc tin trong một hội thoại. |
| GET | `/api/v2/sellerchat/get_conversation_list` | query chữ ký | `{response.conversations[]}` | Danh sách hội thoại của shop. |
| GET | `/api/v2/logistics/get_shipping_parameter` | query `order_sn` + chữ ký | `{response.info_needed, response.pickup.address_list[]}` | T-53.3. Chỉ đơn `READY_TO_SHIP` (khác → `logistics.order_status_error`). 1 địa chỉ lấy hàng `200001`, khung giờ 3 ngày tới (`pickup_time_id`). Chưa đối chiếu |
| POST | `/api/v2/logistics/ship_order` | `{order_sn, pickup: {address_id, pickup_time_id}}` + chữ ký | `{error: "", response: {}}` | T-53.3. Đơn → `PROCESSED`, đẩy push code 3. Chỉ hỗ trợ pickup; sai địa chỉ / khung giờ / kiểu giao → lỗi `logistics.*`. Chưa đối chiếu |
| POST | `/api/v2/order/cancel_order` | `{order_sn, cancel_reason, item_list?}` + chữ ký | `{response.update_time}` | T-53.3. Lý do `OUT_OF_STOCK` (bắt buộc `item_list` của đơn), `CUSTOMER_REQUEST`, `UNDELIVERABLE_AREA`, `COD_NOT_SUPPORTED`; chỉ `UNPAID`, `READY_TO_SHIP`, `PROCESSED`. Đơn → `CANCELLED` (`cancel_by = seller`), đẩy push code 3 |
| GET | `/api/v2/product/get_comment` | query `item_id`, `cursor` (rỗng = trang đầu), `page_size` (1–100, mặc định 50) + chữ ký | `{response: {more, next_cursor, item_comment_list[{comment_id, comment, rating_star, buyer_username, order_sn, item_id, model_id, create_time}]}}` | T-55.1. Mới nhất trước; hub đọc chủ động (`ShopeeRatingSource`). Field theo bản đề xuất, chưa đối chiếu |
| POST | `/api/simulator/shopee/comments` | `{item_id*, rating_star* (1–5), comment?, order_sn?, buyer_username?, model_id?}` | `{comment_id, item_id, order_sn, buyer_username, rating_star, create_time}` | Không có trên Shopee (T-55.1). Có `order_sn` thì đơn phải có thật và chứa `item_id`. `GET /sim/ui/comments`: 50 đánh giá mới nhất |
| GET | `/api/simulator/shopee/items/{itemId}` | | `{item_id, original_price, stock}` | Không có trên Shopee. Đọc `tbl_shopee_price_list` và `tbl_shopee_seller_stock` (model 0, kho mặc định). |
| POST | `/api/simulator/shopee/orders` | `{item_id, item_sku, item_name, quantity, price, status?, cod?, message_to_seller?, days_to_ship?, deliver?, buyer_user_id?, buyer_username?, recipient_name?, recipient_phone?}` | `{order_sn, callback_url, authorization, raw_body, body, delivered_by_simulator}` | Phát đơn: body là push code 3, `authorization` là chữ ký push (T-51.1). `deliver: true` thì simulator tự POST push tới hub. |
| GET, POST | `/sim/faults` | `{push_delay_ms?, push_duplicates?, push_reorder_ms?}` (null giữ nguyên) | cùng dạng | Không có trên Shopee (T-29.2). Push gửi thêm `push_duplicates` bản (0..5, song song, log ghi `duplicate`), mỗi bản chờ `push_delay_ms` + ngẫu nhiên 0..`push_reorder_ms`. Giá trị đầu và sau `/sim/reset` lấy từ `sim.faults.*`. |
| POST | `/api/simulator/shopee/webchat` | `{from_id, from_user_name, message_type?, text \| item_id \| order_sn, deliver?, wait_ms?}` | `{message_id, conversation_id, callback_url, authorization, raw_body, body, delivered_by_simulator, reply?, reply_latency_ms?}` | Phát tin khách. `body` là webchat_push code 10. Mặc định không gửi hub; `deliver: true` thì simulator gửi, thử lại 3 lần. `wait_ms` (≤ 30000, cần `deliver`, T-21.6): chờ tin đầu tiên shop gửi sau tin này, `reply` dạng tin của get_message (null nếu hết giờ) |

Trang kiểm tra trực quan `GET /ui/index.html` (`/` và `/ui` chuyển hướng tới đây) đọc: `GET /sim/ui/overview` (shop, khóa đã che, callback URL, bộ đếm), `GET /sim/ui/items` (item kèm giá/tồn model 0, số model), `GET /sim/ui/orders` (≤ 200 đơn, mới trước, kèm dòng hàng đầu), `GET /sim/ui/conversations` (≤ 100 hội thoại, mỗi tin có `from_shop` và `content` đã mở JSON), `GET /sim/ui/pushes` (log push: code, ref, các lần gửi, `final_text`), `GET /sim/ui/api-calls?after=<id>` (≤ 500 request hub gọi vào `/api/v2/*`, query che `access_token`, `error` của envelope, body ≤ 16 KB), `POST /sim/ui/api-calls/clear`, `POST /sim/reset` (xóa mọi bảng `tbl_shopee_*`, log push, log API).

Đối chiếu tài liệu: [shopee.md](../channel-api/shopee.md). Hub nhận push tại `POST /api/channels/shopee/push` (push code 3 = đơn đổi trạng thái → lưu đơn, T-51.3; code 10 = chat; chữ ký `callbackUrl|body`; 200 `{error:""}`, sai chữ ký 401 `error_sign`, quá hạn 401 `stale_timestamp`; tin chat vào hàng đợi, trả 200 ngay, hàng đợi đầy 503 `busy`; push khác xử lý lỗi 500 `process_failed`, T-21.6), áp luật Shopee rồi trả lời qua `send_message` của simulator. Chat seller là bản giả lập vì trang Open Platform không cấp quyền đọc. Chưa có: tài khoản thật (US-13, S3), API đồng bộ hub ↔ kênh (trụ E, từ S3, xem [backend.md](backend.md)).

## Kiểu dữ liệu chung (`com.omniai.common`, `web/src/shared/types.ts`)

- `ChannelType`: `WEB` (owned = kênh shop sở hữu, được gửi link/so sánh kênh) | `SHOPEE, TIKTOK` (sàn, chạy bằng simulator). Telegram và Messenger đã bỏ ngày 11/11 (decisions #22).
- `CanonicalMessage(messageId, channel, channelUserId, customerId?, conversationId, text, receivedAt, metadata)`. JSON Schema trong `shared/schemas/canonical-message.schema.json`. Hiện `conversationId` = `<kênh thường>:<userId>`, `customerId` luôn null (chưa liên kết danh tính).
- `BotReply(messageId, channel, rawText, finalText, violations[], blocked, handoff, products[])`:
  - `products[]` (T-43.3): `ProductCard` (như `GET /api/products`) của các dòng gợi ý "N. Hãng — Tên — giá" trong câu, đúng thứ tự, tối đa 5. Chỉ kênh **WEB** và chỉ khi câu không bị chặn; SHOPEE/TIKTOK/simulator sàn luôn `[]`. Backend tra 1 câu theo SKU AI Brain gửi (`ProductSuggestions`), SKU ẩn/không có thì bỏ. Chat widget dùng danh sách này thay cho việc tải cả catalog.
  - `rawText`: câu AI nói. `finalText`: câu khách nhận sau policy.
  - `violations[]`: `PolicyViolation(ruleId, action: BLOCK|REDACT|REPLACE, matched)`.
  - `blocked`: cả câu bị thay bằng `fallback_message`. `handoff`: cần nhân viên.
- `Product`: `id, sku, name, brand, category, skinTypes (csv), skinConcerns (csv)?, usageTime ("am"|"pm"|"am,pm")?, description?, ingredientsInci (csv), sizeMl, paoMonths, prices ({<mã kênh>: VND}), stock, active, barcode?, sourceUrl?, imageKey?, imageSourceUrl?, imageLicenseNote?, imageUrl?, updatedAt` (V9, T-47.1). `imageUrl` không lưu DB: backend ghép `<SUPABASE_URL>/storage/v1/object/public/<SUPABASE_BUCKET>/<imageKey>` (`catalog/ProductImages.java`), `null` khi chưa có ảnh hoặc chưa cấu hình `SUPABASE_URL`. `ProductRequest` **không** có các trường nguồn/ảnh: admin tạo thì để trống, sửa thì giữ nguyên. Nơi hiển thị ảnh phải ghi nguồn Open Beauty Facts (ODbL, CC BY-SA 3.0). Dấu `?` = có thể null. Bộ giá trị hợp lệ xem [data-model.md](data-model.md). Kiểu TS: `web/src/shared/types.ts` (dùng chung cho store và admin). Từ V15 (decisions #35) các field giữ nguyên tên và kiểu nhưng đọc từ bảng chuẩn hoá: `skinTypes`/`skinConcerns` trả theo `sort_order` của bảng tra cứu (vd. `oily,combination,normal`), `ingredientsInci` theo thứ tự trên nhãn và đã bỏ trùng, `imageKey`/`imageSourceUrl`/`imageLicenseNote` là của ảnh chính. Hãng và thành phần mới gửi qua `ProductRequest` được tự thêm vào bảng tra cứu.

## AI Brain (cổng 8000)

| Method | Path | Request | Response |
|---|---|---|---|
| GET | `/health` | | `{status, provider}` |
| POST | `/chat` | `ChatRequest` | `ChatResponse` |

- Khuyến mãi (US-34, tool `get_promotions`): brain gọi `GET {BACKEND_URL}/api/promotions?channel=<kênh của câu chat>&sku=&upcomingDays=7` (công khai, không cần token), mục "Khuyến mãi". Trên sàn chỉ gọi đúng kênh đó (UC-17).
- Đơn mọi kênh của khách (T-23.2): brain gọi `GET {BACKEND_URL}/api/internal/customers/{customer_id}/orders?limit=` với header `X-Internal-Token`, trả `OrderHistoryView` (mục "Đơn hàng"). Chỉ gọi khi `customer_id` khác null.
- Hồ sơ da của khách (T-19.2, T-19.1): brain gọi `GET/PUT {BACKEND_URL}/api/internal/customers/{customer_id}/profile` với header `X-Internal-Token: <INTERNAL_API_TOKEN>`, xem mục "Hồ sơ da". Chỉ có khi `customer_id` khác null (danh tính kênh đã liên kết).

- `ChatRequest` (Pydantic) = `BrainRequest` (Java record): `message_id, channel, channel_owned, user_id, customer_id?, text`. Tên sản phẩm không đi trong request. Brain tự đọc view `chatbot_catalog` bằng role `chatbot_reader` (`ai-brain/app/rules/chatbot_database_security.md`).
- `ChatResponse` = `BrainResponse`: `reply, provider, warnings[] (mã cảnh báo), handoff, products[]`. `products[]` (T-43.3) = `SuggestedProduct {sku, brand, name, price (giá kênh hiện tại), category}` cho mỗi dòng thẻ trong `reply`, đúng thứ tự, tối đa 5; brain cũ không gửi thì backend coi là `[]`. Mã cảnh báo: `conflict:<a>+<b>`, `pregnancy:<nhóm>` (luật thành phần); `grounding:price|stock|promo` (AI Brain đã bỏ số giá, tồn kho, khuyến mãi do LLM tự nêu, T-06.6).
- Backend gọi qua `HttpBrainClient` với timeout 10s (`omniai.brain.timeout`). Nếu lỗi thì trả `BrainResponse.unavailable()`: câu chờ + `handoff=true`, provider `"none"`.
- Đổi field ở một phía thì **phải sửa cả 2 phía**: `schemas.py` và `BrainRequest`/`BrainResponse`.

## Quy tắc khi đổi hợp đồng
1. Sửa cả nơi gửi lẫn nơi nhận (Java ↔ Python ↔ `web/src/shared/types.ts`).
2. Nếu đổi `CanonicalMessage` thì sửa JSON Schema trong `shared/schemas/`.
3. Cập nhật bảng trong file này và [status.md](status.md).
