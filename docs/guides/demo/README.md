# Kịch bản demo OmniAI (≤ 15 phút)

> Cập nhật: 2026-12-09 · cảnh 5b: thanh "Đăng nhập như" + ô gửi mã OMNI ở 2 simulator; cảnh 5b: cùng 1 khách trên 3 kênh, "tạo đơn mua cho tôi" ở TikTok lên đơn sản phẩm đã hỏi ở Shopee (US-59); 2026-12-08 · mục A, E: chạy trên Supabase (decisions #97), bước làm ấm, dự phòng DB local; 2026-12-07 · mục F diễn tập 2 trên code cuối (11/11); 2026-12-07 · T-46.2 (HungDQ). Dựa trên `docs/guides/ai/README.md` mục 4, `docs/guides/admin/README.md`, kịch bản "Lan" (`docs/testcases/US-45.md`).
> Diễn tập: ghi kết quả ở mục F (AC: diễn tập 2 lần).

## A. Chuẩn bị (trước giờ demo 30 phút)
1. Docker Desktop chạy (Redis + DB của simulator Shopee); `.env` có `LLM_API_KEY`, cùng `INTERNAL_API_TOKEN` cho backend và ai-brain, `LLM_THINKING_LEVEL=minimal`, `OTP_SENDER=log`, `SPRING_PROFILES_ACTIVE=supabase` + `SUPABASE_DB_*`, `CHATBOT_DB_URL` trỏ pooler, `SUPABASE_URL=https://<project-ref>.supabase.co` (DB và ảnh trên Supabase, decisions #97).
   - Supabase gói Free tự dừng sau 7 ngày không dùng: trước demo mở dashboard kiểm project đang chạy (dừng thì bấm Restore, chờ ~2 phút). Workflow keep-alive chạy 3 ngày/lần.
   - Không vào được Supabase: để trống `SPRING_PROFILES_ACTIVE`, dùng 2 URL local của ai-brain, ảnh local (`python tools\catalog\local_images.py fetch`, `SUPABASE_URL=http://localhost:8093`, decisions #92).
2. `tools\systembat\run-all.bat`; kiểm `http://localhost:8080/actuator/health`, `http://localhost:8000/health`. Gửi 1 tin chat thử trên store để **làm ấm** (tin đầu sau khởi động mất ~10 s vì mở kết nối tới Supabase; các tin sau ~4 s).
3. `python -m bench.seed_sale` (khuyến mãi mẫu). Ủy quyền TikTok 1 lần (`/api/admin/channels/tiktok/authorize`).
4. Mở sẵn các tab: store `:5173`, `/account/profile`, `/account/link`, simulator Shopee `:8091/ui`, simulator TikTok `:8090/ui`, `/admin/conversations`, `/admin/products`, `/admin/policy`.
5. Chạy trước 1 lượt bench để có số: `run-bench.bat --dataset datasets --history Demo`.

## B. Mạch kể chuyện (1 phút)
"Shop mỹ phẩm bán 3 kênh. Mỗi kênh một ốc đảo: khách khai lại loại da, không ai cảnh báo đồ mua ở 2 kênh xung đột, và bot nói sai luật sàn thì shop bị phạt. OmniAI là **một bộ não, nhiều luật kênh**: tư vấn giống nhau ở mọi kênh, nhưng mỗi câu trả lời đi qua luật của đúng kênh, và chất lượng được đo bằng bench."

## C. Các cảnh (12 phút)
| # | Phút | Cảnh | Làm gì | Nói gì (ý chính) |
|---|---|---|---|---|
| 1 | 0:00 | Web, khách mới | Đăng nhập OTP (mã in ở log backend), khai hồ sơ "da dầu, mụn, đang cho con bú"; chat "serum cho da dầu mụn" | Gợi ý có thẻ sản phẩm thật, giá từ DB; nhắc hỏi bác sĩ, tự loại retinoid. Giá và routine do code quyết, LLM chỉ viết lời |
| 2 | 2:00 | Lọc câu lạc đề | Chat "có bán hạt giống hoa hồng không" rồi "nước hoa hồng có bán không" | Câu đầu bị từ chối không tốn LLM, câu sau được tư vấn. Bộ lọc nhiều tầng: luật chữ → từ vựng shop → embedding → LLM; đo 0/55 chặn nhầm, 82% câu lạc đề dừng trước LLM |
| 3 | 3:30 | Liên kết sang Shopee | Lấy mã OMNI ở `/account/link`, gõ mã trong `:8091/ui`, xác nhận trên web | Liên kết chỉ khi khách đồng ý (Luật 91/2025); bot tự báo "đã liên kết" trong chat Shopee |
| 4 | 5:00 | Luật sàn | Trên Shopee hỏi "web có rẻ hơn không, cho mình xin zalo" | Câu trả lời không nhắc web/zalo, không link/SĐT: câu vi phạm bị bỏ bằng code hoặc viết lại 1 lần. Mở `/admin/conversations`: thấy rawText (AI nói gì) và finalText (khách nhận gì), luật đã bắt |
| 5 | 6:30 | Nhớ xuyên kênh + cảnh báo thành phần | Trên TikTok (`:8090/ui`) hỏi "dùng retinol chung với BHA đã mua được không" | Bot dùng hồ sơ khai ở web; cảnh báo xung đột từ INCI thật, gồm đồ đã mua ở kênh khác |
| 5b | 7:15 | Một khách, ba kênh: lên đơn từ chat | Ở 2 simulator chọn **Đăng nhập như: Lan** ở thanh trên cùng, dán mã OMNI lấy ở web `/account/link` vào ô "Gửi mã liên kết", xác nhận trên web; nhãn chuyển thành "✓ Đã liên kết OmniAI". Làm cho cả 2 sàn. Shopee `:8091/ui`: "CeraVe Foaming Cleanser giá bao nhiêu?". TikTok `:8090/ui`: "Tạo đơn mua cho tôi" → bấm thẻ đơn. Mở `/admin/identities` → khách Lan: "Sản phẩm quan tâm gần đây", "Xem hội thoại mọi kênh"; `/admin/orders` có đơn TikTok mới | Bot ở TikTok không được nói "bên Shopee" (luật sàn) nhưng vẫn biết Lan đang nhắm món nào nhờ hub nhớ sản phẩm quan tâm theo **khách**, không theo kênh. Câu tóm tắt đơn (giá TikTok, khuyến mãi đang chạy, phí ship, ngày giao) do hub ghép từ số thật rồi qua luật kênh; link đơn đi bằng thẻ đơn vì sàn cấm URL. Tạo đơn thay khách chỉ làm được trên simulator, sàn thật không có API này |
| 6 | 8:00 | Hub ↔ sàn | `/admin/products`: sửa mô tả thành "kem chống nắng tốt nhất" | Cột đồng bộ sàn báo Lỗi `no-absolute-claim`: hub chặn trước khi sàn khoá sản phẩm (Luật Quảng cáo). Sửa lại thì đẩy thành công |
| 7 | 9:30 | Bảo mật | Gọi API simulator không đăng nhập (Postman) → 401; gửi 15 tin liên tiếp → tin 13 "nhắn chậm lại" | Lỗ tìm được khi rà soát đã vá: endpoint simulator, chống trùng gắn người gửi, rate limit, token ngữ cảnh khách |
| 8 | 10:30 | Bench | Mở `bench/history/*-Demo.json` hoặc báo cáo mới nhất | Số theo kênh: còn lọt tới khách = 0, p95; bench là test hồi quy mỗi lần đổi prompt/luật |
| 9 | 11:30 | Quyền dữ liệu | `/account/data`: tải về, rồi xoá tài khoản | Khách tự xem/tải/xoá; đơn giữ nhưng ẩn danh |

## D. Câu hỏi hay gặp (chuẩn bị trả lời)
- *Vì sao không dùng API sàn thật?* Không có tài khoản đối tác; simulator theo schema thật + fault injection cho phép test cả lỗi, trùng, trễ (decisions #22).
- *Bench đo gì, sao tin được?* Ca có nhãn theo 5 nhóm, chấm bằng luật (không phụ thuộc câu chữ LLM), chạy lại mỗi lần đổi; lịch sử ở `bench/history/`.
- *Bot có lộ dữ liệu khách khác không?* LLM không có tool, không sinh SQL; DB role chỉ đọc 2 view; API dữ liệu khách cần token ngữ cảnh đúng khách, hạn 2 phút.
- *Chi phí token?* ≤ 1 lần gọi LLM mỗi lượt; câu lạc đề, chào hỏi, giá, routine, khuyến mãi không gọi LLM; rate limit theo người gửi.
- *Điểm yếu còn lại?* Xem mục "Nợ kỹ thuật" của báo cáo cuối (hàng đợi webhook bền, cookie HttpOnly, Redis pub/sub cho nhiều instance).

## E. Phương án dự phòng
- Gemini chậm / hết quota: chuyển `LLM_PROVIDER=groq` (cần key), hoặc trình chiếu video ghi trước và báo cáo bench đã lưu.
- Simulator lỗi: dùng `/admin/policy` (thử luật 3 kênh cùng lúc) để minh hoạ luật sàn.
- Supabase không vào được (bị dừng, mất mạng): đổi `.env` sang DB local như bước A.1 (tin chat ~1,5 s), chạy lại `run-all.bat`, ủy quyền TikTok và `resync` 2 sàn.

## F. Diễn tập
| Lần | Ngày | Thời lượng | Cảnh lỗi | Sửa |
|---|---|---|---|---|
| 1 | 07/12/2026 | ~25 s (chạy bằng `python -m bench.e2e`, không thao tác tay) | Cảnh 3 (TikTok): bot không nhận ra Lan sau khi liên kết bằng mã đơn | Sửa khoá danh tính TikTok (`c9cf8fd`, decisions #93); chạy lại 11/11 bước đạt (US-45 mục F) |
| 2 | 07/12/2026 | ~33 s (`python -m bench.e2e` trên code cuối `3648b5c`: V38–V41, inbox bền, nhắc mua lại; không thao tác tay) | Không có: 11/11 bước đạt (cảnh 1–4, 7 và D1–D6) | – (trước đó bench bộ nhớ bắt 1 lỗi câu hỏi lưu hồ sơ bị cắt trên sàn, đã sửa `179446c`) |
