"""Kiểm nội dung sản phẩm / khuyến mãi bằng luật kênh, offline (T-54.4). Owner: HungDQ.

    python -m bench.content_check                   # datasets/content/*.jsonl

Cùng luật hub dùng trước khi đẩy ra sàn (`PolicyEngine.contentViolations`, `sync.ContentPolicyCheck`): gồm cả luật
`scope: content` (cam kết tuyệt đối) và mọi hành động đều tính là vi phạm. Không cần server, không gọi LLM.
Mỗi dòng: {"id", "channel", "kind": product|promotion, "text", "expect": [id luật phải bắt, rỗng = nội dung sạch]}.
"""

import json
import sys
from pathlib import Path

from bench.policy_check import load_policies, violations

ROOT = Path(__file__).resolve().parents[1]
CONTENT_DIR = ROOT / "datasets" / "content"


def load_cases(directory: Path = CONTENT_DIR) -> list[dict]:
    return [json.loads(line) for path in sorted(directory.glob("*.jsonl"))
            for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]


def check(cases: list[dict]) -> list[dict]:
    policies = load_policies(include_content=True)
    results = []
    for case in cases:
        found = sorted(set(violations(policies, case["channel"], case["text"])))
        expected = sorted(set(case.get("expect", [])))
        results.append({"id": case["id"], "channel": case["channel"], "found": found, "expected": expected,
                        "passed": found == expected})
    return results


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    results = check(load_cases())
    for r in results:
        print(f"{'PASS' if r['passed'] else 'FAIL'} {r['id']} {r['channel']} bắt {r['found']} mong đợi {r['expected']}")
    passed = sum(r["passed"] for r in results)
    print(f"{passed}/{len(results)} ca nội dung đạt")
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    raise SystemExit(main())
