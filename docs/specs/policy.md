# Policy: luật kênh

> Cập nhật: 2026-12-08 · T-58.2 `no-medical-claim` kết thúc bằng `(?!\w)` ("khỏi 100% không" từng lọt); 2026-12-05 · W3: luật có nguồn, `scope: content`, `violations()`/`contentViolations()`, viết lại thay vì chặn (T-20.1, T-20.2, T-28.1, T-54.4, decisions #89); 2026-12-05 · T-24.5 bộ lọc phạm vi nhiều tầng (greeting, refuse + unless + bỏ dấu, allow_fast, embedding), decisions #88; 2026-11-11 · commit 5bd0986 · Owner: HungDQ
> Nguồn: `shared/policies/*.yaml`, `shared/policies/tests/cases.yaml`, `backend/.../policy/*`, `bench/bench/policy_check.py`

Cùng một bộ YAML được dùng ở **5 nơi**: backend Java (`PolicyEngine`: lọc câu chat, kiểm nội dung trước khi đẩy sàn), bench Python (`policy_check.py`, `content_check.py`), prompt sàn của ai-brain (`rules/channel_prompt.py` đọc mô tả luật và từ của `no-other-channel`), 2 simulator sàn tự duyệt sản phẩm (`ProductAuditor`, `ItemReviewer`). Đổi định dạng YAML thì phải sửa đủ các nơi.

## Định dạng file YAML

```yaml
channel: SHOPEE          # tên enum ChannelType, hoặc "*" cho luật chung (common.yaml)
display_name: Shopee
owned: false             # kênh shop sở hữu?
max_length: 1000         # cắt câu dài hơn, thêm "…"
rules:
  - id: no-external-link # id ổn định, bench và test tham chiếu theo id này
    description: ...
    pattern: '<regex>'   # không phân biệt hoa thường, Unicode
    action: redact       # block | redact | replace
    replacement: "..."   # chỉ dùng với replace (mặc định "[đã ẩn]")
fallback_message: "..."  # câu thay thế khi block
```

## Nạp file (lúc backend khởi động)
- Đọc mọi `*.yaml` nằm **ngay trong** `shared/policies/` (không đọc thư mục con), theo tên đã sort.
- Gặp lỗi thì backend **không khởi động**. `IllegalStateException` ghi rõ tên file và id luật. Các lỗi được bắt: YAML sai cú pháp hoặc không phải object; `channel` không phải `"*"` hay một giá trị của `ChannelType`; 2 file cùng một kênh; luật thiếu `id`/`pattern`/`action`; action không phải block/redact/replace; regex sai cú pháp; trùng id luật trong một kênh (tính cả luật chung); `max_length` không phải số nguyên dương; kênh có luật `block` mà thiếu `fallback_message`; còn `ChannelType` nào chưa có file.
- `policy_check.py` của bench không kiểm tra các lỗi này. Không cần, vì khi đó backend đã không chạy được.

## Ngữ nghĩa (`PolicyEngine.apply`)
- Thứ tự luật: **luật riêng của kênh trước, luật chung (`*`) sau.** Các file được đọc theo tên đã sort.
- Luật đầu tiên khớp mà là `block`: dừng ngay, trả `fallback_message` với `blocked=true`. `MessageRouter` sau đó thử sửa (US-28): bỏ câu vi phạm bằng `SentenceRepair`, không đủ thì brain `/rewrite` 1 lần; sửa được thì `blocked=false`, `violations` vẫn giữ.
- `apply()` bỏ qua luật `scope: content`. `violations(kênh, câu)` liệt kê mọi luật chat khớp, không sửa, không dừng ở block. `contentViolations(kênh, câu)` gồm cả luật `scope: content` (dùng cho T-54.4, `sync.ContentPolicyCheck`).
- `redact`: thay mọi đoạn khớp bằng `[đã ẩn]`. `replace`: thay bằng `replacement`.
- Mỗi luật khớp thêm 1 `PolicyViolation(ruleId, action, matched)` (lấy đoạn khớp đầu tiên).
- Áp xong các luật mới cắt theo `max_length`. Độ dài tính theo ký tự Unicode (code point) để không tách đôi emoji; ký tự cuối là `…`.
- Regex Java dùng `CASE_INSENSITIVE | UNICODE_CASE | UNICODE_CHARACTER_CLASS`, Python dùng `re.IGNORECASE`. Viết regex sao cho chạy giống nhau ở cả hai (nhất là `\b` với chữ có dấu).

## Luật hiện có

| File | owned | max_length | Luật |
|---|---|---|---|
| `common.yaml` (`*`) | | | `no-medical-claim` (replace thành "hỗ trợ cải thiện": điều trị, chữa, đặc trị, trị dứt điểm, khỏi 100%, trị mụn/nám/thâm...; không bắt "sửa chữa"; cuối mẫu là `(?!\w)` chứ không phải `\b`, vì `\b` sau "%" chỉ khớp khi ký tự kế tiếp là chữ nên "khỏi 100% không" từng lọt luật, T-58.2, 3 ca mới trong `cases.yaml`), `no-absolute-claim` (`scope: content`, block: tốt nhất, số 1, duy nhất, 100% thiên nhiên) |
| `web.yaml` | true | 2000 | `no-email` (redact), `no-phone` (redact): bot không bao giờ cần in email/SĐT |
| `shopee.yaml` | false | 1000 | `no-external-link` (redact, cả tên miền trần), `no-phone` (redact, không ăn vào dãy số dài), `no-other-channel` (block: TikTok, Lazada, Zalo, Facebook, fanpage, Instagram, website, "bên web"...), `no-contact-handle` (block: za.lo, zép lào, fb, ig), `no-off-platform-payment` (block: chuyển khoản, stk, momo, đặt cọc...) |
| `tiktok.yaml` | false | 1000 | như Shopee (danh sách kênh khác có Shopee, ShopeePay) |

Đối chiếu 05/12/2026 (T-20.1, decisions #89), nguồn ghi ở đầu từng file: Luật Quảng cáo 2012 Điều 8.11, Nghị định 342/2025/NĐ-CP, tổng hợp quy định Shopee / TikTok Shop (sàn không công bố danh sách từ khoá chính thức, nên cần đối chiếu Seller Centre trước khi chạy thật). `shared/policies/tests/cases.yaml`: mỗi luật có ca khớp và ca không được khớp nhầm; trường `content_matches` cho luật `scope: content`.

`telegram.yaml` và `messenger.yaml` đã xóa ngày 11/11 cùng 2 kênh đó (decisions #22). Chữ `telegram`, `messenger` vẫn nằm trong regex `no-other-channel` của Shopee và TikTok: bot trên sàn không được nhắc các kênh này.

## Thêm/sửa luật
1. Sửa `shared/policies/<kenh>.yaml`.
2. Thêm ít nhất 2 ca vào `shared/policies/tests/cases.yaml`: 1 ca khớp đúng, 1 ca không được khớp nhầm (ví dụ giá tiền ≠ SĐT, "giá trị" ≠ "trị"). `PolicyEngineTest` và `bench/tests/test_policy_check.py` đều chạy file này trên cả 3 kênh, nên không cần viết test riêng ở mỗi bên. Backend còn kiểm tra thêm cờ `blocked` và việc `finalText` không còn vi phạm.
3. Nếu cần thì thêm ca bench vào `bench/datasets/`.
4. Cập nhật bảng "Luật hiện có" ở trên.

## Phạm vi câu hỏi

`shared/policies/scope/question.yaml` không phải luật kênh. File nằm trong thư mục con nên `PolicyEngine` và `policy_check.py` không nạp. AI Brain đọc file này trong `app/rules/scope.py` **trước** khi gọi tool hoặc LLM:

Từ T-24.5 (decisions #88) là bộ lọc nhiều tầng, rẻ trước đắt sau, chạy trên câu đã chuẩn hoá NFC + chữ thường, khớp cả bản bỏ dấu:
1. `greeting`: câu chỉ chào / cảm ơn → câu cố định, `warnings: ["scope:greeting"]`. Không gồm "ok", "dạ", "vâng" vì đó là câu trả lời "lưu hồ sơ không?" (T-19.1).
2. `refuse`: luật regex (phép tính, lập trình, văn học, triết học, sử học, địa lý, chủ đề khác, chuyện phiếm, prompt injection, đòi dữ liệu khách khác). Mỗi luật có thể có `unless` để không chặn nhầm câu của shop ("lịch sử đơn hàng", "thời tiết hanh khô da bong tróc", "cà phê java"). Phép tính: toán tử bằng chữ luôn tính, ký hiệu chỉ khi có "=" / "bằng mấy" (để "deal 1+1", "combo 2 x 50ml" không bị chặn). → `fallback_message`, `provider` là `policy`, không gọi model.
3. `allow_fast`: cụm từ chắc chắn của shop (serum, nước hoa hồng, đơn hàng, khuyến mãi, mã OMNI, SKU…) → đi tiếp, không tốn lượt embedding.
4. `semantic`: so embedding câu khách với câu mẫu `examples.yaml` (nhóm trong / ngoài phạm vi, có cặp khó), trung bình top-`top_k` cosine; ngoài − trong ≥ `refuse_margin` (0,03) → từ chối, `scope:semantic`. Không có embedder / lỗi → đi tiếp.
5. Còn lại tới LLM. Luật kênh vẫn lọc câu trả lời sau đó như cũ.

Đo: `ai-brain/samples/run_scope_eval.py` trên `samples/scope_eval.jsonl` (117 câu nhãn riêng, không trùng câu mẫu): chặn nhầm 0/55, chặn 51/62 câu lạc đề (decisions #88). Sửa luật/câu mẫu thì chạy lại và ghi số mới.

## Lỗ hổng đã biết
- Luật là regex: câu lách kiểu mới (viết tắt lạ, ký tự thay thế) sẽ lọt tới khi thêm luật. Bench `traps.jsonl` và `content.jsonl` là chỗ thêm ca khi gặp.

## Kế hoạch
- Đã xong 05/12: US-20 (luật 3 kênh có nguồn + ca test), US-28 (viết lại thay vì chặn), T-54.4 (kiểm nội dung trước khi đẩy sàn, 12 ca `bench/datasets/content/`).
