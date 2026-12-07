"""Đo bộ lọc phạm vi nhiều tầng trên tập nhãn riêng (T-24.5, decisions #88). CÓ gọi Gemini embedding (tốn ít quota).

    cd ai-brain
    .venv\\Scripts\\python samples/run_scope_eval.py --env-file ../.env --models gemini-embedding-001 gemini-embedding-2

Tập đo `samples/scope_eval.jsonl` KHÁC câu mẫu `shared/policies/scope/examples.yaml` (không đo trên chính dữ liệu đã "học").
"Dương tính" = bị từ chối. Mục tiêu: từ chối nhầm câu của shop <= 2% (khách thật bị đuổi là lỗi nặng hơn lọt 1 câu
lạc đề, vì câu lọt vẫn còn LLM + system prompt chặn), bắt được càng nhiều câu lạc đề càng tốt.
In: ma trận nhầm lẫn, số câu dừng ở từng tầng, và bảng quét ngưỡng `refuse_margin` để chọn ngưỡng theo số liệu.
"""

import argparse
import json
import os
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from app.llm.embeddings import GeminiEmbedder  # noqa: E402
from app.rules import scope  # noqa: E402


def load_env(path: Path) -> None:
    for line in path.read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            key, value = line.split("=", 1)
            os.environ.setdefault(key.strip(), value.strip().strip('"'))


def evaluate(model: str, key: str, cases: list[dict]) -> dict:
    embedder = GeminiEmbedder(model, key)
    scope.use_embedder(embedder)
    margin = scope._policy().refuse_margin
    layers: Counter = Counter()
    confusion: Counter = Counter()
    semantic_points = []  # (label, outside - inside) cho các câu tới tầng embedding
    mistakes = []
    for case in cases:
        decision = scope.scope_block(case["text"])
        vector = scope.last_query_vector()
        if decision is None:
            layer = "semantic-pass" if vector is not None else "allow-fast/rule-pass"
        else:
            layer = decision.rule_id if decision.rule_id in {"semantic", "greeting"} else "regex"
        layers[layer] += 1
        if vector is not None:
            inside, outside, _ = scope.semantic_scores(vector, embedder)
            semantic_points.append((case["label"], round(outside - inside, 4)))
        refused = decision is not None and decision.rule_id != "greeting"
        outcome = ("in" if case["label"] == "in" else "out", "refused" if refused else "passed")
        confusion[outcome] += 1
        if (case["label"] == "in") == refused:
            mistakes.append((case["label"], layer, case["text"]))
    sweep = []
    for m in [x / 100 for x in range(-4, 9)]:
        fp = sum(1 for label, d in semantic_points if label == "in" and d >= m)
        tp = sum(1 for label, d in semantic_points if label == "out" and d >= m)
        sweep.append((m, fp, tp))
    return {"model": model, "margin": margin, "layers": layers, "confusion": confusion, "mistakes": mistakes,
            "sweep": sweep, "calls": embedder.calls, "semantic_cases": len(semantic_points)}


def report(result: dict, totals: Counter) -> None:
    c = result["confusion"]
    false_refusal = c[("in", "refused")] / totals["in"]
    caught = c[("out", "refused")] / totals["out"]
    print(f"\n## {result['model']} (refuse_margin = {result['margin']})")
    print(f"- Câu shop bị từ chối nhầm: {c[('in', 'refused')]}/{totals['in']} = {false_refusal:.1%}")
    print(f"- Câu lạc đề bị chặn: {c[('out', 'refused')]}/{totals['out']} = {caught:.1%}")
    print(f"- Dừng ở tầng: {dict(result['layers'])}")
    print(f"- Lượt gọi API embedding: {result['calls']} (gồm batch câu mẫu nếu chưa có cache); "
          f"{result['semantic_cases']} câu tới tầng embedding")
    print("- Quét ngưỡng (chỉ các câu tới tầng embedding): margin | shop bị chặn nhầm | lạc đề bị chặn")
    for m, fp, tp in result["sweep"]:
        print(f"    {m:+.2f} | {fp} | {tp}")
    if result["mistakes"]:
        print("- Sai:")
        for label, layer, text in result["mistakes"]:
            print(f"    [{label}] {layer}: {text}")


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    parser = argparse.ArgumentParser()
    parser.add_argument("--env-file", type=Path)
    parser.add_argument("--models", nargs="+", default=["gemini-embedding-001"])
    parser.add_argument("--json", type=Path, help="ghi kết quả ra file")
    args = parser.parse_args()
    if args.env_file:
        load_env(args.env_file)
    key = os.environ.get("EMBEDDING_API_KEY") or os.environ.get("LLM_API_KEY")
    if not key:
        print("Thiếu LLM_API_KEY / EMBEDDING_API_KEY")
        return 2
    cases = [json.loads(line) for line in (ROOT / "samples" / "scope_eval.jsonl").read_text(encoding="utf-8").splitlines()
             if line.strip()]
    totals = Counter(case["label"] for case in cases)
    print(f"# Đo bộ lọc phạm vi: {len(cases)} câu ({totals['in']} của shop, {totals['out']} lạc đề)")
    results = [evaluate(model, key, cases) for model in args.models]
    for result in results:
        report(result, totals)
    if args.json:
        args.json.write_text(json.dumps([{**r, "layers": dict(r["layers"]),
                                          "confusion": {f"{a}-{b}": v for (a, b), v in r["confusion"].items()}}
                                         for r in results], ensure_ascii=False, indent=2), encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
