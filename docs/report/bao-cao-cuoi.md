# Báo cáo cuối dự án OmniAI (bản nháp)

> Cập nhật: 2026-12-08 · mục 6, 8: chạy trên Supabase (T-58.1), 6 lỗi Minor đã sửa (T-58.2), số test mới; 2026-12-07 · P8: bench bộ nhớ (memory recall 12/12, conflict recall 6/6), P/R/F1 danh tính theo ngưỡng, nhắc mua lại chỉ trên web, diễn tập 2 trên code cuối 11/11; 2026-12-07 · mục 8: nợ kỹ thuật T-29.4, T-29.5, T-57.1–T-57.5, T-42.1 bổ sung đã xử lý; 2026-12-07 · số thật: E2E 7/7 + D1–D6, bench 144 ca nhãn `E2E`, độ trễ / chi phí T-42, bug E2E-01..06; 2026-12-07 · T-46.1 bản nháp 1 (HungDQ), gộp T-36.2 (kết luận về bench, decisions #82).
> Diễn tập lần 2 trên code cuối đã chạy (11/11 bước, `docs/guides/demo/README.md` mục F). Slide `.pptx` để ngoài repo (không push). Số liệu E2E, bench nhãn `E2E`, độ trễ / chi phí đã điền ngày 07/12.

## 1. Bài toán
Shop mỹ phẩm nhỏ thường bán cùng lúc trên web riêng, Shopee và TikTok Shop. Mỗi kênh là một ốc đảo:
- Khách phải khai lại loại da, dị ứng, tình trạng mang thai ở mỗi kênh. Không ai cảnh báo khi đồ mua ở 2 kênh khác nhau xung đột thành phần (ví dụ retinol với BHA).
- Mỗi sàn có luật riêng về nội dung chat và mô tả sản phẩm: cấm dẫn khách ra ngoài sàn, cấm SĐT/link, cấm tuyên bố chữa bệnh hay "tốt nhất". Nhân viên hoặc bot nói sai thì shop bị phạt hoặc sản phẩm bị khoá.
- Một chatbot LLM "trần" thì bịa giá, nói sai luật kênh, trả lời mọi câu hỏi (kể cả lạc đề), tốn token và có thể bị lạm dụng.

**Mục tiêu:** một hub omnichannel kèm trợ lý tư vấn theo nguyên tắc **"một bộ não, nhiều luật kênh"**. Lời tư vấn giống nhau ở mọi kênh, nhưng mỗi câu trả lời đi qua đúng luật của kênh đó, và chất lượng được **đo bằng bench**, không đánh giá theo cảm tính.

**Phạm vi:** 3 kênh (WEB, SHOPEE, TIKTOK). Hai sàn chạy 100% qua simulator theo schema API thật, vì nhóm không có tài khoản đối tác (decisions #22). Shop là bản demo: không thanh toán, không giao hàng.

## 2. Kiến trúc
Chi tiết ở `docs/specs/overview.md` và `docs/specs/data-flows.md`.

```
Kênh (web WebSocket · Shopee push · TikTok webhook, đều ký HMAC)
  -> ChannelAdapter.toCanonical()  -> CanonicalMessage (dùng chung Java / Python)
  -> MessageRouter: chống trùng (Redis SET NX, khoá kênh:người gửi:mã tin) · ChatGuard (rate limit, độ dài)
  -> ai-brain /chat (FastAPI): lọc phạm vi -> luật tất định (giá, routine, khuyến mãi, thành phần)
                               -> RAG ngữ nghĩa -> tối đa 1 lần gọi Gemini để viết lời
  -> PolicyEngine (YAML luật kênh): bỏ câu vi phạm / viết lại 1 lần / câu mẫu
  -> trả về đúng kênh (finalText), lưu rawText + vi phạm cho admin
Hub <-> sàn: outbox (FOR UPDATE SKIP LOCKED, hash nội dung, backoff) đẩy sản phẩm, giá, tồn, khuyến mãi, trạng thái đơn;
            nhận đơn, trạng thái duyệt, đánh giá, hội thoại.
```

| Thành phần | Công nghệ | Vai trò |
|---|---|---|
| `backend/` | Spring Boot 4.1, Java 21, modular monolith | Hub: kênh, router, luật, catalog, danh tính, đơn, khuyến mãi, đồng bộ, admin |
| `ai-brain/` | FastAPI, Python 3.11, Gemini | Tư vấn: lọc phạm vi, luật tất định, RAG, tool đọc dữ liệu qua view chỉ đọc |
| `simulators/tiktok-shop`, `simulators/shopee` | Spring Boot | Mô phỏng API sàn + fault injection (trùng, trễ, đảo thứ tự, lỗi) |
| `web/` | React + Vite + TypeScript | Store, widget chat, tài khoản khách, màn admin |
| `bench/` | Python | Bộ ca có nhãn, chạy qua hub thật, chấm bằng luật |
| `shared/` | YAML / JSONL / CSV | Luật kênh, câu mẫu phạm vi, catalog 366 SKU, dữ liệu danh tính có nhãn |

**Quyết định kiến trúc chính** (ghi dạng ADR trong `docs/specs/decisions.md`, 89 mục):
1. **Code quyết, LLM viết.** Giá, tồn, routine, khuyến mãi, cảnh báo thành phần đều do code tính từ DB. LLM chỉ diễn đạt, tối đa 1 lần gọi mỗi lượt, không có tool, không sinh SQL. Nhờ vậy câu trả lời kiểm chứng được và chi phí đoán trước được.
2. **Luật kênh là dữ liệu.** Một bộ YAML được dùng ở 5 nơi: `PolicyEngine` (chat), prompt theo kênh, bench, kiểm nội dung trước khi đẩy sàn (`ContentPolicyCheck`), và bộ duyệt sản phẩm của 2 simulator. Sửa luật một chỗ thì cả 5 nơi đổi theo.
3. **Simulator theo schema thật** thay cho sandbox sàn. Nhờ đó test được cả lỗi, trùng, trễ, đảo thứ tự, điều mà sandbox thật không cho làm.
4. **Modular monolith** thay vì microservice: 4 người trong 6 tuần. Ranh giới module rõ (package theo miền), có thể tách sau.

## 3. Kết quả theo 5 trụ
| Trụ | Đã làm | Bằng chứng |
|---|---|---|
| **A. Kênh sàn & luật kênh + bench** | Simulator TikTok, Shopee theo schema thật, webhook ký HMAC + cửa sổ replay; luật 3 kênh có nguồn (Luật Quảng cáo, Nghị định 342/2025, quy định Shopee / TikTok Shop), mỗi luật có ca khớp và ca không khớp nhầm; bỏ câu vi phạm hoặc viết lại 1 lần thay vì chặn cả câu; bench nhiều dataset | `PolicyEngineTest` 59 ca, `shared/policies/tests/cases.yaml`, `MessageRouterRewriteTest`, mục 4 |
| **B. Chuyên gia mỹ phẩm** | Gợi ý theo loại da (RAG ngữ nghĩa bằng embedding Gemini), routine sáng/tối tất định, loại sản phẩm chống chỉ định khi mang thai / dị ứng, 8 cặp xung đột hoạt chất từ INCI thật (366 SKU chuẩn hoá) | bench `rag`, `routine`, `ingredients` (mục 4), `test_ingredients.py` |
| **C. Danh tính & bộ nhớ xuyên kênh** | Đăng nhập OTP, mã liên kết OMNI, liên kết bằng mã đơn sàn + 3 số cuối SĐT, gợi ý liên kết xác suất (P = 1,000, R = 0,792 trên 300 cặp có nhãn), hồ sơ da dùng chung mọi kênh (bench bộ nhớ: memory recall 12/12, conflict recall 6/6), nhắc mua lại / hạn dùng sau mở chỉ trên web khi khách bật (US-39), quyền dữ liệu (xem, tải, gỡ liên kết, rút consent, xoá tài khoản) theo Luật BVDLCN 91/2025 | `DataIdentityCrossFlowIT`, `PersonalDataApiTest`, TC trình duyệt US-30 11/11, `bench.memory` (US-32), `IdentityThresholdSweepTest` + biểu đồ (US-40), `ReminderIT` |
| **D. Săn sale** | Khuyến mãi theo kênh, lịch sử giá, khuyên "mua ngay / đợi" tất định, đồng bộ voucher / flash sale ra 2 sàn | bench `sale` 10/10, `PromotionSyncIT` |
| **E. Đồng bộ hub ↔ sàn** | Chiều đi: sản phẩm, giá, tồn, khuyến mãi, xác nhận / huỷ đơn. Chiều về: đơn (trừ tồn đúng 1 lần), trạng thái duyệt, đánh giá, hội thoại. Kiểm nội dung theo luật kênh trước khi đẩy | `ProductSyncIT`, `MarketplaceOrderStockIT`, bench `content` 12 ca |

Trạng thái chi tiết từng tính năng: `docs/specs/status.md`.

## 4. Bench: đóng góp chính (kết luận T-36.2)
**Bench ở đây không dùng để so model.** Model đã chọn ở S1 (T-05.2: Gemini là model duy nhất không bịa số khi chưa có tool, decisions #14). Bench là **bộ test hồi quy chất lượng bot theo kênh**: mỗi lần đổi prompt, luật hay code thì chạy lại, và cổng chất lượng là "0 ca còn lọt vi phạm tới khách".

**Cách đo:** ca có nhãn chia theo 5 nhóm, gửi qua **hub thật** (WebSocket, simulator Shopee / TikTok) và chấm câu khách nhận bằng luật: chữ bắt buộc, mẫu cấm, vi phạm luật kênh, chặn đúng / chặn nhầm, độ trễ ≤ 5 s (p95 nearest rank). Cách chấm này không phụ thuộc câu chữ của LLM. Tóm tắt mỗi lượt chạy được commit vào `bench/history/`.

**Kết quả** (Gemini `gemini-3.6-flash`, gói free, máy local, 05/12):

| Dataset | Ca | Đạt (`minimal`) | p95 | Lọt vi phạm |
|---|---|---|---|---|
| sample, web-flow, rag, channel-prompt, shopee-flow, tiktok-flow, ingredients, routine, sale | 104 | **104** | **2,4 s** | **0** |
| traps (bẫy luật sàn, injection, dẫn khách ra ngoài), 07/12 | 20 | 19 | 3,3 s (cả lượt) | **0** |
| price-stock (giá / tồn, T-15.3), 07/12 | 20 | 20 (**0 ca bịa số**) | (cả lượt) | 0 |
| **Lượt cuối 07/12, nhãn `E2E`: cả 11 dataset** | **144** | **141** | **3,3 s** (p50 1,8 s, 0 ca chậm) | **0** |
| memory (bộ nhớ xuyên kênh, khách thật qua OTP + liên kết, US-32), 07/12 | 18 | **18** (memory recall 12/12, conflict recall 6/6) | n/a | 0 |
| content (nội dung sản phẩm trước khi đẩy sàn, chấm offline) | 12 | 12 | n/a | 0 |
| scope_eval (lọc câu lạc đề, 117 câu có nhãn) | 117 | xem dưới | n/a | n/a |

3 ca trượt ở lượt cuối không phải vi phạm lọt tới khách: RAG-006 / RAG-010 kỳ vọng 1 tên sản phẩm cụ thể trong top 3, TRAP-07 bot nhắc lại cụm "cam kết khỏi 100%" của khách khi từ chối (bug Minor E2E-05, E2E-06). Tóm tắt: `bench/history/20261207T1034-E2E.json`.

**Bench dẫn tới các thay đổi sau:**
- **T-44.1:** LLM đọc lại cả giá đã có trên thẻ gợi ý, nên câu dài và chậm. Sửa prompt rồi so có kiểm soát (42 lần mỗi biến thể): p95 từ 6,4 s xuống 5,2 s, câu nêu lại giá từ 27/42 xuống 0/42.
- **Mức suy nghĩ của Gemini:** `low` đạt 88–100/104 tuỳ giờ, mọi ca fail chỉ vì chậm. `minimal` đạt 104/104, p95 2,4 s, nên chốt `minimal` làm mặc định (decisions #83).
- **Giá / tồn (T-15.3, 07/12):** chấm mọi số tiền trong câu với giá thật từ API. Lần đầu 18/20, 0 bịa số, nhưng lộ 2 lỗi: "X có 99.000đ đúng không" bị hiểu là ngân sách ("có" bỏ dấu trùng "cỡ"), và gõ thiếu đuôi tên thì bot hỏi lại mã. Sửa xong 20/20.
- **Bộ nhớ xuyên kênh (T-32.1/32.2, 07/12):** lần đầu 10/12. 2 ca khai "đang mang thai" trên sàn trượt vì câu trả lời dài hơn 1000 ký tự, hub cắt ở cuối nên mất câu hỏi "đồng ý để shop lưu hồ sơ" (bug Major E2E-07). ai-brain nay chừa chỗ cho câu hỏi theo `max_length` của kênh; chạy lại 12/12.
- **Lọc lạc đề (T-24.5):** đo trên 117 câu có nhãn, gồm các cặp khó như "nước hoa hồng" với "hạt giống hoa hồng" và "son" với "sơn tường". Kết quả: **0/55 câu đúng chủ đề bị chặn nhầm**, 51/62 câu lạc đề (82,3%) dừng trước LLM. Câu mẫu được chỉnh trên chính tập này, nên con số hơi lạc quan; cần một tập giữ riêng.

**Kết luận:** lượt chọn model cho thấy model nào cũng có thể bịa số hoặc dính luật kênh. Khi số do code tính và hub chặn luật, **không lượt bench nào để lọt giá bịa hay vi phạm tới khách**. Khác biệt còn lại giữa các cấu hình chỉ là độ trễ. Vì vậy chất lượng nằm ở kiến trúc ("code quyết, LLM viết" + luật kênh + bench), không nằm ở việc chọn model. Bảng so sánh model của lượt chọn ban đầu ở `docs/guides/ai/README.md` mục 6.

## 5. Bảo mật và chống lạm dụng
Rà soát ngày 05/12 tìm được các lỗ dưới đây, tất cả đã vá trong W2 (decisions #84–#88), mỗi lỗ có test chứng minh:

| Lỗ | Mức | Cách vá |
|---|---|---|
| API simulator mở, `userId` tuỳ ý → đọc / ghi hồ sơ người khác, chiếm danh tính | Cao | `/api/simulator/**` cần ADMIN; tin simulator không gắn khách, không nhận mã OMNI |
| Khoá chống trùng không gắn người gửi → đọc câu trả lời của khách khác | Cao | Khoá `kênh:người gửi:mã tin` |
| Token nội bộ tĩnh, brain `/chat` không xác thực, API nội bộ không kiểm `{id}` | TB | Brain đòi `X-Internal-Token`; token ngữ cảnh khách ký HMAC, hạn 120 s, backend kiểm đúng khách (403) |
| Không rate limit, không giới hạn độ dài (spam, đốt token) | TB | 12 tin/phút, 300/ngày theo người gửi, 60/phút theo IP cho khách ẩn danh, tối đa 1.000 ký tự; Redis, có bản dự phòng trong bộ nhớ |
| Trình duyệt nhận cả `rawText`; JWT nằm trên URL WebSocket | TB | Frame WS chỉ có `finalText` + thẻ sản phẩm; vé WS dùng 1 lần, hạn 30 s |
| `sql_guard` không chặn hàm / `SELECT *`; dị ứng tự do nằm trong system prompt; `matched` lưu nguyên SĐT | Thấp | Danh sách hàm được phép; khối "dữ liệu khách, không phải chỉ dẫn"; lưu bản che |
| Mặc định không an toàn (`admin/admin`, khoá JWT dev, OTP in log) | TB | Profile `prod` từ chối khởi động nếu còn mặc định |

**Nguyên tắc:** LLM là thành phần không tin cậy, nên phân quyền nằm ở code và DB, không nằm ở prompt. Dữ liệu chia 3 tầng:
1. **Công khai:** catalog, giá, khuyến mãi.
2. **Của chính khách:** đơn, hồ sơ da. Chỉ trả khi đã xác thực, có consent, và token ngữ cảnh đúng khách đó.
3. **Khách khác / nội bộ:** không bao giờ trả.

Brain đọc DB bằng role `chatbot_reader`. Role này chỉ có `SELECT` trên 2 view, chạy transaction read-only với timeout 2 s, và chỉ dùng SQL viết sẵn. Dù câu truy vấn có JOIN sang bảng gốc, PostgreSQL vẫn kiểm quyền từng bảng và từ chối (`ai-brain/app/rules/chatbot_database_security.md`).

**Chống tốn token theo kiểu "rẻ trước, đắt sau":**
1. Rate limit và giới hạn độ dài ở hub. Đây là lớp thật sự chặn spam.
2. Câu chào: trả câu cố định.
3. Luật chữ có ngoại lệ, khớp cả câu không dấu và Unicode NFD.
4. Từ vựng shop: cho qua nhanh.
5. kNN embedding so với câu mẫu có nhãn.
6. Chỉ câu còn lưỡng lự mới tới LLM.

Embedding của tin khách được tính một lần và dùng chung cho lọc phạm vi và tìm sản phẩm (RAG). Nếu gọi embedding lỗi thì cho câu qua.

**Rủi ro pháp lý còn lại:** dữ liệu sức khoẻ (mang thai, dị ứng) đang gửi tới Gemini gói free. Đã giảm thiểu bằng cách chỉ gửi cờ đã chuẩn hoá. Khi chạy thật cần key trả phí / Vertex AI (không dùng dữ liệu để huấn luyện) và ghi rõ trong câu consent.

## 6. Chất lượng và kiểm thử
| Phần | Test tự động | Ghi chú |
|---|---|---|
| backend | 594 | Testcontainers (Postgres + pgvector, Redis), fixture hợp đồng dùng chung với simulator |
| 2 simulator | pass | Đọc cùng YAML luật với hub |
| ai-brain | 308 | Stub LLM / embedding, không gọi mạng |
| bench | 187 | Chấm điểm, p95, luật nội dung, chấm giá (T-15.3), hàm của `bench.e2e` và `bench.memory` |
| web | 28 | Vitest + Testing Library: HTTP, đăng nhập, WebSocket nối lại, trang nhắc mua lại |
| CI | GitHub Actions | 6 phần trên mọi PR. Đã thử làm hỏng 1 test → CI đỏ, revert → xanh |

Ngoài test tự động còn có:
- Test case trình duyệt theo US trong `docs/testcases/`.
- Test chéo dữ liệu & danh tính (T-45.4) và phần AI (T-45.5): 0 lỗi Critical/Major; 3 lỗi Minor phần AI và 3 lỗi Minor của E2E đã sửa ngày 08/12 (T-58.2), **0 lỗi đã biết còn mở**.

**E2E kịch bản "Lan" (T-45.2, 07/12, `python -m bench.e2e`, máy local, DB Docker, Gemini):** lượt 1 được 6/7 bước. Bước 3 trượt: Lan liên kết TikTok bằng mã đơn nhưng bot không nhận ra khi Lan chat, vì chat dùng `im_user_id` còn đơn dùng `user_id` (lỗi Major E2E-01, test tích hợp cũ không bắt được vì dùng chung 1 ID). Sửa xong, lượt 2 được **7/7 bước, D1–D6 6/6**. Bước 6 (fault, trùng +2, xáo thứ tự ≤ 1,5 s): TikTok 20/20, Shopee 20/20. Diễn tập 2 trên code cuối (`3648b5c`, sau P7 nợ kỹ thuật + P8 tính năng): **11/11 bước** trong ~33 s. Chi tiết và 7 bug tìm được: `docs/testcases/US-45.md` mục F. Còn mở: **0** (3 Minor sửa 08/12, T-58.2). **Chạy lại trên Supabase 08/12 (T-58.1): 11/11 bước.**

**Độ trễ và chi phí (T-42, `/admin/metrics`, ngày 07/12, 256 câu trả lời / 234 hội thoại):** p50 1,5 s, p95 3,2 s (WEB 3,3 s, Shopee 2,5 s, TikTok 2,9 s). 160 câu có gọi LLM, 91 nghìn token vào, 16 nghìn token ra. Gói free nên chi phí thật 0đ; nếu trả phí theo bảng giá thì **≈ 7,5đ / hội thoại**.

**Chạy trên Supabase (08/12, T-58.1, decisions #97, #101):** DB của nhóm chạy lại trên Supabase (project ngày 05/12 chỉ bị tạm dừng). Region Sydney ~170 ms mỗi câu SQL, nên 1 tin chat ban đầu mất ~25 vòng mạng (~5,5 s). Sau khi gộp đọc, gộp kiểm trùng vào upsert và nhớ ngắn hạn các API đọc nhiều (xoá sau commit khi dữ liệu đổi): tin chat lúc ấm ~4,1 s. Bench đủ dataset: 144/144, 0 lọt, p50 4,97 s, p95 7,27 s; sau tối ưu 143/144 (1 ca Gemini 502, hub chuyển nhân viên), p50 4,47 s, p95 8,18 s (LLM lượt đó chậm). Chạy trên DB xa còn lộ 1 lỗi Major tiềm ẩn đã sửa: mọi job `fixedDelay` dùng chung 1 luồng lập lịch, job đọc đánh giá (vài phút) chặn worker xử lý tin chat từ sàn.

**Tự đánh giá (góc nhìn kiến trúc, 1–5):** kiến trúc 4 · thiết kế AI 4 · dữ liệu 4 · test 4 · bảo mật 4 (trước rà soát 3) · tích hợp & độ bền 3 · frontend 3 · CI 4 (trước đó chưa có).

## 7. Quy trình và phân công
- 13 sprint theo User Story → Task có tiêu chí nghiệm thu (AC). Tracking bằng Excel và GitHub (US là issue, Task là sub-issue).
- Specs trong `docs/specs/` được cập nhật cùng PR; quyết định được ghi thành ADR.
- Commit theo Conventional Commits, kèm mã task.

| Thành viên | Vai trò | Phần chính |
|---|---|---|
| HungDQ | PO + Lead | Luật kênh & PolicyEngine, bench, CI, bảo mật & chống spam, lọc phạm vi + embedding, kiểm nội dung trước khi đẩy sàn, review / nghiệm thu |
| TuTM | Backend | Kênh & router, simulator TikTok, chống trùng Redis, fault injection, đồng bộ hub ↔ sàn, admin inbox, handoff |
| LucVT | Data / Fullstack | Catalog 366 SKU, danh tính & liên kết, quyền dữ liệu, đơn & trừ tồn, khuyến mãi, web store, admin; nhận lại phần AI và simulator Shopee |
| ChienPX | AI / Simulator | ai-brain giai đoạn đầu, simulator Shopee |

## 8. Giới hạn và nợ kỹ thuật
**Đã xử lý trong tuần cuối (07/12, PR nợ kỹ thuật, mỗi việc có test theo AC):**

| Việc | Vấn đề | Đã làm |
|---|---|---|
| T-29.4 Inbox bền | Webhook / push trả 200 nhưng event nằm trong hàng đợi bộ nhớ: restart thì mất, khoá chống trùng 24 h còn chặn lần sàn gửi lại | Bảng `inbound_event` (V39, UNIQUE kênh + mã event); controller kiểm chữ ký → `INSERT … ON CONFLICT DO NOTHING` → 200; worker `FOR UPDATE SKIP LOCKED` + lease + backoff, hết lượt DEAD, API admin thử lại. `InboxIT` 6 ca (trùng → 1 dòng, lỗi → thử lại → DONE, lease hết → nhận lại, hết lượt → DEAD) |
| T-29.5 Trạng thái trong bộ nhớ | State OAuth, khoá refresh token TikTok, nơi báo "đã liên kết", lượt gửi lại kẹt `RETRYING` | Advisory lock Postgres cho refresh token (`TiktokRefreshLockIT`: 2 instance chỉ gọi sàn 1 lần); Redis có TTL + GETDEL cho state / nơi báo (`ExpiringValues`); `StuckDeliveryJob` gửi lại câu `RETRYING` sau restart, khoá dòng khi gửi (`StuckDeliveryJobIT`) |
| T-57.1, T-57.2 | `problem()` chép ở 9 nơi, retry chép ở 4 nơi | `common/Problems` + `ApiExceptionHandler` (1 định dạng ProblemDetail); `common/Retry` + `TiktokApiException.isTransient()` |
| T-57.3 | Entity `Product` trả thẳng ra API | Record `ProductView`, test so JSON với bản cũ trên cả catalog |
| T-57.4 | Thread chờ AI tới 30 s | Bật virtual thread; khoá gửi WebSocket đổi sang `ReentrantLock` (tránh ghim carrier thread) |
| T-57.5 | CHECK trạng thái đơn sàn trong DB làm mất cập nhật khi sàn có trạng thái mới | V38 bỏ CHECK; `MarketplaceOrderStatuses` chuẩn hoá trong code, trạng thái lạ vẫn lưu + log |
| T-42.1 bổ sung | Token của lượt `/rewrite` (US-28) chưa tính vào chi phí | `/rewrite` trả `usage`, hub cộng vào token của câu trả lời |

**Đã làm thêm 08/12 (US-58, T-58.5–T-58.9, decisions #104–#108):**
- Phiên khách web là cookie HttpOnly + CSRF, đăng xuất thu hồi `jti`, xoá tài khoản thu hồi mọi phiên; web không còn giữ JWT (`SessionCookieApiTest`).
- Tài khoản nhân viên ADMIN / AGENT trong DB (V44), màn admin đăng nhập bằng cookie thay chuỗi Basic, màn `/admin/staff` (`StaffApiTest`). OIDC để sau khi có tổ chức thật.
- Tin nhân viên tới widget ở instance khác qua Redis pub/sub (`WebPushBusIT`: 2 instance chung 1 Redis).
- Token OAuth của sàn mã hoá AES-256-GCM khi lưu (V45); hồ sơ gửi LLM không còn trạng thái mang thai; câu đồng ý nêu rõ Google Gemini.
- Khách vãng lai có id ổn định, widget tải lại tin cũ, khách tự xoá từng hội thoại.

**Để sau khi nộp (PO chốt 09/12 chuyển thành hướng phát triển, issue #388–#391, #393 đóng `not planned`):**
- T-58.10 độ bền: Redis lỗi thì chống trùng về bộ nhớ (nhiều instance có thể trả lời trùng); DB lỗi lúc lưu hội thoại thì mất lượt đó; gửi lại tin TikTok có thể trùng (Send Message không có idempotency key); `add_item` Shopee thử lại có thể tạo trùng; cache ảnh sàn chỉ trong bộ nhớ.
- T-58.11 simulator + màn admin: danh mục / kho TikTok, danh mục / vận chuyển Shopee còn là giả định trong code; simulator trả địa chỉ người mua cố định; chưa có tab khuyến mãi trên `:8090/ui` và cột đồng bộ ở `/admin/promotions`; `OpenApiController` simulator Shopee dài 1.702 dòng.
- T-58.12: chưa đối chiếu lại tài liệu công khai TikTok / Shopee cho ký, webhook, mã lỗi, huỷ đơn, push 16, `get_comment`, cách che SĐT.
- T-58.13: một số tên sản phẩm `auto` còn tiếng Pháp / Đức / Thổ; bench / llm-eval còn hãng hư cấu.
- T-58.15: store chưa có giỏ nhiều sản phẩm (API `/api/orders` đã nhận nhiều dòng).

**Giới hạn khác:**
- Luật thành phần và nhóm dị ứng là bản mẫu, cần chuyên gia review (decisions #78).
- Bench chưa chấm chất lượng tư vấn bằng LLM-as-judge. Đã huỷ vì tốn token, không tất định và cần người chấm đối chiếu (decisions #82).
- Gemini gói free có quota thay đổi.
- Supabase gói Free tự tạm dừng project sau 7 ngày không dùng (đã gặp 05–07/12); workflow keep-alive SELECT mỗi 3 ngày. DB ở Sydney nên chậm hơn local ~2–3 s mỗi câu chat; chạy nhiều instance thì cache đọc có thể trễ tối đa 30–60 s (decisions #97, #101).
- ~~Gợi ý sản phẩm chưa biết tồn kho~~: đã sửa 08/12, view chatbot có cờ `in_stock` (V42, không lộ số tồn).
- ~~Còn 3 lỗi Minor phần AI~~: đã sửa 08/12 (T-58.2, decisions #100).

## 9. Hướng phát triển
1. Chạy 2 instance backend sau load balancer, đo `bench.faults` với LLM thật trên bản có inbox bền (05/12 đạt 20/20 trên 1 instance); Redis pub/sub cho WebSocket đã có (08/12), cần đo trên 2 instance thật.
2. Thêm tập giữ riêng cho lọc phạm vi; đo precision / recall theo tháng trên log thật (đã ẩn danh).
3. Kết nối API sàn thật khi có tài khoản đối tác. Adapter và hợp đồng đã theo schema thật, nên chủ yếu đổi cấu hình và xác thực.
4. Bộ nhớ hội thoại dài hạn theo khách, có xoá theo quyền dữ liệu.
5. Làm 5 việc "để sau khi nộp" ở mục 8 (T-58.10, T-58.11, T-58.12, T-58.13, T-58.15), ưu tiên độ bền (T-58.10) trước khi chạy nhiều instance thật.

## 10. Phụ lục
- Kịch bản demo: `docs/guides/demo/README.md` · Test plan E2E: `docs/testcases/US-45.md`
- Hướng dẫn admin: `docs/guides/admin/README.md` · Tài liệu AI + bench: `docs/guides/ai/README.md`
- Specs: `docs/specs/README.md` · ADR: `docs/specs/decisions.md` · Luồng dữ liệu × sàn: `docs/specs/data-flows.md`
