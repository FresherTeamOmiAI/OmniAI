# Đề xuất: event duyệt sản phẩm (US-54) và đánh giá (US-55) từ sàn về hub

> Cập nhật: 2026-12-03 · PO chốt câu 4: đọc đánh giá chủ động 5 phút/lần (decisions #69); 2026-12-03 · phía hub của US-55 đã làm (T-55.3, decisions #61), mục "Hub lưu (T-55.3)" ghi đúng code; phía hub của US-54 đã làm (T-54.3, decisions #59), phần "Hub lưu và hiện" ghi đúng code; còn lại là bản nháp của LucVT, chờ TuTM (TikTok), ChienPX (Shopee) góp ý. Chốt xong thì chuyển nội dung vào `tiktok.md`, `shopee.md`, `api-contracts.md`.

Mục đích: chốt hình dạng dữ liệu **trước** khi làm, để simulator (T-54.1, T-54.2, T-55.1, T-55.2) và hub (T-54.3, T-55.3) làm song song, không phải sửa lại khi nối.

## Nguyên tắc chung

1. **Bám API thật của sàn**, như đã làm với đơn và chat. Field nào chưa đối chiếu với tài liệu thì ghi rõ "chưa đối chiếu".
2. **Event chỉ báo "có thay đổi", hub gọi API để đọc chi tiết.** Sàn thật cũng làm vậy. Hub không phụ thuộc vào field của webhook, vốn nhiều chỗ ta chưa đọc được tài liệu. Lý do từ chối lấy từ API đọc sản phẩm, phần này đã có trong `tiktok-dto.md`.
3. **Hub tìm sản phẩm qua `product_channel_sync.external_id`.** Nếu sàn báo mã sản phẩm mà hub không biết thì ghi log rồi bỏ qua, vẫn trả 200.
4. **Gửi trùng hoặc sai thứ tự không làm sai dữ liệu.** Hub lưu `update_time` của sàn và bỏ qua event cũ hơn bản đang có. Đánh giá thì khoá trùng theo `(kênh, mã đánh giá của sàn)`.
5. **Hub nhận theo đường sẵn có:**
   - TikTok: `TiktokWebhookController` → hàng đợi → `TiktokWebhookProcessor`, thêm `case`;
   - Shopee: `ShopeePushProcessor`, thêm nhánh theo `code`.

   Hai đường này đã kiểm chữ ký và trả 200 trước khi xử lý.

---

## US-54: trạng thái duyệt sản phẩm

### TikTok (T-54.2, TuTM)

**Webhook:** dùng `PRODUCT_AUDIT_STATUS_CHANGE`, `type` = 35 (đã có trong `WebhookType`, số type chưa đối chiếu). Envelope giữ như các webhook khác:

```json
{
  "type": 35,
  "tts_notification_id": "7327...",
  "shop_id": "7494...",
  "timestamp": 1764748800,
  "data": {
    "product_id": "1729582718312380000",
    "status": "FAILED",
    "update_time": 1764748800
  }
}
```

- `data.status` lấy từ `audit.status` của Get Product: `AUDITING`, `FAILED`, `APPROVED` (bỏ `NONE`, `PRE_APPROVED` vì simulator không cần).
- Tên field trong `data` **chưa đối chiếu**. Hub chỉ cần `product_id`, mọi field còn lại đọc qua API.

**Hub đọc chi tiết:** gọi `GET /product/202309/products/{product_id}`. Simulator cần trả thêm hai field theo `tiktok-dto.md`:

```json
"audit": { "status": "FAILED" },
"audit_failed_reasons": [
  {
    "listing_platform": "TIKTOK_SHOP",
    "position": "description",
    "reasons": ["Mô tả chứa số điện thoại"],
    "suggestions": ["Xoá số điện thoại, link ngoài khỏi mô tả rồi gửi lại"]
  }
]
```

### Shopee (T-54.1, LucVT nhận lại từ ChienPX; đã làm 04/12, xem [shopee.md](shopee.md) mục "Duyệt sản phẩm")

**Push:** đề xuất dùng `violation_item_push`. **Mã `code` và field chưa đối chiếu**, nhờ ChienPX đọc trang push của Shopee rồi điền vào. Hình dạng đề xuất, theo cùng khung với push code 3 và 10:

```json
{
  "data": { "item_id": 800000123, "item_status": "BANNED", "update_time": 1764748800 },
  "shop_id": 100001,
  "code": 16,
  "timestamp": 1764748800
}
```

**Hub đọc (đã làm ở T-54.3):** Shopee gửi kèm chi tiết trong push nên hub đọc thẳng từ push, không gọi thêm API.
- trạng thái: `data.item_status` (`NORMAL`, `REVIEWING`, `BANNED`, `SHOPEE_DELETE`; `UNLIST`, `SELLER_DELETE` là seller tự làm nên bỏ qua). Push thiếu field này thì hub gọi `v2.product.get_item_base_info?item_id_list=` và đọc `item_list[0].item_status`;
- lý do: `data.item_status_details[]` gồm `violation_type`, `violation_reason`, `suggestion`. Cần ChienPX đối chiếu tên field; sai thì chỉ sửa `ShopeeReviewConnector`.

### Simulator tự duyệt theo luật kênh

Đây là AC của US-54: "simulator từ chối khi mô tả có link, số điện thoại, từ ngữ y khoa".

- Khi hub tạo hoặc sửa sản phẩm, simulator đặt trạng thái `AUDITING` / `REVIEWING`. Sau khoảng 1–2 s, simulator tự kết luận rồi phát event.
- Luật kiểm lấy từ YAML luật kênh của PolicyEngine. Đề xuất simulator đọc lại đúng các file đó để hub và simulator dùng chung một luật, nhờ HungDQ xác nhận (T-54.4).
- Thêm endpoint kiểm thử (không phải API sàn) để ép kết quả. Endpoint này dùng cho test case và demo:
  - TikTok: `POST /sim/products/{product_id}/audit {"status": "FAILED", "reasons": [...]}`;
  - Shopee: `POST /api/simulator/shopee/items/{item_id}/status {"item_status": "BANNED", "reason": "..."}`.

### Hub lưu và hiện (T-54.3, LucVT)

**Bảng mới `product_channel_review`** (V29):

| Cột | Ghi chú |
|---|---|
| `product_id`, `channel_code` | Khoá chính |
| `status` | Trạng thái chung của hub: `REVIEWING`, `APPROVED`, `REJECTED`, `BANNED` |
| `channel_status` | Giá trị gốc của sàn, ví dụ `FAILED` hoặc `BANNED` |
| `reasons` | `jsonb`: danh sách `{position, reason, suggestion}` |
| `channel_updated_at` | Dùng để bỏ qua event cũ |
| `updated_at` | |

Bảng đổi trạng thái sàn sang trạng thái hub:

| TikTok | Shopee | Hub |
|---|---|---|
| `AUDITING` | `REVIEWING` | `REVIEWING` |
| `APPROVED` | `NORMAL` | `APPROVED` |
| `FAILED` | (chờ ChienPX đối chiếu) | `REJECTED` |
| — | `BANNED` | `BANNED` |

**Trên màn admin sản phẩm:**
- cột "Trạng thái trên sàn" có badge cho từng kênh;
- di chuột hoặc bấm vào thì thấy lý do và gợi ý sửa.

API: `GET /api/admin/sync/reviews/by-ids?ids=` (tách khỏi `SyncView` vì vòng đời khác: sửa nội dung không được xoá lý do từ chối). Màn admin gọi cùng lượt với trạng thái đồng bộ.

---

## US-55: đánh giá sản phẩm

### Thực tế các sàn

- **Shopee** có `v2.product.get_comment` để **đọc chủ động**, không có push đánh giá. Schema chưa đọc được (`shopee.md`, dòng "Đánh giá").
- **TikTok** **không có API đánh giá cho seller** (`tiktok.md`, mục đánh giá). Phần này buộc phải là tính năng riêng của simulator, phải ghi rõ "không phải API TikTok".

### Đề xuất: hub đọc chủ động cả hai kênh

Hub chạy job mỗi 5 phút, đọc các đánh giá mới hơn lần đọc trước. Hub chỉ cần một cách nhận cho cả hai kênh, và cách này khớp với Shopee thật. Ý "simulator phát đánh giá" trong AC được hiểu là simulator **tạo** đánh giá qua endpoint kiểm thử.

**Shopee (T-55.1, ChienPX):**
- `GET /api/v2/product/get_comment?item_id=&cursor=&page_size=`.
- Field đề xuất, **chưa đối chiếu**:
  - `comment_id`, `comment`, `rating_star` (1–5), `buyer_username`, `order_sn`, `item_id`, `model_id`, `create_time`;
  - phân trang bằng `more`, `next_cursor`.
- Endpoint tạo đánh giá, không phải API Shopee: `POST /api/simulator/shopee/comments {item_id, order_sn, rating_star, comment, buyer_username}`.

**TikTok (T-55.2, TuTM):** endpoint riêng của simulator, đặt cùng kiểu tên với các API TikTok khác:
- `GET /product/202309/reviews?product_id=&page_token=&page_size=`;
- trả về `reviews[]: {review_id, product_id, sku_id, order_id, rating, content, buyer_nickname, create_time}` và `next_page_token`;
- endpoint tạo đánh giá: `POST /sim/reviews {product_id, order_id, rating, content}`.

### Hub lưu (T-55.3, LucVT, đã làm)

Khác bản nháp ở 3 chỗ: bảng tên `product_rating` (không lẫn với `product_channel_review` của US-54), **không có** bảng `review_sync_cursor`, API là `/ratings`.

**Bảng `product_rating`** (V30): `id`, `product_id`, `channel_code`, `external_product_id`, `external_review_id`, `external_order_id`, `rating` (1–5), `content` (≤ 2000), `buyer_name` (chỉ lưu chữ cái đầu + `***`), `channel_created_at`, `received_at`. Chống trùng `UNIQUE(channel_code, external_review_id, product_id)`: 1 sản phẩm sàn có thể ứng với nhiều SKU hub.

**Cách đọc:** job mỗi 5 phút, với từng sản phẩm đã đẩy lên sàn, đọc từng trang **mới trước** và dừng khi gặp đánh giá cũ hơn đánh giá mới nhất đã lưu của sản phẩm đó. Simulator (T-55.1, T-55.2) **phải trả mới trước**. TikTok có `sku_id` thì hub gắn đúng SKU.

**API admin:** `GET /api/admin/products/{id}/ratings?channel=&page=&size=` trả `{summary: [{channel, count, average}], ratings: {items, page, size, total}}`.

---

## Câu cần chốt

| # | Câu hỏi | Ai trả lời |
|---|---|---|
| 1 | Mã `code` và field thật của push vi phạm sản phẩm Shopee, cùng API lấy lý do vi phạm | ChienPX |
| 2 | Số `type` thật của `PRODUCT_AUDIT_STATUS_CHANGE`, tên field trong `data` | TuTM |
| 3 | Simulator đọc chung YAML luật kênh với PolicyEngine được không, hay tự giữ danh sách từ cấm? | HungDQ, TuTM, ChienPX |
| 4 | ~~US-55 đọc chủ động 5 phút một lần có chấp nhận được không, hay muốn simulator đẩy event?~~ **Đã chốt 03/12: PO đồng ý đọc chủ động 5 phút/lần** (decisions #69) | PO (HungDQ) |
| 5 | Schema thật của `v2.product.get_comment` | ChienPX (simulator T-55.1 đã làm theo bản đề xuất, 04/12; schema thật vẫn chưa đọc được) |

Mục 1, 2 và 5 không cản việc làm: hub chỉ đọc `product_id`/`item_id` từ event, phần còn lại đọc qua API. Tên field sai thì chỉ phải sửa trong connector.
