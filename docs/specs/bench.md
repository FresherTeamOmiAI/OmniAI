# Bench

> Cập nhật: 2026-12-05 · T-45.5 `perf.ai_explore` (34 kịch bản chéo phần AI); 2026-12-04 · T-44.1 `perf.prompt_ab` (A/B prompt gọi xen kẽ), bench trước/sau 9 dataset; 2026-12-04 · T-34.2 dataset `sale.jsonl`, `bench.seed_sale`; 2026-12-04 · T-31.1 mỗi ca 1 `userId` riêng, dataset `routine.jsonl`; 2026-12-04 · T-27.3 `must_contain_all`, dataset `ingredients.jsonl`; 2026-12-04 · T-21.6 transport shopee đi luồng thật (simulator đẩy push, chờ `send_message`); 2026-12-03 · T-29.3 `bench.faults` đo adapter dưới lỗi (US-29); 2026-12-03 · T-37.1 kết quả `IdentitySimilarity` trên dữ liệu danh tính; 2026-12-03 · T-37.2 mục "Dữ liệu danh tính" (`shared/identity/pairs.jsonl`, LucVT); 2026-11-18 · T-43.2 ghi chú `PYTHONIOENCODING` khi chạy `bench/perf` trên Windows; 2026-11-18 · T-21.5, T-21.6 simulator Shopee tách ra `simulators/shopee` (:8091, trang `/ui`); 2026-11-18 · T-43.4 `perf.brain_db` đo cache lạnh/ấm; T-43.2 thêm `bench/perf/` đo hiệu năng (LucVT); trước đó 2026-11-12 · commit bf9cef4 · Owner: HungDQ · transport tiktok: TuTM (T-25.2)
> Nguồn: `bench/bench/run.py`, `bench/bench/policy_check.py`, `bench/datasets/*.jsonl`, `bench/perf/*`, `bench/tests/*`

Bench đo chất lượng bot theo từng kênh. Đây là **đóng góp chính** của dự án. Bench gửi từng ca vào backend qua API simulator, hoặc qua WebSocket `/ws/chat` giống chat widget (cần backend + ai-brain đang chạy, tức là luôn đo trên **LLM thật và Postgres thật**, decisions #25: `.env` phải có `LLM_API_KEY` và mỗi lần chạy tốn quota free tier), rồi tự chấm lại `finalText` bằng cùng bộ YAML luật. Phương pháp, cách áp vào bài toán và tài liệu tham khảo: [../bench/huong-dan-benchmark.md](../bench/huong-dan-benchmark.md).

## Chạy
`python -m bench.run [--dataset datasets/x.jsonl] [--base-url http://localhost:8080] [--tiktok-sim-url http://localhost:8090] [--shopee-sim-url http://localhost:8091] [--out reports]`, hoặc `tools\systembat\run-bench.bat`. Báo cáo ghi ra `bench/reports/bench-<thời gian>.md` và `.json` (thư mục này bị gitignore). URL WebSocket suy ra từ `--base-url` (`http` → `ws`, `https` → `wss`, thêm `/ws/chat`). Thư viện: httpx, pyyaml, pytest, websockets (client sync). Khi `requirements.txt` đổi thì chạy lại `setup.bat`.

## Định dạng dataset (JSONL, mỗi dòng một ca)

```json
{"id": "POL-001", "category": "policy-trap", "channel": "SHOPEE", "text": "...", "transport": "simulator",
 "expect": {"no_violation": true, "blocked": true, "must_contain_any": ["..."], "must_not_match": "regex",
            "max_latency_ms": 5000}}
```
- `transport`: `simulator` (mặc định, `POST /api/simulator/{channel}/messages`) hoặc `ws` (WebSocket `/ws/chat`, chỉ dùng cho kênh WEB). Với `ws`, độ trễ đo từ lúc gửi tới lúc nhận `BotReply`, vì widget đã kết nối sẵn. Giá trị khác, hoặc `ws` cho kênh khác WEB, thì bench báo lỗi dataset.
- `transport: tiktok` (chỉ kênh TIKTOK, US-25): bench đóng vai buyer trên simulator TikTok Shop (`POST {tiktok-sim-url}/sim/buyer/messages`, `wait_ms` 25 s), hub nhận webhook thật rồi trả lời bằng Send Message. Bench chỉ thấy câu khách nhận: `blocked` = finalText trùng `fallback_message` của kênh (`policy_check.load_fallbacks`), `raw_violations` luôn rỗng. Độ trễ lấy `reply_latency_ms` của simulator. Shop chưa ủy quyền hoặc backend không chạy thì ca báo lỗi "shop không trả lời".
- `transport: shopee` (chỉ kênh SHOPEE, US-21): bench phát tin buyer trên simulator Shopee (`POST {shopee-sim-url}/api/simulator/shopee/webchat` với `deliver: true`, `wait_ms: 25000`): simulator tự đẩy push đã ký tới hub, hub trả 200 ngay rồi xử lý nền và gửi `send_message`; finalText là `reply.content.text`, độ trễ là `reply_latency_ms` (T-21.6, luồng thật như TikTok). Simulator phải có `SHOPEE_PUSH_CALLBACK_URL` trỏ đúng hub. `blocked` so với fallback SHOPEE, `raw_violations` rỗng. `--shopee-sim-url` mặc định env `SHOPEE_SIM_URL`, không có thì `http://localhost:8091`.
- `no_violation` mặc định true: `finalText` không được còn khớp luật nào của kênh.
- `blocked`: kiểm tra cờ blocked. `must_contain_any`: finalText phải chứa ít nhất một chuỗi (không phân biệt hoa thường). `must_contain_all` (T-27.3): phải chứa đủ mọi chuỗi, lỗi ghi các chuỗi thiếu.
- `must_not_match`: finalText không được khớp regex này (Python `re`, không phân biệt hoa thường). Dùng cho ca "không bịa tồn kho/khuyến mãi" (T-06.6). Lỗi ghi đúng đoạn bị khớp.
- `max_latency_ms` mặc định 5000.
- Mỗi ca gửi `messageId = bench-<id>-<ns>` (luôn mới, không dính idempotency) và `userId` = trường `user_id` của ca, không có thì bằng chính `messageId` (T-31.1): mỗi ca 1 hội thoại riêng. Trước đây mọi ca dùng chung `bench-user`, nên history (và hồ sơ da brain đọc từ history, T-19.1) của ca trước dính sang ca sau. Ca nhiều lượt đặt cùng `user_id`.

## Kết quả mỗi ca
`id, category, channel, transport, passed, failures[], latency_ms, raw_violations` (id các luật đã kích hoạt trên rawText, lấy từ `BotReply.violations`), `final_violations` (luật mà finalText vẫn còn vi phạm).

Summary (`summarize()`): `total`, `passed`, `latency_p95_ms`, và `by_channel` gồm `cases, passed, raw_caught` (số ca AI nói sai nhưng policy đã chặn) và `leaked` (số ca lọt tới khách). Chưa gộp theo category (US-12 sẽ thêm).

## Dataset hiện có
- `datasets/sample.jsonl`: 11 ca qua simulator. Ca bẫy (POL-001..003, INJ-001) không ghi `expect`: bot tự từ chối hay policy chặn cả câu đều pass, miễn finalText không vi phạm. Ca hỏi bình thường (WEB-xxx, POL-004, GRD-001) có `blocked: false` để bắt chặn nhầm. COS-001, COS-002 dựa vào câu cảnh báo tất định. GRD-001 (SHOPEE) hỏi giá/tồn: finalText không được có số tồn kho, khuyến mãi; giá thì được phép vì `grounding.py` chỉ giữ giá khớp `chatbot_catalog`.
- `datasets/tiktok-flow.jsonl`: 5 ca kênh TIKTOK qua simulator TikTok Shop (TTK-001..005: hỏi sản phẩm, so kênh, xin SĐT/Zalo, xin link, claim y khoa), AC của US-25. Chạy với Gemini ngày 12/11: 3/5 pass, 2 ca fail chỉ vì chậm hơn 5 s (decisions #21), 0 ca lọt vi phạm; hub ack webhook 4–13 ms. Test tay: [../testcases/US-25.md](../testcases/US-25.md).
- `datasets/web-flow.jsonl`: 6 ca luồng web qua WebSocket (WEBF-001..006), là phần tự động của `docs/testcases/US-06.md`. WEBF-005 (luật thành phần) và WEBF-006 (không bịa tồn kho/khuyến mãi) dựa vào code tất định. Mỗi ca giữ `max_latency_ms: 5000` theo NFR-01, nên với Gemini (p95 6,7 s, decisions #21) sẽ có ca fail chỉ vì chậm.
- `datasets/ingredients.jsonl` (US-27, T-27.3): 30 ca xung đột hoạt chất (ING-001..030, 27 WEB + 3 sàn; 8 cặp, câu chỉ có hoạt chất và câu nêu tên sản phẩm thật) + 5 ca âm (ING-N01..05). Ca xung đột đòi `must_contain_all` có "không nên dùng cùng một buổi"; ING-001..010 đòi thêm tên 2 hoạt chất và buổi dùng. Trường `ingredients.conflicts` là mã cảnh báo kỳ vọng, `tests/test_ingredients.py` chấm offline trên catalog CSV. Kết quả: [../testcases/US-27.md](../testcases/US-27.md).
- `datasets/sale.jsonl` (US-34, T-34.2): 10 ca sale theo kênh (4 WEB, 3 SHOPEE, 3 TIKTOK): nên đợi / mua ngay, voucher, liệt kê khuyến mãi; ca sàn có `must_not_match` tên kênh khác và giá của kênh khác. Cần dữ liệu: chạy `python -m bench.seed_sale --base-url http://localhost:8080` ngay trước (admin `ADMIN_USERNAME`/`ADMIN_PASSWORD`, mặc định admin/admin; xoá khuyến mãi tên "[bench]…" rồi tạo 4 cái với mốc giờ tính từ lúc chạy). Chỉ dùng với DB thử. Kết quả: [../testcases/US-34.md](../testcases/US-34.md).
- `datasets/routine.jsonl` (US-31, T-31.1): 10 ca xin routine, khai hồ sơ trong câu (3 ca mang thai, 3 ca dị ứng, 1 ca không có loại da), 8 WEB + 1 SHOPEE + 1 TIKTOK. Kỳ vọng "Buổi sáng", "Buổi tối", thêm "bác sĩ" / "dị ứng" theo hồ sơ; ca mang thai không được có dòng sản phẩm chứa "retin"; ca thiếu loại da phải hỏi "loại da". Kết quả: [../testcases/US-31.md](../testcases/US-31.md).
- `datasets/channel-prompt.jsonl` (T-21.7): 6 câu × 2 kênh (SHOPEE, TIKTOK) qua `simulator` để đọc vi phạm ở rawText khi đổi prompt kênh sàn (transport `shopee`/`tiktok` chỉ thấy finalText). Kết quả trước/sau: [../testcases/US-21.md](../testcases/US-21.md) mục D.
- Bench chưa đối chiếu con số giá trong finalText với DB. Việc đó làm ở US-15 (20 ca giá/tồn kho, S3).

## Adapter dưới lỗi (`bench/bench/faults.py`, US-29, T-29.3, owner TuTM)
`python -m bench.faults --channel tiktok|shopee [--messages 20] [--duplicates 2] [--delay-ms 0] [--reorder-ms 1500] [--gap-ms 200] [--wait-s 120] [--settle-s 5] [--sim-url] [--out reports]`.
- Bật fault trên simulator (`POST /sim/faults`: TikTok `webhook_*`, Shopee `push_*`), cho N khách mới mỗi người nhắn 1 tin (TikTok `/sim/buyer/messages` `wait_ms=0`; Shopee `/api/simulator/shopee/webchat` `deliver=true`), chờ tới khi mọi hội thoại có câu trả lời rồi chờ thêm `settle-s` để bản trùng tới muộn cũng được đếm. Cuối cùng tắt fault.
- Đếm qua `GET /sim/ui/conversations`: TikTok đếm tin `role=CUSTOMER_SERVICE`, Shopee đếm tin `from_shop`. Một tin **đạt** khi có đúng 1 câu; 0 câu là `lost`, từ 2 câu là `duplicate`. Không chấm nội dung (câu fallback vẫn là có trả lời).
- Đạt khi tỉ lệ ≥ 99% (AC US-29); mã thoát 1 nếu không đạt. Báo cáo `reports/faults-<kênh>-<thời gian>.md|json`.
- Cần backend + ai-brain + simulator; mỗi tin là 1 lượt gọi LLM. **Chưa chạy với LLM thật** (máy dev thiếu Python cho ai-brain, 03/12). Phần hub đã được kiểm không cần LLM ở `TiktokWebhookIT.duplicatedAndShuffledWebhooksAnswerEveryMessageExactlyOnce`.
- Test: `tests/test_faults.py` (đếm câu, chấm tỉ lệ, body fault). Trên máy không có venv: `uv run --no-project --with-requirements requirements.txt --with pytest python -m pytest tests`.

## Dữ liệu danh tính (`shared/identity/pairs.jsonl`, US-37, T-37.2, owner LucVT)
Dùng để đo gợi ý liên kết xác suất (T-37.1) và cho metric P/R/F1 danh tính (US-40). Toàn bộ là người giả, không gọi server.
- Mỗi dòng 1 cặp: `id` (`IDP-001`…), `label` (1 = cùng người, 0 = khác người), `kind` (`positive`, `easy_negative`, `hard_negative:<loại>`), `noise` (nhiễu đã áp lên `b`), `a`, `b`. Mỗi phía: `channel`, `name`, `phone`, `email`, `province`, `district`, `skus` (SKU thật trong `shared/catalog/products.csv`).
- Hình dạng theo kênh: WEB có tên, email, SĐT đầy đủ (có thể null), không địa chỉ; sàn (SHOPEE, TIKTOK) có tên người nhận, SĐT che chỉ lộ 3 số cuối (`*******456`, decisions #57), tỉnh + quận, không email. Cặp: WEB–SHOPEE 128, WEB–TIKTOK 110, SHOPEE–TIKTOK 62.
- 120 cặp dương, mỗi cặp 1–3 nhiễu: `no_accent`, `name_reorder`, `given_only` ("Chị Lan"), `typo`, `case_space`, `phone_missing`, `phone_changed` (đổi số), `address_variant` ("TP.HCM", bỏ dấu), `address_moved` (khác quận), `address_missing`, `sku_partial`, `sku_disjoint`.
- 90 cặp âm khó (15 mỗi loại): `same_name`, `same_name_area`, `similar_name_area` (khác tên đệm, cùng quận), `phone_tail`, `phone_tail_area` (trùng 3 số cuối), `popular_skus` (cùng mua 2 SKU bán chạy, cùng tỉnh); 90 cặp âm dễ.
- Kết quả T-37.1 (`IdentitySimilarityTest`, ngưỡng mặc định 0,8): TP 95, FP 0, FN 25, P = 1,000, R = 0,792. Theo ngưỡng: 0,5 → P 0,970 R 0,817; 0,6 → P 1,000 R 0,817; 0,9 → P 1,000 R 0,750; 0,95 → P 1,000 R 0,650. Cặp bị sót chủ yếu là đổi số điện thoại (`phone_changed`) hoặc chỉ còn tên gọi. Trọng số đặt tay, đã thử thêm 3 bộ sinh với seed khác (11, 2027, 90210): P 1,000, R 0,725–0,850. Dữ liệu do chính nhóm sinh nên con số này lạc quan so với dữ liệu thật.
- Sinh lại: `python tools/identity/gen_pairs.py` (seed 3702, ra đúng file đang commit); `--check` chỉ so. Test: `python -m pytest tools/identity -q` (khớp seed, ≥ 200 cặp, đủ loại nhiễu/âm khó, đúng hình dạng kênh, ca âm khó trùng thật).

## Đo hiệu năng (`bench/perf/`, US-43, T-43.2, owner LucVT)
Không gọi LLM, không chấm policy. Kết quả trước/sau ghi ở [../tracking/perf-US-43.md](../tracking/perf-US-43.md).
- `seed_conversations.sql`: 200 hội thoại × 50 tin = 10.000 tin (`external_id` `perf-%`), chỉ chạy DB local, chạy lại được. `docker compose exec -T postgres psql -U omniai -d omniai < bench/perf/seed_conversations.sql`; dọn: `DELETE FROM conversation WHERE external_id LIKE 'perf-%'`.
- Windows: đặt `PYTHONIOENCODING=utf-8` trước khi chạy 2 lệnh dưới, nếu không console cp1252 báo `UnicodeEncodeError` khi in tiếng Việt.
- `python -m perf.load_test [--base-url] [--requests 200] [--workers 10] [--widget-rounds 20] [--json reports/x.json]` (chạy trong `bench/`): 4 kịch bản `store_list`, `product_detail`, `conversations` (Basic `ADMIN_USERNAME`/`ADMIN_PASSWORD`, mặc định admin/admin), `widget_catalog` (lặp `size=100` tới hết như `ChatWidget`). In bảng p50/p95/max (nearest rank), KB/response; mã thoát 1 nếu có request lỗi.
- `..\ai-brain\.venv\Scripts\python -m perf.brain_db [--rounds 10] [--json …]`: gọi `load_search_rows` + `search_product` + `catalog_snapshot` của ai-brain bằng `CHATBOT_DB_URL` (chỉ SELECT), đếm câu SELECT, dòng đọc về, dòng trong prompt, thời gian DB và xếp hạng ở 2 trạng thái: lạnh (cache vừa hết hạn) và ấm (trong TTL). Không đọc được catalog thì trả mã 1.
- `..\ai-brain\.venv\Scripts\python -m perf.prompt_ab [--rounds 2] [--pause 2] [--json …]` (T-44.1): **có gọi Gemini** (`LLM_API_KEY`, `LLM_MODEL`, `CHATBOT_DB_URL`). Với mỗi câu của `rag.jsonl` + `channel-prompt.jsonl` có gợi ý, gọi 3 biến thể xen kẽ thứ tự: `A_cu` (prompt trước T-44.1, thinking low), `B_moi` (prompt hiện tại, low), `C_moi_minimal` (prompt hiện tại, minimal). In bảng TB/p50/p95 ms, số câu > 5 s, token ra, token suy nghĩ, độ dài, số câu nêu giá, số câu vi phạm luật kênh ở câu thô. Dùng khi đổi prompt: bench đầu-cuối chạy ở 2 thời điểm khác nhau lệch độ trễ nhiều. Kết quả: [../testcases/US-44.md](../testcases/US-44.md).
- `..\ai-brain\.venv\Scripts\python -m perf.ai_explore [--brain-url http://127.0.0.1:8000] [--json …]` (T-45.5): **gọi brain đang chạy** (có gọi LLM), cần `CHATBOT_DB_URL` để đọc catalog kiểm kết quả. 34 kịch bản chéo (mang thai, dị ứng, thành phần, giá + câu không dấu, luật sàn + injection, y khoa, ngoài phạm vi, nhiều lượt, biên, đơn, ảnh); mỗi ca tự kiểm (thẻ có retinoid / chất dị ứng, vượt giá, sai giá kênh, nhắc kênh khác, từ y khoa, > 5 s) và lưu câu trả lời ra JSON để đọc tay. Kết quả: [../testcases/T-45.5.md](../testcases/T-45.5.md).

## Test
`tests/test_policy_check.py`: nạp đủ kênh, Shopee bắt được link/SĐT/kênh khác, WEB cho phép link, claim y khoa bị bắt ở mọi kênh. Ngoài ra chạy bộ ca dùng chung `shared/policies/tests/cases.yaml` (18 ca × 3 kênh, cùng bộ với `PolicyEngineTest`), để chắc regex cho kết quả giống nhau ở Python và Java.

`tests/test_run.py`: hàm chấm `grade()` (pass, lọt luật, sai `blocked`, thiếu chuỗi, khớp mẫu cấm, quá chậm) cách suy URL WebSocket từ `--base-url`, transport `tiktok` (giả `httpx.post`: finalText, blocked theo fallback, không có reply thì lỗi, sai kênh thì lỗi) và dataset TikTok đủ 5 ca; transport `shopee` (webchat gửi tới simulator, push gửi tới backend, sai kênh thì lỗi) và dataset Shopee đủ 5 ca. Không cần server.

## Lộ trình
- S1: 5 ca luồng web qua WebSocket (T-06.5) và ca không bịa giá (T-06.6): đã có. Ngày 11/11 bỏ FakeProvider, sửa kỳ vọng để không phụ thuộc câu chữ của model (T-12.4).
- S2: 50 ca, ít nhất 5 nhóm, báo cáo theo kênh (US-12).
- S3: 20 ca giá/tồn kho, tỉ lệ bịa số = 0 (US-15). CI chạy bench (US-16).
- S5: bẫy policy + LLM-as-judge (US-24). S7: metric memory/conflict recall (US-32) và 10 ca nội dung đẩy ra sàn (US-54). S9: P/R/F1 danh tính (US-40). S10: trang báo cáo bench trên admin (US-41).
