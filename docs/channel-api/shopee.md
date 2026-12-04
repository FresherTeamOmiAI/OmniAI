# Đối chiếu API Shopee dùng cho simulator

> Cập nhật: 2026-12-04 · T-52.2 simulator nhận voucher `v2.voucher.*` và giảm giá sản phẩm `v2.discount.*` (LucVT, chưa đối chiếu schema); 2026-12-04 · T-54.1 simulator tự duyệt item theo luật kênh, phát `violation_item_push` code 16 (LucVT, chưa đối chiếu); 2026-12-04 · T-49.2 simulator nhận `upload_image`, `add_item`, `update_item`, `unlist_item`, `get_item_base_info` (LucVT, chưa đối chiếu schema); 2026-12-04 · T-55.1 simulator `get_comment` + tạo đánh giá; 2026-12-04 · T-53.3 simulator nhận `get_shipping_parameter`, `ship_order`, `cancel_order` (LucVT, chưa đối chiếu schema); 2026-12-03 · T-37.3 hub xin thêm `recipient_address` ở get_order_detail.
> Đọc lại trên open.shopee.com ngày 2026-11-11. Owner: ChienPX. Phục vụ T-50.3 và T-51.1.
> Cập nhật: 2026-11-18 · T-21.5, T-21.6 simulator Shopee tách ra `simulators/shopee` (:8091, trang `/ui`)

Nguồn đã mở:

- Chữ ký Shop API: base string `partner_id + api path + timestamp + access_token + shop_id`, HMAC-SHA256 hex, khóa partner key. Timestamp hết hạn sau 5 phút. https://open.shopee.com/developer-guide/16
- Push: `url + "|" + requestBody`, HMAC-SHA256 hex, so với header `Authorization`. https://open.shopee.com/developer-guide/18
- `violation_item_push`, code `16` (**chưa đối chiếu**, US-54, hub làm ở T-54.3, simulator ở T-54.1): hub đọc `data.item_id`, `data.item_status`, `data.item_status_details[]` (`violation_type`, `violation_reason`, `suggestion`), `data.update_time`. Thiếu `item_status` thì hub gọi `v2.product.get_item_base_info?item_id_list=` đọc `item_list[0].item_status`. Xem [de-xuat-event-US54-US55.md](de-xuat-event-US54-US55.md).
- `order_status_push`, code `3`. Payload mẫu có `data.items`, `data.ordersn`, `data.status`, `data.completed_scenario`, `data.update_time`, rồi `shop_id`, `code`, `timestamp`. https://open.shopee.com/push-mechanism/5
- Trạng thái đơn: `UNPAID`, `PENDING`, `READY_TO_SHIP`, `PROCESSED`, `RETRY_SHIP`, `SHIPPED`, `TO_CONFIRM_RECEIVE`, `IN_CANCEL`, `CANCELLED`, `TO_RETURN`, `COMPLETED`. https://open.shopee.com/developer-guide/31
- Chi tiết đơn: `GET /api/v2/order/get_order_detail`. `order_sn`, `region`, `currency`, `cod`, `order_status`, `message_to_seller`, `create_time`, `update_time`, `days_to_ship`, `ship_by_date` trả mặc định. `item_list`, `total_amount`, `buyer_user_id`, `buyer_username`, `recipient_address` chỉ trả khi gọi kèm `response_optional_fields`. Simulator che `recipient_address.phone` nhưng lộ 3 số cuối (US-26; cách che của sàn thật chưa đối chiếu). Hub xin `buyer_user_id,item_list,total_amount,recipient_address` và giữ người nhận (`name`, `phone`, `state` = tỉnh, `city` = quận, thiếu thì tách `full_address`; chưa đối chiếu) cho US-37 (T-37.3). `order_sn_list` tối đa 50. https://open.shopee.com/documents/v2/v2.order.get_order_detail?module=94&type=1
- Giá: `POST /api/v2/product/update_price`. `price_list` từ 1 đến 50. `model_id` không bắt buộc, `0` nếu không có biến thể. `original_price` là float; VN chỉ được số nguyên. https://open.shopee.com/documents/v2/v2.product.update_price?module=89&type=1
- Tồn: `POST /api/v2/product/update_stock`. `stock_list` từ 1 đến 50, mỗi dòng có `seller_stock[]` với `location_id` (không có kho thì không gửi; mẫu tài liệu dùng `"-"`) và `stock` int64. https://open.shopee.com/documents/v2/v2.product.update_stock?module=89&type=1

Push đơn dùng field `ordersn`. Chi tiết đơn dùng `order_sn`. Đó là tên trong tài liệu Shopee, không đổi cho khớp nhau.

| Việc | Path simulator | Ghi chú |
|---|---|---|
| Nhận giá | `POST /api/v2/product/update_price` | Ghi hết `price_list` (1–50). Response có `warning`, `failure_list`, `success_list` |
| Nhận tồn | `POST /api/v2/product/update_stock` | Ghi hết `seller_stock`. Thiếu `location_id` thì lưu `"-"` như mẫu tài liệu |
| Upload ảnh | `POST /api/v2/media_space/upload_image` | T-49.2, **chưa đối chiếu**. Multipart field `image`, ≤ 10 MB. Simulator nhận JPG/PNG/WEBP (đoán theo magic bytes); Shopee thật ghi JPG/PNG nên ảnh `.webp` của hub có thể phải đổi định dạng khi lên sàn thật (decisions #73). Response `image_info{image_id, image_url_list}` |
| Tạo sản phẩm | `POST /api/v2/product/add_item` | T-49.2, **chưa đối chiếu** (trang không hiện schema). Field bắt buộc: `original_price` (VN số nguyên), `description` (chữ thường ≤ 3000), `item_name` (≤ 120), `seller_stock[{stock}]`, `weight` (kg), `image.image_id_list` (1–9, đã upload), `category_id`, `logistic_info[]`. Tuỳ chọn `item_sku`, `brand{brand_id, original_brand_name}`, `item_status` NORMAL/UNLIST. 1 model (model 0), kho mặc định |
| Sửa sản phẩm | `POST /api/v2/product/update_item` | T-49.2, **chưa đối chiếu**. Chỉ field gửi lên; giá, tồn, trạng thái đi API riêng (gửi kèm → `error_param`). Item `BANNED`/`SHOPEE_DELETE` không sửa được |
| Ẩn / hiện | `POST /api/v2/product/unlist_item` | T-49.2, **chưa đối chiếu**. `item_list[{item_id, unlist}]` 1–50, response `failure_list`, `success_list` |
| Đọc sản phẩm | `GET /api/v2/product/get_item_base_info?item_id_list=` | T-49.2, **chưa đối chiếu**. ≤ 50 id; `item_list[]` có `item_status`, `price_info`, `stock_info_v2`, `image`, `brand`, `weight` |
| Duyệt sản phẩm | push `violation_item_push` code 16 | T-54.1, **chưa đối chiếu**. add_item / update_item đưa item vào `REVIEWING`; sau `sim.review.delay` (1,5 s) kiểm `item_name`, `description` theo `shared/policies/common.yaml` + `shopee.yaml` (cùng luật PolicyEngine của hub). Vi phạm → `BANNED`, không → trạng thái shop chọn (`NORMAL`/`UNLIST`, theo add_item `item_status` hoặc unlist_item). Push `{data: {item_id, item_status, item_status_details[{violation_type (= id luật), violation_reason, suggestion}], update_time}, shop_id, code: 16, timestamp}`, ký như push đơn, log ở `tbl_shopee_violation_push`. Chỉ phát kết luận; sửa đè thì kết luận cũ bị bỏ. `BANNED` sửa được để duyệt lại; `SHOPEE_DELETE` thì không |
| Ép kết quả duyệt | `POST /api/simulator/shopee/items/{itemId}/review` | Không phải API Shopee. `{item_status: NORMAL\|BANNED\|SHOPEE_DELETE, reasons?[]}`, phát push ngay |
| Voucher shop | `POST /api/v2/voucher/add_voucher`, `update_voucher`, `end_voucher`, `delete_voucher`, `GET get_voucher` | T-52.2, **chưa đối chiếu**. Chỉ `voucher_type = 1` (cả shop), `reward_type = 1` (giảm số tiền). Trạng thái `upcoming` / `ongoing` / `expired` theo giờ; end chỉ khi đang chạy, delete chỉ khi sắp chạy; đang chạy không đổi `start_time`, mã. Lỗi `voucher.*` |
| Giảm giá sản phẩm | `POST /api/v2/discount/add_discount`, `update_discount`, `add_discount_item`, `update_discount_item`, `delete_discount_item`, `end_discount`, `delete_discount`, `GET get_discount` | T-52.2, **chưa đối chiếu**. Hub dùng cho flash sale (Shop Flash Sale thật đi theo khung giờ sàn cấp nên không dùng). Dài 1 giờ – 180 ngày; item không biến thể, giá khuyến mãi < giá gốc, 1 item không ở 2 discount trùng giờ; lỗi từng item ở `error_list`. Xem `/sim/ui/promotions` |
| Xem số đã nhận | `GET /api/simulator/shopee/items/{itemId}` | Chỉ để kiểm tra, không có trên API Shopee. JSON `{item_id, original_price, stock}` |
| Phát đơn | `POST /api/simulator/shopee/orders` | Không phải API Shopee. Tạo đơn (1 dòng, hoặc nhiều dòng qua `item_list`, T-51.1) và trả raw body `order_status_push` code 3; `get_order_detail` trả đủ các dòng, `total_amount` = tổng các dòng; `"deliver": true` thì tự POST push tới hub |
| Lấy chi tiết | `GET /api/v2/order/get_order_detail` | `item_list` và `total_amount` chỉ có khi `response_optional_fields` xin hai field đó |
| Khách nhắn vào | `POST /api/simulator/shopee/webchat` | Không phải API Shopee. Tạo tin và trả raw body `webchat_push` code 10; `"deliver": true` thì tự POST push tới hub |
| Shop trả lời | `POST /api/v2/sellerchat/send_message` | Bản giả lập. Xem mục Chat bên dưới |
| Đọc hội thoại | `GET /api/v2/sellerchat/get_message` | Bản giả lập |
| Danh sách hội thoại | `GET /api/v2/sellerchat/get_conversation_list` | Bản giả lập |
| Thông số giao hàng | `GET /api/v2/logistics/get_shipping_parameter?order_sn=` | T-53.3, **chưa đối chiếu**. Chỉ đơn `READY_TO_SHIP` (khác thì `logistics.order_status_error`). `info_needed.pickup = [address_id, pickup_time_id]`; 1 địa chỉ `address_id = 200001` cờ `default_address`, `pickup_address`; `time_slot_list` 3 ngày tới, `pickup_time_id` = epoch ngày |
| Xác nhận giao | `POST /api/v2/logistics/ship_order` | T-53.3, **chưa đối chiếu**. Body `{order_sn, pickup: {address_id, pickup_time_id}}`; dropoff / non_integrated → `logistics.ship_order_type_not_supported`; sai địa chỉ / khung giờ → `logistics.address_not_found` / `logistics.pickup_time_invalid`. Đơn → `PROCESSED`, ghi và đẩy push code 3 |
| Đọc đánh giá | `GET /api/v2/product/get_comment?item_id=&cursor=&page_size=` | T-55.1, **chưa đối chiếu** (field theo `de-xuat-event-US54-US55.md`). Mới nhất trước; `page_size` 1–100 (mặc định 50); `cursor` rỗng = trang đầu, trang sau dùng `next_cursor` (= `comment_id` cuối trang). Response `{more, next_cursor, item_comment_list[{comment_id, comment, rating_star, buyer_username, order_sn, item_id, model_id, create_time}]}` |
| Tạo đánh giá | `POST /api/simulator/shopee/comments` | Không phải API Shopee. `{item_id*, rating_star* (1–5), comment?, order_sn?, buyer_username?, model_id?}`; có `order_sn` thì đơn phải có thật và chứa `item_id`, thiếu tên người mua thì lấy của đơn. `GET /sim/ui/comments` xem 50 đánh giá mới nhất; trang `/ui` có tab **Đánh giá** (chọn sản phẩm, đơn, số sao, nội dung) |
| Huỷ đơn | `POST /api/v2/order/cancel_order` | T-53.3, **chưa đối chiếu**. Body `{order_sn, cancel_reason, item_list?}`; lý do `OUT_OF_STOCK`, `CUSTOMER_REQUEST`, `UNDELIVERABLE_AREA`, `COD_NOT_SUPPORTED`; `OUT_OF_STOCK` bắt buộc `item_list [{item_id, model_id}]` thuộc đơn. Chỉ `UNPAID`, `READY_TO_SHIP`, `PROCESSED` (khác → `order.order_status_error`). Đơn → `CANCELLED`, `cancel_by = seller`; response `{update_time}`; đẩy push code 3. `get_order_detail` trả `cancel_by`, `cancel_reason` khi xin optional field cùng tên |

Simulator là app riêng `simulators/shopee`, cổng 8091 (decisions #44); trang kiểm tra `/ui` xem chat, giá/tồn, đơn, request hub gọi và push đã gửi. Sai chữ ký thì body có `"error": "error_sign"` và số đã lưu không đổi. Khóa test nằm ở `sim.*` trong `simulators/shopee/src/main/resources/application.yml`, phía hub ở `omniai.channels.shopee`; hai bên đọc cùng `SHOPEE_*` trong `.env` nên phải trùng nhau.

## Chat — tài liệu giả lập

Trang `v2.sellerchat.send_message` trên open.shopee.com, ngày 2026-11-11, trả **You have no permission of this document** cả khi đã đăng nhập. Nhóm Chat không có trong cây tài liệu của tài khoản đó. Phần dưới không phải schema đã đọc trên trang đó.

Hai nguồn dùng để dựng cho gần Shopee:

1. **Tin khách gửi vào** là push công khai `webchat_push`, code `10`. Đọc ngày 2026-11-11 từ snapshot tài liệu push (bản 2026-09-07, bảng field cập nhật đến 2025-04-18). Mẫu JSON gốc nằm ở `backend/src/test/resources/channel/shopee/webchat-push-message.json`. Timeout 2 giây, retry 1 / 2 / 3, guaranteed delivery. Simulator ký push và trả body; gọi kèm `"deliver": true` thì simulator tự POST sang hub, chờ tối đa 30 s (hub trả lời đồng bộ) và gửi lại tối đa 3 lần, khác Shopee thật (2 s, retry 1 / 2 / 3).
2. **Shop gửi và đọc tin** dựng theo body mà SDK công khai vẫn mô tả (`to_id`, `message_type`, `content`) và theo field của push ở trên, để cùng một tin đọc lại được. Trang chính thức của ba API này chưa đọc được.

`to_id` phía shop trong push lấy bằng `shop_id` test. Open Platform không công bố user id của shop trong phần đã đọc.

### Push code 10 — tin khách

`data.type` = `message`. `data.region` = `VN`. `data.content` gồm các field của mẫu, cộng bốn field bảng push thêm ngày 2025-04-18: `business_type` (0 = buyer–seller), `to_shop_id`, `from_shop_id` (0 vì người gửi là khách), `status` (`user_chat`).

`message_type` simulator nhận: `text` (`content.text`), `item` (`content.item_id`), `order` (`content.order_sn` phải là đơn đã có trong `tbl_shopee_order`). Bảng push còn kể `video`, `image`, `faq_liveagent`; ba loại đó chưa giả lập.

Phát tin:

```json
POST /api/simulator/shopee/webchat
{"from_id":165105353,"from_user_name":"nguyen.a","text":"Đơn của tôi đang ở đâu?"}
```

`message_type` bỏ trống thì là `text`. `order` gửi kèm `order_sn`. `item` gửi kèm `item_id`.

### Shop API giả lập

Query chung giống API shop khác: `partner_id`, `timestamp`, `access_token`, `shop_id`, `sign`.

`POST /api/v2/sellerchat/send_message`

```json
{"to_id":165105353,"message_type":"text","content":{"text":"Đơn đang được chuẩn bị"}}
```

`content` theo loại: `text`, `item_id`, hoặc `order_sn`. Response `response` có `message_id`, `to_id`, `message_type`, `content`, `conversation_id`, `created_timestamp`. Tin shop có `status` = `normal`. Không tạo push.

`GET /api/v2/sellerchat/get_message?conversation_id=&page_size=&offset=`

`page_size` mặc định 25, tối đa 60. `offset` là số tin bỏ qua, thứ tự cũ đến mới. `page_result.next_offset` rỗng khi hết trang. Không có hội thoại thì `error_param`.

`GET /api/v2/sellerchat/get_conversation_list?page_size=&direction=`

`direction` chỉ nhận `latest` hoặc `older`; cả hai trả một trang mới nhất. `to_id` là khách. `unread_count` tăng khi khách nhắn, về 0 khi shop trả lời. `page_result.next_cursor` luôn rỗng — chưa giả lập phân trang nano.

Cùng một khách (`from_id` / `to_id`) nằm trong một `conversation_id`. Id là chuỗi số do simulator sinh, không phải id Shopee thật.

## Database riêng

Simulator ghi vào Postgres riêng của nó (hub không kết nối DB này). Trên Supabase đó là database `postgres` (project chỉ có một database). Local và test vẫn dùng database tên `shopee` nếu URL trỏ tới đó; app chỉ tự tạo database khi tên là `shopee` và chưa có. Flyway đọc `simulators/shopee/src/main/resources/db/shopee` và ghi lịch sử vào `tbl_shopee_flyway_history`, tách khỏi lịch sử migration của hub. Biến môi trường: `SHOPEE_DB_URL`, `SHOPEE_DB_USERNAME`, `SHOPEE_DB_PASSWORD`.

| Bảng | Khớp với |
|---|---|
| `tbl_shopee_item` | `item_id` của update_price / update_stock; từ V7 (T-49.2) có `description`, `category_id`, `brand_name`, `weight`, `image_id_list` của add_item, `item_id` mới lấy từ `tbl_shopee_item_id_seq` (880000001) |
| `tbl_shopee_violation_push` | Push code 16 đã phát (V8, T-54.1). V8 cũng thêm vào `tbl_shopee_item`: `listed_status` (shop muốn NORMAL/UNLIST), `review_version`, `item_status_details` (JSON lý do) |
| `tbl_shopee_voucher`, `tbl_shopee_discount`, `tbl_shopee_discount_item` | Voucher, discount, item của discount (V9, T-52.2). `ended` = kết thúc sớm, `deleted` = xoá khi chưa chạy |
| `tbl_shopee_image` | Ảnh của upload_image (`image_id`, `content_type`, byte ảnh), mở ở `/sim/media/{image_id}` |
| `tbl_shopee_price_list` | `price_list[]`: `model_id`, `original_price` |
| `tbl_shopee_seller_stock` | `stock_list[].seller_stock[]`: `location_id`, `stock` |
| `tbl_shopee_order` | `get_order_detail` → `order_list[]` |
| `tbl_shopee_order_item` | `item_list[]` |
| `tbl_shopee_push` | Push code 3. Cột `ordersn` là tên trong push; cột `order_sn` là tên trong chi tiết đơn |
| `tbl_shopee_conversation` | Hội thoại chat. `to_id` là khách |
| `tbl_shopee_message` | Một tin. `content` là JSON `text` / `item_id` / `order_sn` |
| `tbl_shopee_webchat_push` | Push code 10 của tin khách gửi vào |

Chưa làm các nhóm Authorization, Shop, Logistics, Payment, Promotion. `item_list` chỉ trả các field simulator đang có (`item_id`, `item_name`, `item_sku`, `model_id`, `model_name`, `model_sku`, `model_quantity_purchased`, `model_original_price`, `model_discounted_price`), không bịa ảnh, buyer hay phí vận chuyển.

## Nhóm tài liệu còn lại (T-21.4)

Giá, tồn và đơn đã đọc được schema ngày 2026-11-11. Ngày 2026-11-16 mở lại các URL dưới đây: trang chỉ trả khung "Shopee Open Platform", không có trường request/response trong HTML. Không chép schema từ trí nhớ. Chat seller ngày 2026-11-11 trả You have no permission.

| Nhóm | URL | Ngày | Đã giả lập |
|---|---|---|---|
| Chat / CSKH | https://open.shopee.com/documents/v2/v2.sellerchat.send_message | 2026-11-16 | Có, bản giả lập. Trang không hiện schema |
| Sản phẩm | https://open.shopee.com/documents/v2/v2.product.add_item?module=89&type=1 | 2026-11-16 | Có (T-49.2, 04/12): `upload_image`, `add_item`, `update_item`, `unlist_item`, `get_item_base_info` theo tên field thường gặp, chưa đối chiếu vì trang không hiện schema. US-49 |
| Giá | https://open.shopee.com/documents/v2/v2.product.update_price?module=89&type=1 | 2026-11-11 | Có. `POST /api/v2/product/update_price` |
| Tồn kho | https://open.shopee.com/documents/v2/v2.product.update_stock?module=89&type=1 | 2026-11-11 | Có. `POST /api/v2/product/update_stock` |
| Khuyến mãi | https://open.shopee.com/documents/v2/v2.discount.add_discount?module=97&type=1 | 2026-11-16 | Chưa. Trang không hiện schema. US-52 |
| Đơn hàng | https://open.shopee.com/documents/v2/v2.order.get_order_detail?module=94&type=1 | 2026-11-16 | Có push code 3 và lấy chi tiết, schema lấy ngày 2026-11-11. Hôm nay trang không hiện lại schema |
| Xác nhận / hủy đơn | https://open.shopee.com/documents/v2/v2.order.cancel_order?module=94&type=1 | 2026-11-16 | Có (T-53.3, 04/12): `get_shipping_parameter`, `ship_order`, `cancel_order` theo tài liệu v2 nhớ lại, chưa đối chiếu vì trang không hiện schema. US-53 |
| Duyệt sản phẩm | https://open.shopee.com/documents/v2/v2.product.get_item_list?module=89&type=1 | 2026-11-16 | Chưa. Trang không hiện schema. US-54 |
| Đánh giá | https://open.shopee.com/documents/v2/v2.product.get_comment?module=89&type=1 | 2026-11-16 | Có (T-55.1, 04/12) theo bản đề xuất, chưa đối chiếu vì trang không hiện schema. US-55 |

