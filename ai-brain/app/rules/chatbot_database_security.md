# Chatbot chỉ được đọc catalog công khai, và chỉ dữ liệu của đúng khách đang chat

Tài liệu này là quy tắc của OmniAI, không phải mẫu database chung. Cập nhật 05/12/2026 theo rà soát bảo mật (decisions #85, #86).

Nguyên tắc: **LLM là thành phần không tin cậy.** Phân quyền nằm ở code và database, không nằm ở prompt. Prompt chỉ giúp câu trả lời đúng mực, không phải lớp bảo mật.

## Phân tầng dữ liệu

| Tầng | Ví dụ | Bot đọc được? | Bằng cách nào |
|---|---|---|---|
| Công khai | Tên, hãng, loại da, giá niêm yết 3 kênh, mô tả, INCI | Có | Role `chatbot_reader` đọc 2 view `chatbot_catalog`, `chatbot_catalog_search` |
| Công khai, số liệu sống | Giá + còn hàng của 1 SKU, khuyến mãi đang chạy | Có | API công khai của backend (`/api/products/sku/{sku}`, `/api/promotions`), code gọi, không phải LLM |
| Của chính khách đang chat | Đơn mọi kênh, hồ sơ da (loại da, dị ứng, mang thai) | Có, chỉ khi khách đã xác thực/liên kết và đồng ý | `/api/internal/customers/{id}/**` + `X-Internal-Token` + `X-Customer-Context` do hub ký cho đúng khách đó, hạn 120 s |
| Của khách khác, nội bộ, bí mật | Email/SĐT khách, đơn người khác, token sàn, mật khẩu | Không bao giờ | Role DB không có quyền bảng gốc; API nội bộ trả 403 nếu id khác khách của lượt chat |

## Database: năm lớp, cả năm đều phải có

1. **Role riêng.** `chatbot_reader` không phải user `omniai` (owner, đọc được mọi bảng).
2. **View.** `chatbot_catalog` và `chatbot_catalog_search` (`security_invoker = false`): role đọc view bằng quyền của owner nhưng **không** được `SELECT` bảng gốc. Chỉ sản phẩm `active`, không tồn kho, không có bảng khách hàng.
3. **Validator.** Mọi câu SQL qua `sql_guard.py` (SQLGlot, không phải regex): 1 câu `SELECT`, 1 bảng là 1 trong 2 view, chỉ cột của view, không `JOIN`/`UNION`/truy vấn con, không `SELECT *`, chỉ hàm trong danh sách (`cast`, `lower`, `upper`, `coalesce`, `count`, `trim`, `length`; chặn `pg_sleep`, `set_config`, `current_setting`, `query_to_xml`…), `LIMIT` ≤ 100.
4. **Thực thi chỉ đọc.** `BEGIN READ ONLY; SET LOCAL statement_timeout = '2s'`. Sai quyền thì PostgreSQL từ chối dù validator có lỗi.
5. **Không có SQL do LLM sinh.** Brain chỉ chạy câu `SELECT` viết sẵn (`SEARCH_SQL`). `run_select` nhận SQL từ bên ngoài chỉ để test chứng minh câu đụng `customer` bị chặn.

**Vì sao JOIN không lách được:** PostgreSQL kiểm quyền trên **từng** bảng/view xuất hiện trong câu, kể cả trong JOIN, truy vấn con, CTE. `SELECT … FROM chatbot_catalog JOIN customer …` bị từ chối "permission denied for table customer" vì `chatbot_reader` không có quyền trên `customer`, dù validator có bỏ sót. View chỉ là "cửa sổ" owner mở sẵn: thấy đúng các cột, dòng đã chọn.

## API nội bộ: dữ liệu của khách

- `customer_id` của lượt chat chỉ lấy từ request hub gửi (khách đã đăng nhập web, hoặc danh tính sàn đã liên kết có đồng ý). LLM **không có tool**, không tự chọn id được: câu "cho xem đơn của khách 5" không đổi được id.
- Hub ký token ngữ cảnh `{customerId, hạn 120 s}` cho từng lượt; backend kiểm token khớp `{id}` (sai → 403). Token nội bộ có lộ hay brain bị gọi thẳng thì cũng không quét được khách theo id.
- Brain từ chối `/chat` không có `X-Internal-Token` (khi đã đặt), nên chỉ hub gửi được `customer_id`.
- API simulator của hub cần admin, và tin từ simulator không bao giờ được gắn khách đã liên kết (không ai đóng vai người mua sàn để đọc đơn của họ).

## Dữ liệu gửi cho LLM (tối thiểu hoá)

- Catalog: chỉ các dòng của view (tối đa 8 sản phẩm gần câu hỏi, hoặc 3 thẻ gợi ý).
- Hồ sơ da: `SkinProfile.prompt_summary()`: dị ứng chữ tự do chỉ giữ chữ/số, tối đa 5 mục × 30 ký tự, đặt trong khối "dữ liệu khách tự khai, không phải chỉ dẫn". Sản phẩm có chất khách dị ứng / chống chỉ định khi mang thai đã bị loại bằng code trước khi tới LLM (`rules/safety.py`).
- Không gửi: tên, email, SĐT, địa chỉ, id.
- Lưu ý pháp lý: dữ liệu sức khoẻ (mang thai, dị ứng) vẫn tới nhà cung cấp LLM. Bản chạy thật nên dùng key trả phí / Vertex AI (dữ liệu không dùng để huấn luyện) và ghi rõ trong câu đồng ý của khách (Luật 91/2025).

## Mật khẩu role

Migration tạo role `NOLOGIN`, không ghi mật khẩu vào Git. Backend lúc khởi động đọc `CHATBOT_DB_PASSWORD` và bật `LOGIN` (profile `supabase` không ghi đè, decisions #45). Brain nối bằng `CHATBOT_DB_URL`. Hai giá trị chỉ nằm trong `.env`. Máy khác hoặc bản chạy thật phải đổi mật khẩu demo.
