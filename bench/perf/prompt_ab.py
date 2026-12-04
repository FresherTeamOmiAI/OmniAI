"""A/B prompt của ai-brain trên cùng câu hỏi, gọi xen kẽ (T-44.1).

Bench đầu-cuối chạy ở 2 thời điểm khác nhau nên độ trễ của Gemini lệch nhiều giữa 2 lượt. Script này gọi thẳng
Gemini với 3 biến thể cho từng câu, xen kẽ thứ tự, để so công bằng:

- `A_cu`: prompt trước T-44.1 (dòng sản phẩm kèm giá, không có câu "đã hiện thẻ"), thinkingLevel low.
- `B_moi`: prompt hiện tại khi có thẻ gợi ý (không giá, không liệt kê lại), thinkingLevel low.
- `C_moi_minimal`: như B, thinkingLevel minimal.

Chạy trong `bench/` bằng python của ai-brain, cần `LLM_API_KEY`, `LLM_MODEL` (Gemini) và `CHATBOT_DB_URL`:
    ..\\ai-brain\\.venv\\Scripts\\python -m perf.prompt_ab --rounds 2 --json reports/prompt-ab.json
Câu hỏi lấy từ `datasets/rag.jsonl` và `datasets/channel-prompt.jsonl`. Không in key.
"""

import argparse
import json
import re
import statistics
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "ai-brain"))

from app.agent.graph import system_prompt_for  # noqa: E402
from app.llm.factory import get_provider  # noqa: E402
from app.llm.gemini import GENERATE_URL, MAX_OUTPUT_TOKENS, TEMPERATURE, GeminiProvider  # noqa: E402
from app.llm.transcript import gemini_contents  # noqa: E402
from app.rag.search import catalog_snapshot, load_search_rows, search_product  # noqa: E402
from app.schemas import ChatRequest  # noqa: E402

from bench.policy_check import load_policies, violations  # noqa: E402

DATASETS = ("rag", "channel-prompt")
VARIANTS = ("A_cu", "B_moi", "C_moi_minimal")
PRICE = re.compile(r"\d{2,3}[.,]000")


def load_cases() -> list[tuple[str, str, str]]:
    cases = []
    for name in DATASETS:
        for line in (ROOT / "bench" / "datasets" / f"{name}.jsonl").read_text(encoding="utf-8").splitlines():
            if line.strip():
                case = json.loads(line)
                cases.append((case["id"], case.get("channel", "WEB"), case["text"]))
    return cases


def prompts(request: ChatRequest, hits) -> dict[str, tuple[str, str]]:
    owned = request.channel_owned
    with_prices = list(catalog_snapshot(hits, request.channel, owned).lines)
    names_only = list(catalog_snapshot(hits, request.channel, owned, with_prices=False).lines)
    new = system_prompt_for(request, names_only, cards_shown=True)
    return {
        "A_cu": (system_prompt_for(request, with_prices), "low"),
        "B_moi": (new, "low"),
        "C_moi_minimal": (new, "minimal"),
    }


def call(provider: GeminiProvider, system: str, request: ChatRequest, level: str) -> dict:
    payload = {
        "systemInstruction": {"parts": [{"text": system}]},
        "contents": gemini_contents(request),
        "generationConfig": {
            "temperature": TEMPERATURE,
            "maxOutputTokens": MAX_OUTPUT_TOKENS,
            "thinkingConfig": {"thinkingLevel": level},
        },
    }
    started = time.perf_counter()
    body = provider._post(GENERATE_URL.format(model=provider.model), payload, {"x-goog-api-key": provider._api_key})
    ms = round((time.perf_counter() - started) * 1000)
    usage = body.get("usageMetadata") or {}
    parts = (body.get("candidates") or [{}])[0].get("content", {}).get("parts", [])
    reply = "".join(part.get("text", "") for part in parts if not part.get("thought")).strip()
    return {"ms": ms, "out": usage.get("candidatesTokenCount", 0), "think": usage.get("thoughtsTokenCount", 0),
            "reply": reply}


def p95(values: list[int]) -> int:
    ordered = sorted(values)
    return ordered[max(round(0.95 * len(ordered)) - 1, 0)]


def summarize(results: list[dict]) -> list[str]:
    lines = ["| Biến thể | n | TB ms | p50 ms | p95 ms | > 5 s | token ra TB | token nghĩ TB | ký tự TB | nêu giá |"
             " vi phạm thô |", "|---|---|---|---|---|---|---|---|---|---|---|"]
    for variant in VARIANTS:
        rows = [r for r in results if r["variant"] == variant]
        if not rows:
            continue
        ms = [r["ms"] for r in rows]
        lines.append(
            f"| {variant} | {len(rows)} | {round(statistics.mean(ms))} | {round(statistics.median(ms))} | {p95(ms)}"
            f" | {sum(m > 5000 for m in ms)} | {round(statistics.mean(r['out'] for r in rows))}"
            f" | {round(statistics.mean(r['think'] for r in rows))} | {round(statistics.mean(len(r['reply']) for r in rows))}"
            f" | {sum(bool(PRICE.search(r['reply'])) for r in rows)} | {sum(bool(r['violations']) for r in rows)} |"
        )
    return lines


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--rounds", type=int, default=2)
    parser.add_argument("--pause", type=float, default=2.0, help="giây nghỉ giữa 2 lần gọi, tránh 429")
    parser.add_argument("--json")
    args = parser.parse_args()

    provider = get_provider()
    if not isinstance(provider, GeminiProvider):
        print("prompt_ab chỉ đo Gemini (thinkingLevel)")
        return 1
    rows = load_search_rows()
    if not rows:
        print("Không đọc được catalog (CHATBOT_DB_URL)")
        return 1
    policies = load_policies()
    results = []
    for round_no in range(args.rounds):
        for index, (case_id, channel, text) in enumerate(load_cases()):
            owned = channel == "WEB"
            request = ChatRequest(message_id=f"ab-{case_id}", channel=channel, channel_owned=owned, user_id="ab",
                                  text=text)
            hits = search_product(text, rows, channel=channel, owned=owned)
            if not hits:
                continue
            variants = prompts(request, hits)
            order = list(VARIANTS) if (round_no + index) % 2 == 0 else list(reversed(VARIANTS))
            for variant in order:
                system, level = variants[variant]
                try:
                    result = call(provider, system, request, level)
                except Exception as error:  # noqa: BLE001 - 1 lần gọi lỗi không dừng cả lượt đo
                    print(f"{variant} {case_id} lỗi {type(error).__name__}")
                    time.sleep(args.pause * 2)
                    continue
                result.update(variant=variant, id=case_id, channel=channel,
                              violations=violations(policies, channel, result["reply"]))
                results.append(result)
                print(variant, case_id, result["ms"], "ms", flush=True)
                time.sleep(args.pause)
    print("\n".join(summarize(results)))
    if args.json:
        Path(args.json).parent.mkdir(parents=True, exist_ok=True)
        Path(args.json).write_text(json.dumps(results, ensure_ascii=False, indent=1), encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
