# Tổng quan hệ thống

> Cập nhật: 2026-12-08 · T-58.5–T-58.8 env `AUTH_COOKIE_SECURE`, `CHANNEL_TOKEN_KEY`, tài khoản nhân viên; T-58.4 `run-ui-tests.bat`, log file của backend / ai-brain; T-58.1 Postgres + ảnh chạy trên Supabase (project chỉ bị tạm dừng, decisions #97), bỏ RabbitMQ (#98), env `SYNC_CONCURRENCY`, `run-all` chỉ bật server ảnh local khi `SUPABASE_URL` là localhost; T-58.17 backend / ai-brain tự nạp `.env`, env `OMNIAI_DOTENV` (#99); 2026-12-07 · env `REMINDER_ENABLED` (T-39.2); 2026-12-07 · env `DELIVERY_RESEND_ENABLED` (T-29.5); 2026-12-07 · env `INBOX_ENABLED` (T-29.4); 2026-12-07 · server ảnh local `run-images.bat` :8093, `tools/catalog/local_images.py` (decisions #92); 2026-12-07 · link kịch bản demo `docs/guides/demo/` (T-46.2), báo cáo cuối `docs/report/` (T-46.1); 2026-12-05 · W2: env `CHAT_RATE_*`, `CHAT_MAX_CHARS`, `CHAT_RATE_STORE` (T-24.4), `EMBEDDING_MODEL`, `EMBEDDING_API_KEY`, `SCOPE_SEMANTIC` (T-24.5, T-57.6), `INTERNAL_API_TOKEN` dùng thêm cho brain `/chat` và token ngữ cảnh (T-24.6), profile `prod` (T-24.8), API simulator cần admin (T-24.3); 2026-12-05 · T-46.3 link hướng dẫn kênh `docs/guides/channel/`; 2026-12-05 · T-42.1 biến `METRICS_FREE_TIER`, `METRICS_USD_VND`; 2026-12-05 · T-46.5 link tài liệu AI `docs/guides/ai/`; 2026-12-04 · T-44.1 env `LLM_THINKING_LEVEL`; 2026-12-04 · T-21.6 push Shopee trả 200 ngay, xử lý nền; 2026-12-04 · Maven wrapper ở gốc repo, script `.bat` dùng `mvnw.cmd`; 2026-12-04 · T-46.4 link hướng dẫn admin `docs/guides/admin/`; 2026-12-03 · T-29.1 Redis cho chống trùng, biến `REDIS_HOST`, `IDEMPOTENCY_STORE`; T-29.2, T-54.2 biến `SIM_FAULT_*`, `SIM_AUDIT_DELAY`, `SIM_POLICY_DIR` của simulator; 2026-12-03 · T-37.2 thêm `shared/identity/`, `tools/identity/`; 2026-11-18 · T-19.3 biến `INTERNAL_API_TOKEN`; T-21.5, T-21.6 simulator Shopee tách ra `simulators/shopee` (:8091, trang `/ui`); 2026-11-18 · bonus: simulator TikTok có trang `/ui`; 2026-11-18 · T-43.4 biến `CATALOG_CACHE_TTL_SECONDS` của ai-brain; profile `supabase` không ghi đè mật khẩu `chatbot_reader` (decisions #45); T-49.1 biến `SYNC_ENABLED`; 2026-11-13 · profile `supabase` cho Postgres trên Supabase (decisions #33); trước đó 2026-11-11 · commit 0f3d600
> Nguồn: `README.md`, `docker-compose.yml`, `.env.example`, `simulators/tiktok-shop/src/main/resources/application.yml`, `simulators/shopee/src/main/resources/application.yml`, `backend/src/main/resources/application.yml`, `web/vite.config.ts`, `tools/systembat/`

## Mục tiêu
Hub omnichannel cho shop mỹ phẩm kèm trợ lý tư vấn, theo nguyên tắc **"một bộ não, nhiều luật kênh"**. Hub giữ dữ liệu gốc, đẩy ra các kênh và gom dữ liệu từ các kênh về (decisions #23). Có 5 trụ (epic): A simulator kênh sàn & luật kênh + bench, B chuyên gia mỹ phẩm, C danh tính & bộ nhớ xuyên kênh, D săn sale, E đồng bộ dữ liệu hub ↔ kênh. Kênh: WEB, SHOPEE, TIKTOK; hai sàn chạy 100% bằng simulator theo schema thật (decisions #22). Shop là bản demo: không thanh toán, không giao hàng. Kế hoạch 13 sprint (S0 bắt đầu 03/11/2026, từ S2 mỗi sprint kéo lên 1 tuần, S12 kết thúc 25/01/2027, sau đó 1 tuần đệm; decisions #24), backlog nằm trong `tools/tracking/backlog.py`.

## Kiến trúc & luồng một tin nhắn

```
Kênh (web WS / simulator chung / từ S2: Shopee, TikTok Shop qua simulator theo schema thật)
  -> ChannelAdapter<P>.toCanonical()      -> CanonicalMessage
  -> MessageRouter.handle()               idempotency theo channel:messageId (Redis + bộ nhớ, US-29)
  -> BrainClient.ask()  HTTP POST /chat   ai-brain (FastAPI). Lỗi/timeout 10s -> BrainResponse.unavailable() (handoff=true)
  -> PolicyEngine.apply(channel, reply)   luật trong shared/policies/*.yaml
  -> BotReply {rawText, finalText, violations, blocked, handoff}   trả về kênh
Bench gọi /api/simulator và chấm lại finalText bằng chính bộ YAML đó (Python).

TikTok Shop (US-25): simulator :8090 --webhook ký--> /api/channels/tiktok/webhook (trả 200 ngay)
  -> inbox (inbound_event) -> TiktokChatAdapter -> MessageRouter -> Send Message (ký, token từ channel_credential) -> simulator

Shopee (US-21): simulator :8091 --push code 10 ký--> /api/channels/shopee/push (trả 200 ngay)
  -> inbox (inbound_event) -> ShopeeChatAdapter -> MessageRouter -> v2.sellerchat.send_message (ký) -> simulator

Dữ liệu 2 chiều hub <-> sàn (trụ E, chưa có code, bảng US ở backend.md):
  ĐI  hub -> sàn : sản phẩm, giá theo kênh, tồn kho, khuyến mãi, trạng thái xử lý đơn
  VỀ  sàn -> hub : hội thoại CSKH, đơn hàng, trạng thái duyệt/vi phạm sản phẩm, đánh giá
```

## Module & owner

| Thư mục | Công nghệ | Owner | Spec |
|---|---|---|---|
| `backend/` `com.omniai.channel`, `common`, admin inbox, đồng bộ hub ↔ kênh, simulator TikTok Shop | Spring Boot 4.1, Java 21 | TuTM | [backend.md](backend.md) |
| `simulators/tiktok-shop/` (app riêng, decisions #28) | Spring Boot 4.1, Java 21 | TuTM | [backend.md](backend.md), [../channel-api/tiktok.md](../channel-api/tiktok.md) |
| `simulators/shopee/` (app riêng, decisions #44) | Spring Boot 4.1, Java 21, Postgres (database `shopee`) | ChienPX | [backend.md](backend.md), [../channel-api/shopee.md](../channel-api/shopee.md) |
| `backend/` `policy`, `bench/`, CI, `tools/` | Java / Python | HungDQ | [policy.md](policy.md), [bench.md](bench.md) |
| `backend/` `catalog`, `customer`, `identity`, `order`, `promotion`, web store | Java | LucVT | [data-model.md](data-model.md) |
| `ai-brain/` | FastAPI, Python 3.11 | ChienPX | [ai-brain.md](ai-brain.md), [backend.md](backend.md) |
| `web/` | React 19 + Vite 8 + TS, react-router 7 | ai làm phần nào tự làm UI phần đó | [web.md](web.md) |
| `shared/policies/`, `shared/schemas/` | YAML, JSON Schema | HungDQ | [policy.md](policy.md), [api-contracts.md](api-contracts.md) |
| `shared/identity/`, `tools/identity/` | Dữ liệu tổng hợp cặp danh tính có nhãn để đo gợi ý liên kết (`pairs.jsonl`, US-37) + script sinh `gen_pairs.py` (Python, chỉ thư viện chuẩn) | LucVT | [bench.md](bench.md) (mục "Dữ liệu danh tính") |
| `shared/catalog/`, `tools/catalog/` | Catalog thật 366 SKU (`products.csv`, sinh từ `real/selection.csv`) + `obf_fetch.py`/`obf_annotate.py` lấy dữ liệu Open Beauty Facts + validator + script sinh migration + `upload_images.py` đẩy ảnh lên Supabase + `local_images.py` tải lại ảnh và phục vụ local thay Supabase (decisions #92) (Python; `obf_fetch.py build` cần Pillow, `tools/catalog/requirements.txt`) | LucVT | [data-model.md](data-model.md), [../catalog/du-lieu-san-pham-that.md](../catalog/du-lieu-san-pham-that.md) |

## Cổng

| Dịch vụ | Cổng | Kiểm tra |
|---|---|---|
| Web (Vite) | 5173 | http://localhost:5173, trang thử luật `/admin/policy` |
| Backend | 8080 (`PORT`) | `/actuator/health` |
| AI Brain | 8000 | `/health` |
| Simulator TikTok Shop | 8090 (`TIKTOK_SIM_PORT`) | UI kiểm tra `/ui`, `/sim/faults`, `/sim/deliveries` |
| Simulator Shopee | 8091 (`SHOPEE_SIM_PORT`) | UI kiểm tra `/ui` (chat, giá/tồn, đơn, log API, push) |
| Ảnh sản phẩm local (dự phòng) | 8093 (`IMAGES_PORT`) | Chỉ khi `SUPABASE_URL=http://localhost:8093`: `/storage/v1/object/public/product-images/<SKU>.webp` (decisions #92, #97). Mặc định ảnh lấy từ Supabase Storage |
| Postgres 16 + pgvector | 5432 | user/pass/db `omniai` |
| Redis | 6379 | Chống trùng tin/webhook giữa các instance (US-29) |

## Biến môi trường (`.env.example`)
- Docker: `POSTGRES_DB/USER/PASSWORD/PORT`, `REDIS_PORT` (RabbitMQ đã bỏ 08/12, decisions #98).
- Backend: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `BRAIN_URL`, `OMNIAI_POLICY_DIR` (mặc định `../shared/policies`, tính từ `backend/`), `WEB_ALLOWED_ORIGINS`, `PORT`, `ADMIN_USERNAME`/`ADMIN_PASSWORD` (tài khoản `/api/admin/**`, mặc định `admin`/`admin`, chỉ dùng khi dev), `JWT_SECRET` (ký JWT người mua, ≥ 32 ký tự, trống thì dùng khoá dev), `INTERNAL_API_TOKEN` (token chung backend ↔ ai-brain cho `/api/internal/**`, ai-brain gửi header `X-Internal-Token`; trống thì API nội bộ luôn `401`, T-19.3), `OTP_SENDER` (`log` in mã OTP ra log backend, mặc định; `smtp` gửi mail thật, cần `SPRING_MAIL_HOST/PORT/USERNAME/PASSWORD`; Gmail: `smtp.gmail.com:587` + App Password, `OTP_MAIL_FROM` trùng tài khoản, hướng dẫn trong `.env.example`; timeout SMTP 5 s), `OTP_MAIL_FROM`, `SUPABASE_URL` + `SUPABASE_BUCKET` (mặc định `product-images`) để ghép URL ảnh sản phẩm (trống thì `imageUrl = null`), `SYNC_ENABLED` (mặc định `true`: worker đồng bộ sản phẩm ra sàn, T-49.1), `INBOX_ENABLED` (mặc định `true`: worker xử lý inbox webhook / push của sàn, T-29.4; tắt thì webhook vẫn được ghi nhưng không ai xử lý), `DELIVERY_RESEND_ENABLED` (mặc định `true`: job gửi lại câu bot còn `RETRYING` sau restart, T-29.5), `REMINDER_ENABLED` (mặc định `true`: job 06:30 tính nhắc mua lại cho khách đã bật, chỉ ghi DB cho web đọc, US-39), `RATING_ENABLED` (mặc định `true`: job đọc đánh giá sản phẩm từ sàn mỗi 5 phút, US-55), `REDIS_HOST` (mặc định `localhost`) + `REDIS_PORT`, `IDEMPOTENCY_STORE` (`redis` mặc định; `memory` khi chạy 1 instance không có Redis, T-29.1), `SYNC_CONCURRENCY` (mặc định 4: số dòng đồng bộ sàn gửi song song mỗi lượt, T-58.1), `METRICS_FREE_TIER` (mặc định `true`: chi phí LLM thật 0đ, `/admin/metrics` vẫn hiện ước tính nếu trả phí, T-42.1) + `METRICS_USD_VND` (tỉ giá, mặc định 26000). Cửa chặn trước AI Brain (T-24.4, decisions #84): `CHAT_RATE_PER_MINUTE` (12), `CHAT_RATE_PER_DAY` (300), `CHAT_RATE_IP_PER_MINUTE` (60, khách web chưa đăng nhập), `CHAT_MAX_CHARS` (1000), `CHAT_RATE_STORE` (mặc định theo `IDEMPOTENCY_STORE`). `AUTH_COOKIE_SECURE` (mặc định `false` khi dev: cookie phiên khách / nhân viên chỉ gửi qua HTTPS khi `true`, T-58.5), `CHANNEL_TOKEN_KEY` (base64 32 byte, khoá AES-256 mã hoá token sàn trong DB, trống thì khoá dev, T-58.8). `ADMIN_USERNAME` / `ADMIN_PASSWORD` từ 08/12 chỉ dùng để tạo ADMIN đầu tiên khi bảng `staff_account` rỗng; sau đó quản lý nhân viên ở `/admin/staff` (ADMIN / AGENT, T-58.6). **Profile `prod`** (hoặc `omniai.security.strict=true`) không khởi động nếu còn `admin/admin`, khoá JWT dev, `OTP_SENDER=log`, `INTERNAL_API_TOKEN` trống, `AUTH_COOKIE_SECURE=false` hay `CHANNEL_TOKEN_KEY` trống (T-24.8, decisions #87); không phải prod thì chỉ cảnh báo.
- Ảnh sản phẩm: mặc định đọc từ Supabase Storage, `SUPABASE_URL=https://<project-ref>.supabase.co` (decisions #97). Dự phòng khi không có Supabase (decisions #92): `python tools/catalog/local_images.py fetch` tải 1 lần 366 ảnh vào `shared/catalog/real/images/`, `run-images.bat` phục vụ ở `:8093` theo đường dẫn của Supabase Storage, `.env` đặt `SUPABASE_URL=http://localhost:8093`; `run-all.bat` chỉ bật server ảnh khi `SUPABASE_URL` là localhost. Biến `IMAGES_PORT` (mặc định 8093).
- Ảnh sản phẩm: `SUPABASE_SERVICE_KEY` (khoá service_role) **chỉ** dùng cho `tools/catalog/upload_images.py`, không commit, không đưa vào backend/web. Cách tạo project: `docs/catalog/du-lieu-san-pham-that.md`.
- Postgres trên Supabase (DB chính từ 08/12, decisions #33, #97): `SPRING_PROFILES_ACTIVE=supabase` + `SUPABASE_DB_HOST/PORT/NAME/USER/PASSWORD` (Session pooler, mật khẩu Database). Gói Free tự tạm dừng project sau 7 ngày không dùng (DNS lỗi, pooler báo `Tenant or user not found`): bật lại ở dashboard; workflow `.github/workflows/supabase-keepalive.yml` SELECT mỗi 3 ngày bằng secret `SUPABASE_KEEPALIVE_DB_URL` (URL của `chatbot_reader`). Region Sydney: ~170 ms mỗi câu SQL. Về DB local: để trống `SPRING_PROFILES_ACTIVE` và dùng 2 URL local của ai-brain. File `backend/src/main/resources/application-supabase.yml` ghép JDBC URL `sslmode=require&reWriteBatchedInserts=true`, pool 10 kết nối (T-58.1); Flyway nạp thêm `db/supabase/afterMigrate.sql` để thu quyền `anon`/`authenticated` (Data API của Supabase không đọc được bảng). Không bật profile thì vẫn dùng `DB_URL`. ai-brain khi đó trỏ `CHATBOT_DB_URL`/`CATALOG_WRITE_URL` lên Supabase với user `chatbot_reader.<project-ref>` (decisions #33).
- AI Brain: `LLM_PROVIDER` (`gemini` mặc định, hoặc `groq`; không còn `fake`), `LLM_MODEL`, `LLM_API_KEY` (**bắt buộc**), `LLM_THINKING_LEVEL` (tuỳ chọn, chỉ Gemini: `minimal`/`low`/`medium`/`high`, trống = `minimal` theo PO chốt 05/12 (decisions #83), T-44.1), `CHATBOT_DB_URL` (**bắt buộc**, role `chatbot_reader` chỉ đọc view `chatbot_catalog_search`). Thiếu một trong hai biến bắt buộc thì brain không khởi động (decisions #25). `EMBEDDING_MODEL` (mặc định `gemini-embedding-2`), `EMBEDDING_API_KEY` (mặc định dùng `LLM_API_KEY` khi provider là gemini), `SCOPE_SEMANTIC` (`off` = chỉ luật chữ): embedding cho bộ lọc câu lạc đề và xếp hạng gợi ý sản phẩm (T-24.5, T-57.6, decisions #88), cache vector ở `ai-brain/.cache/`. `INTERNAL_API_TOKEN` (nên đặt): brain từ chối `/chat` không có `X-Internal-Token` khớp (T-24.6). `CATALOG_CACHE_TTL_SECONDS` (tuỳ chọn, mặc định 120): số giây brain nhớ catalog trước khi đọc lại DB (T-43.4).
- Backend còn đọc `CHATBOT_DB_PASSWORD` để bật đăng nhập cho role `chatbot_reader` lúc khởi động. DB local: đặt lại mật khẩu mỗi lần khởi động. Profile `supabase` (DB dùng chung): role đã LOGIN thì **không** ghi đè; mọi người dùng `CHATBOT_DB_PASSWORD`/`CHATBOT_DB_URL` của chủ project (LucVT) (decisions #45).
- Kênh sàn (khóa test để simulator ký webhook và adapter kiểm chữ ký, US-21, US-25): `SHOPEE_PARTNER_ID/KEY`, `TIKTOK_APP_KEY/SECRET` (mặc định `omniai-test-app`/`omniai-test-secret`, simulator và backend phải trùng nhau).
- TikTok Shop: `TIKTOK_SIM_PORT` (8090), `TIKTOK_SIM_URL` (backend gọi simulator), `TIKTOK_WEBHOOK_URL`, `TIKTOK_REDIRECT_URI` (simulator gọi về hub). Fault bật sẵn khi khởi động (T-29.2, mặc định 0): `SIM_FAULT_API_LATENCY_MS`, `SIM_FAULT_WEBHOOK_DELAY_MS`, `SIM_FAULT_WEBHOOK_DUPLICATES`, `SIM_FAULT_WEBHOOK_REORDER_MS`. Duyệt sản phẩm (T-54.2): `SIM_AUDIT_DELAY` (mặc định `1500ms`), `SIM_POLICY_DIR` (mặc định `../../shared/policies`, tính từ `simulators/tiktok-shop`).
- Shopee: `SHOPEE_SIM_PORT` (8091), `SHOPEE_SIM_URL` (backend gọi simulator), `SHOPEE_PUSH_CALLBACK_URL` (simulator đẩy push về hub; nằm trong chữ ký nên hai bên phải trùng), `SHOPEE_SHOP_ID`, `SHOPEE_ACCESS_TOKEN`, fault push bật sẵn (T-29.2, mặc định 0): `SIM_FAULT_PUSH_DELAY_MS`, `SIM_FAULT_PUSH_DUPLICATES`, `SIM_FAULT_PUSH_REORDER_MS`. `SHOPEE_DB_URL/USERNAME/PASSWORD` chỉ simulator dùng: hub khởi động không cần DB `shopee` (T-21.5).
- Bộ test trình duyệt (Playwright, T-58.4, decisions #103): `tools\systembat\run-ui-tests.bat` trên hệ thống đang bật; `run-backend.bat` / `run-brain.bat` ghi thêm log ra `logs\backend.log` (`LOGGING_FILE_NAME`), `logs\brain.log` (`BRAIN_LOG_FILE`) để test đọc mã OTP và số token. Chi tiết: [web.md](web.md) mục "Test trình duyệt đầu-cuối".
- Backend và ai-brain **tự nạp `.env`** khi chạy thẳng (IDE, `java -jar`, uvicorn; T-58.17, decisions #99): tìm ở thư mục chạy rồi tối đa 2 cấp cha (hoặc `OMNIAI_DOTENV_FILE`), cùng quy tắc `_env.bat` (bỏ dòng `#`, giá trị rỗng = không đặt, giá trị giữ nguyên từng ký tự), biến môi trường thật thắng. Tắt bằng `OMNIAI_DOTENV=false`; test của backend (pom.xml) và ai-brain (conftest) tắt sẵn. Script trong `tools/systembat` vẫn nạp như cũ. Default trong `application.yml` đã khớp `.env.example`.

## Chạy (Windows)
Chi tiết trong `tools/systembat/README.md`:
- Lần đầu: `tools\systembat\setup.bat`
- Chạy tất cả: `run-all.bat`. Tắt: `stop-all.bat`.
- Chạy từng phần: `infra-up.bat`, `run-brain.bat`, `run-backend.bat`, `run-tiktok-sim.bat`, `run-shopee-sim.bat` (cần `infra-up.bat`), `run-web.bat`.
- Ủy quyền TikTok (1 lần, token lưu DB): `GET http://localhost:8080/api/admin/channels/tiktok/authorize` (Basic admin) → mở `authorizeUrl` → bấm Đồng ý. Simulator restart thì token cũ mất hiệu lực, phải ủy quyền lại.
- Test: `test-all.bat`. Backend test cần Docker (Testcontainers).
- Maven: không cần cài. Wrapper ở gốc repo (`mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`, Maven 3.9.16, kiểu `only-script`) dùng chung cho `backend` và 2 simulator; các script `.bat` gọi `%ROOT%\mvnw.cmd`. Chạy tay: `..\mvnw.cmd test` trong `backend` (`..\..\mvnw.cmd` trong `simulators/*`).
- Bench: `run-bench.bat`, cần backend + brain đang chạy, tức là cần `LLM_API_KEY` và tốn quota LLM thật. Ca TikTok (`--dataset datasets\tiktok-flow.jsonl`) cần thêm simulator và shop đã ủy quyền. Ca Shopee (`datasets\shopee-flow.jsonl`) cần thêm simulator Shopee (`--shopee-sim-url`, mặc định `SHOPEE_SIM_URL`).

Lệnh tay (macOS/Linux) xem `README.md` gốc.

Hướng dẫn dùng cho admin cửa hàng (người ngoài team, có ảnh từng màn): [docs/guides/admin/README.md](../guides/admin/README.md) (T-46.4). Hướng dẫn kênh (2 simulator, chat người mua, chuyển nhân viên, liên kết tài khoản, gộp / tách, giả lập lỗi, độ trễ & chi phí, sự cố): [docs/guides/channel/README.md](../guides/channel/README.md) (T-46.3). Tài liệu phần AI cho người ngoài nhóm (bot làm gì, code quyết gì / LLM viết gì, kịch bản demo, kết quả bench, bảng so sánh model, diễn tập): [docs/guides/ai/README.md](../guides/ai/README.md) (T-46.5). Kịch bản demo ≤ 15 phút: [docs/guides/demo/README.md](../guides/demo/README.md) (T-46.2). Kịch bản + phiếu diễn tập 3 hướng dẫn với người ngoài nhóm: [docs/guides/dien-tap/README.md](../guides/dien-tap/README.md) (T-58.16). Báo cáo cuối: [docs/report/bao-cao-cuoi.md](../report/bao-cao-cuoi.md) (T-46.1). Test plan E2E: [docs/testcases/US-45.md](../testcases/US-45.md) (T-45.1).

## Quy ước chung
- Commit theo Conventional Commits, kèm mã task: `feat(channel): ... [T-17.1]`. Không thêm attribution AI (xem `CLAUDE.md`).
- Mọi con số (giá, tồn kho, khuyến mãi) do AI nói ra phải lấy từ tool gọi API backend, không để LLM tự nói.
- Nhánh (chốt 2026-11-03): `main` (ổn định, chỉ nhận PR) và `dev` (tích hợp). Nhánh tạm `feature/`, `bugfix/`, `docs/`, `chore/` tách từ `dev` rồi PR vào `dev`; `hotfix/` tách từ `main`. Chi tiết: `docs/TEAM_GIT_WORKFLOW.md`.
