# tools/systembat – chạy OmniAI bằng double-click (Windows)

Các script tự tìm thư mục gốc repo, nên chạy được từ bất kỳ đâu: double-click trong Explorer hoặc gõ trong cmd/PowerShell.

## Lần đầu

1. Cài **JDK 21**, **Maven 3.9+**, **Python 3.11+**, **Node.js 20.19+**, **Docker Desktop** (nhớ bật Docker).
2. `setup.bat`: kiểm tra công cụ, tạo `.env` từ `.env.example`, tạo venv + cài thư viện cho `ai-brain` và `bench`, chạy `npm install` cho `web`.
3. Tải ảnh sản phẩm 1 lần: `python tools\catalog\local_images.py fetch` (~7 phút, cần `pip install -r tools/catalog/requirements.txt`).
4. `run-all.bat`: bật Docker, mở 6 cửa sổ Ảnh / Brain / Backend / TikTok Sim / Shopee Sim / Web, đợi backend sẵn sàng rồi mở http://localhost:5173.

## Các script

| File | Việc |
|---|---|
| `setup.bat` | Cài đặt lần đầu. Chạy lại nhiều lần vẫn an toàn (không ghi đè `.env`). |
| `run-all.bat` | Chạy toàn bộ hệ thống. |
| `stop-all.bat` | Tắt Brain/Backend/TikTok Sim/Shopee Sim/Ảnh/Web (theo cổng 8000/8080/8090/8091/8093/5173), sau đó hỏi có tắt Docker không. |
| `infra-up.bat` | Chỉ bật Postgres + pgvector, Redis và đợi tới khi healthy. |
| `infra-down.bat` | Tắt Docker. `infra-down.bat --reset` xóa luôn dữ liệu Postgres (volume `pgdata`). |
| `run-brain.bat` | Chỉ chạy AI Brain ở :8000 (tự reload khi sửa code). Log ghi thêm ra `logs\brain.log` (`BRAIN_LOG_FILE`, T-58.4). |
| `run-backend.bat` | Chỉ chạy backend ở :8080 (cần `infra-up.bat` trước). Log ghi thêm ra `logs\backend.log` (`LOGGING_FILE_NAME`, T-58.4). |
| `run-tiktok-sim.bat` | Chỉ chạy simulator TikTok Shop ở :8090 (không cần Docker). Ủy quyền shop: xem `docs/specs/overview.md` mục Chạy. |
| `run-shopee-sim.bat` | Chỉ chạy simulator Shopee ở :8091, trang kiểm tra `/ui` (cần Postgres của `infra-up.bat`, tự tạo database `shopee`). |
| `run-images.bat` | Phục vụ ảnh sản phẩm ở :8093 theo đường dẫn của Supabase Storage (`/storage/v1/object/public/<bucket>/<SKU>.webp`), dùng khi chạy DB local không có Supabase. `.env` đặt `SUPABASE_URL=http://localhost:8093`. |
| `run-web.bat` | Chỉ chạy web ở :5173 (tự `npm install` nếu chưa có `node_modules`). |
| `run-bench.bat` | Chạy bench (cần backend + brain đang chạy). Tham số truyền thẳng cho `bench.run`, ví dụ `run-bench.bat --dataset datasets\x.jsonl`. |
| `test-all.bat` | Chạy test backend, simulator TikTok, simulator Shopee, ai-brain, bench và build web, cuối cùng in bảng PASS/FAIL. |
| `run-ui-tests.bat` | Bộ test trình duyệt Playwright (T-58.4, `web/e2e/`) trên hệ thống thật đang bật (`run-all.bat`, backend `OTP_SENDER=log`). Không tham số: chạy hết; `run-ui-tests.bat e2e\us53-marketplace-orders.spec.ts`: 1 file; `--brain-down`: TC-35-07, tắt cửa sổ AI Brain trước. Dùng Edge có sẵn (`PW_CHANNEL`). Báo cáo `web\playwright-report\index.html`. Đọc mã OTP và số token từ `logs\backend.log`, `logs\brain.log` |
| `_env.bat`, `_pause.bat` | Helper dùng chung, không chạy trực tiếp. |

Ví dụ: chỉ làm backend thì chạy `infra-up.bat` + `run-brain.bat` + web, còn backend chạy trong IDE.

## Ghi chú

- Sau `setup.bat` phải mở `.env` và điền `LLM_API_KEY`. AI Brain chỉ chạy LLM thật (gemini hoặc groq) và đọc catalog từ Postgres thật, nên `run-brain.bat` dừng với thông báo lỗi nếu thiếu `LLM_API_KEY` hoặc `CHATBOT_DB_URL`.
- `_env.bat` nạp file `.env` thành biến môi trường (từ 08/12 backend và ai-brain chạy thẳng từ IDE / `java -jar` / uvicorn cũng tự nạp `.env` theo cùng quy tắc, T-58.17). Vì vậy đổi `LLM_PROVIDER`, `LLM_API_KEY`, `DB_URL`... trong `.env` rồi chạy lại script là có hiệu lực, dù backend và ai-brain không tự đọc `.env`.
- Thông báo trong script viết **không dấu** để cmd không lỗi font. Log của ứng dụng vẫn hiển thị đúng tiếng Việt (script đã bật UTF-8).
- File `.bat` phải giữ **CRLF**. `.gitattributes` đã có `*.bat text eol=crlf`. Nếu sửa bằng editor, đừng đổi sang LF.
- Khi thêm hoặc đổi script, cập nhật bảng trên và mục "Chạy" trong [docs/specs/overview.md](../../docs/specs/overview.md).
