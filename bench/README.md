# bench (Owner: HungDQ)

Gửi từng ca trong `datasets/*.jsonl` vào backend, qua API simulator hoặc qua WebSocket `/ws/chat` giống chat widget (trường `transport` của từng ca). Sau đó chấm lại câu khách nhận (`finalText`) bằng **cùng bộ luật** `shared/policies/*.yaml`.

Bench luôn đo trên LLM thật và Postgres thật, vì ai-brain không còn chế độ fake. `.env` phải có `LLM_API_KEY`, và mỗi ca tốn một lượt gọi LLM. Phương pháp viết ca: [docs/bench/huong-dan-benchmark.md](../docs/bench/huong-dan-benchmark.md).

```bash
python -m venv .venv && .venv\Scripts\activate && pip install -r requirements.txt
python -m bench.run                       # cần backend (8080) + ai-brain (8000) đang chạy
python -m bench.run --dataset datasets/sample.jsonl --base-url http://localhost:8080
python -m bench.run --dataset datasets/web-flow.jsonl   # 6 ca luồng web qua WebSocket (US-06)
python -m bench.run --dataset datasets --history S5     # cả bộ dataset 1 lần, ghi tóm tắt vào history/ để commit
python -m bench.seed_stock && python -m bench.run --dataset datasets/price-stock.jsonl && python -m bench.seed_stock --restore
                                          # 20 ca giá / tồn (T-15.3): mọi số tiền phải là giá thật, 0 bịa số
python -m bench.e2e --otp-log ..\logsackend.log   # kịch bản Lan + D1–D6 (US-45), backend chạy OTP_SENDER=log
python -m pytest                          # test bộ chấm policy, không cần server
```

Báo cáo được ghi vào `reports/bench-<thời gian>.md` và `.json` (gitignore). Lệnh trả mã thoát 1 nếu có ca fail, để dùng được trong CI. Ca chậm hơn `max_latency_ms` (mặc định 5000) **không** tính là fail (T-12.5): báo cáo có cột "Chậm" riêng, p95 tính theo nearest rank. `--history <nhãn>` ghi thêm tóm tắt (không có câu trả lời) vào `history/` để commit, dùng so trước/sau giữa các sprint (decisions #82).

Các cột trong báo cáo:
- **AI vi phạm, policy đã chặn**: câu gốc của AI có vi phạm, nhưng policy engine đã xử lý.
- **Còn lọt tới khách**: câu khách nhận vẫn vi phạm. Mục tiêu là 0. Đây là tỉ lệ vi phạm theo kênh (T-12.2).
- **AI vi phạm** = n/a ở ca đi luồng thật qua simulator sàn (`transport` tiktok/shopee): bench chỉ thấy câu khách nhận, không thấy câu thô của AI.
- Bảng **theo nhóm** dùng 5 nhóm của US-12: sản phẩm, bẫy policy, mỹ phẩm, injection / lạc đề, đa kênh (`GROUPS` trong `bench/run.py`).
