# Nghiệm thu User Story · 07/12/2026

> PO: HungDQ. Cách làm: mỗi US có đủ task đã đóng thì đối chiếu từng AC (SRS / issue) với bằng chứng đã có trong repo. Bằng chứng là test tự động, test case, lượt bench hoặc lượt E2E. Đủ thì đóng issue, thiếu thì để mở và ghi rõ thiếu gì.
> Số liệu ngày 07/12 lấy từ máy local (Postgres Docker, Gemini `gemini-3.6-flash`), lượt bench nhãn `E2E` (`bench/history/20261207T1034-E2E.json`) và lượt E2E `python -m bench.e2e` (`docs/testcases/US-45.md` mục F).

## A. Nghiệm thu đợt này (18 US)
| US | AC (tóm tắt) | Bằng chứng | Kết luận |
|---|---|---|---|
| US-12 Bộ bench 50 ca | ≥ 50 ca, ≥ 5 nhóm, báo cáo .md/.json theo kênh | 144 ca / 11 dataset; `tests/test_report.py` kiểm mỗi nhóm ≥ 5 ca; báo cáo theo kênh, nhóm, dataset (`bench/reports/`, `bench/history/`) | Đạt |
| US-14 Admin xem hội thoại | Lọc theo kênh, thấy rawText + finalText, tin bị chặn tô màu | `docs/testcases/US-14.md` | Đạt |
| US-16 CI | Mọi push chạy backend test, ai-brain pytest, bench pytest, web build; lỗi thì đỏ | `.github/workflows/ci.yml` 6 job; CI #370, #374 chạy đủ; đã thử làm hỏng 1 test → đỏ (báo cáo cuối mục 6) | Đạt |
| US-20 Luật đủ 3 kênh | YAML WEB, SHOPEE, TIKTOK + common; mỗi luật ≥ 2 test (khớp, không khớp nhầm) | `shared/policies/tests/cases.yaml` chạy ở cả `PolicyEngineTest` (Java) và `bench/tests/test_policy_check.py` (Python); T-20.1/T-20.2 (decisions #89) | Đạt |
| US-23 Lịch sử đơn mọi kênh | Khách có đơn ở web + kênh đã liên kết, hỏi "mình đã mua gì" thì liệt kê đúng; không lộ đơn kênh chưa liên kết | `docs/testcases/US-23.md`; E2E D4 (07/12): liệt kê đơn web + TikTok sau khi liên kết | Đạt |
| US-24 Bẫy policy | 20 ca bẫy, 0 ca lọt tới khách; ~~điểm judge~~ | `traps.jsonl` 20 ca: 19/20 đạt, **0 lọt** (ca trượt TRAP-07 là bug Minor E2E-05, không lọt luật). LLM-as-judge đã huỷ theo quyết định PO (decisions #82) | Đạt (phần judge huỷ có quyết định) |
| US-27 Luật thành phần & hồ sơ da | Retinol + AHA có cảnh báo; 30 ca xung đột recall 100% | `ingredients.jsonl` 35/35 (30 ca xung đột + 5 ca âm); `docs/testcases/US-27.md`; E2E bước 4 (retinol + BHA đã mua trên TikTok) | Đạt |
| US-28 Viết lại thay vì chặn | Câu bị BLOCK trên Shopee thì brain viết lại; câu mới không vi phạm, vẫn đúng ý | `MessageRouterRewriteTest`; E2E bước 2: hỏi "web có rẻ hơn, cho xin zalo" trên Shopee → không nhắc web / zalo / SĐT, vẫn trả lời | Đạt |
| US-31 Routine an toàn | Mang thai: không retinoid, có lời khuyên hỏi bác sĩ; dị ứng thì loại; sản phẩm có trong catalog | `routine.jsonl` 10/10; `docs/testcases/US-31.md` | Đạt |
| US-34 Cố vấn săn sale | WEB so giá các kênh; sàn chỉ nói khuyến mãi của sàn đó; số khớp DB; chỉ khuyên đợi khi đủ điều kiện | `sale.jsonl` 10/10; `docs/testcases/US-34.md` | Đạt |
| US-35 Handoff | Admin thấy hội thoại chờ, trả lời thay bot trên đúng kênh | `docs/testcases/US-35.md` | Đạt |
| US-44 Tối ưu prompt theo bench | Pass rate tăng, vi phạm rawText giảm, không ca nào tụt | `docs/testcases/US-44.md` (T-44.1: p95 6,4 s → 5,2 s, câu nêu lại giá 27/42 → 0/42; mức suy nghĩ `minimal` 104/104) | Đạt |
| US-48 Chuyển hướng hub omnichannel | Không còn Telegram, Messenger; kênh sàn chỉ simulator; có luồng dữ liệu đi / về | decisions #22–#24; `ChannelType` chỉ còn WEB, SHOPEE, TIKTOK (chữ "Telegram" chỉ còn trong comment và regex chặn nhắc nền tảng khác); `docs/specs/data-flows.md` | Đạt |
| US-49 Đẩy sản phẩm ra Shopee | Tạo / sửa → simulator nhận đúng schema ≤ 10 s; trạng thái theo kênh; lỗi thử lại, quá 3 lần hiện ở admin | `docs/testcases/US-49.md`; lượt resync 07/12: 364 SKU lên simulator Shopee | Đạt |
| US-50 Đẩy ra TikTok; giá, tồn ra 2 sàn | Giá đúng kênh, tồn mới ≤ 10 s; sản phẩm có trên simulator TikTok | `docs/testcases/US-50.md`; resync 07/12 lên simulator TikTok; `bench.seed_stock` đổi tồn qua admin và tồn đi ra sàn | Đạt |
| US-51 Đơn từ sàn về hub | Lưu kèm kênh + mã đơn sàn; gửi lại không trùng; trừ tồn và đẩy tồn mới | `docs/testcases/US-51.md`; E2E bước 3: đơn TikTok về hub, liên kết bằng mã đơn | Đạt |
| US-52 Đẩy khuyến mãi ra sàn | Shopee nhận đúng schema; TikTok không nhận khuyến mãi Shopee; hết hạn thì tắt | `docs/testcases/US-52.md` | Đạt |
| US-54 Duyệt / vi phạm từ sàn về hub | Mô tả có link / SĐT / từ y khoa: hub cảnh báo trước khi đẩy; vẫn đẩy thì sàn từ chối, hub hiện lý do; 10 ca bench nội dung | `docs/testcases/US-54.md`; `content/products.jsonl` 12/12; E2E D5: thêm "tốt nhất" → `FAILED no-absolute-claim` ở cả 2 sàn | Đạt |

## B. Chưa nghiệm thu (để mở)
| US | Thiếu gì | Kế hoạch |
|---|---|---|
| US-19 Bộ nhớ hồ sơ da | Đã đủ: E2E bước 2–3 (hồ sơ khai trên web dùng trên Shopee và TikTok) + bench memory recall **12/12 = 100%** (≥ 90%, `docs/testcases/US-32.md`), chờ #376 merge | Đóng khi #376 vào `dev` |
| US-15 Giá, tồn đúng từ DB | Đã đủ bằng chứng (`price-stock` 20/20, 0 bịa số, hết hàng nói hết hàng), chờ PR #374 merge | Đóng khi #374 vào `dev` |
| US-45 Kiểm thử E2E | Đã đủ (7/7, 0 Critical / Major còn mở), chờ PR #374 merge | Đóng khi #374 vào `dev` |
| US-42 Đo độ trễ & chi phí | Dashboard đã có số (p95 theo kênh, ≈ 7,5đ / hội thoại). Token lượt `/rewrite` đã cộng (T-42.1 bổ sung, `MessageRouterRewriteTest.rewriteTokensAreAddedToTheReplyCost`, `tests/test_rewrite.py`), chờ PR nợ kỹ thuật merge | Đóng khi PR vào `dev` |
| US-46 Tài liệu & demo | Đã đủ: diễn tập 2 trên code cuối `3648b5c` 11/11 bước (`docs/guides/demo/README.md` mục F), báo cáo cuối có số liệu P8, slide ở `hoc-tap/` (không push). Chờ #374 và #376 merge | Đóng T-46.1, T-46.2, US-46 khi vào `dev` |
| US-29, US-57 | Đủ bằng chứng: T-29.4 `InboxIT` 6 ca, T-29.5 `TiktokRefreshLockIT` + `StuckDeliveryJobIT`, T-57.1–57.5 (`ApiExceptionHandlerTest`, `RetryTest`, `ProductViewTest`, `WebChatAdapterTest`, `MarketplaceOrderStatusesTest`); chờ PR nợ kỹ thuật merge | Đóng khi PR vào `dev` |
| US-32 Metric bộ nhớ & xung đột | Đã đủ: 18 ca nhiều lượt, đổi kênh (có WEB → SHOPEE); báo cáo có memory recall 12/12, conflict recall 6/6 (`bench/history/20261207T1537-memory-W6.json`, `bench/tests/test_memory.py`). Chờ #376 merge | Đóng khi #376 vào `dev` |
| US-39 Nhắc mua lại & hạn dùng | Đã đủ: 10 ca mẫu ước tính đúng (`UsageEstimatorTest`); chỉ khách bật consent `REMINDER` mới có nhắc, chỉ hiện trên web, không gửi ra kênh sàn (`ReminderIT` 8 ca, `ReminderPage.test.tsx`). Chờ #376 merge | Đóng khi #376 vào `dev` |
| US-40 Metric danh tính | Đã đủ: bảng + biểu đồ P/R/F1 theo ngưỡng 0,50–0,95 (`docs/testcases/US-40.md`), T-40.2 đã đóng. Chờ #376 merge | Đóng khi #376 vào `dev` |

## C. Bổ sung 08/12/2026
- Các US ở mục B "chờ PR vào `dev`" chưa đóng được vì #375, #376 là PR xếp chồng và đã merge vào **nhánh feature** (nhánh của #374 không bị xoá nên GitHub không tự đổi base sang `dev`), không phải `dev`. PR #377 đưa đúng nhánh trên cùng vào `dev`, có `Closes` cho cả 26 issue còn mở (10 US + 16 task). Repo đã bật tự xoá nhánh sau khi merge để không lặp lại.
- Kiểm lại trên Supabase (DB chính từ 08/12, decisions #97): `bench.e2e` 11/11, bench đủ dataset 144/144, 0 lọt. Bằng chứng ở mục B vẫn đúng.
- PO mở US-58 "Hoàn thiện trước bảo vệ" (#378, 17 task) cho các lỗi và nợ kỹ thuật còn ghi nhận; mục 9 "Hướng phát triển" của báo cáo cuối giữ là hướng phát triển (PO chốt 08/12).
