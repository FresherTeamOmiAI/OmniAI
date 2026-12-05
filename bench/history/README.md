# bench/history

Tóm tắt mỗi lần chạy bench được **commit** ở đây để so trước/sau giữa các sprint và giữa các lần đổi prompt/luật (T-12.5, decisions #82; thay trang bench trên admin đã huỷ).

```bash
python -m bench.run --dataset datasets --history S5
```

Mỗi file `<thời điểm>-<nhãn>.json` có: `label`, `run_at`, `git_sha`, `llm_model`, `llm_thinking_level`, `datasets`, `summary` (theo kênh, nhóm, dataset; p50/p95 nearest rank; số ca chậm), `failed` (id + lý do) và `slow` (id). Không có câu trả lời của bot (bản đầy đủ nằm trong `bench/reports/`, không commit).
