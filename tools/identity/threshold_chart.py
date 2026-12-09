"""Biểu đồ precision / recall / F1 theo ngưỡng của điểm tương đồng danh tính (T-40.1, US-40).

    cd backend && mvnw test -Dtest=IdentityThresholdSweepTest      # ghi target/identity-threshold-sweep.csv
    python tools/identity/threshold_chart.py backend/target/identity-threshold-sweep.csv \
        --svg docs/testcases/img/US-40-threshold.svg --md

Chỉ dùng thư viện chuẩn. SVG tĩnh để nhúng vào markdown: 1 trục y (0–1) cho cả 3 đường (cùng thang, không 2 trục),
chú giải + nhãn cuối đường, vạch dọc ở ngưỡng mặc định 0,80; màu 3 ô đầu của bảng màu phân loại (xanh, cam, ngọc),
tự đổi sang bước tối khi trình xem ở chế độ tối. `--md` in bảng markdown để dán vào docs/testcases/US-40.md.
"""

from __future__ import annotations

import argparse
import csv
import sys
from dataclasses import dataclass
from pathlib import Path

DEFAULT_THRESHOLD = 0.80
SERIES = (  # (cột, nhãn, màu sáng, màu tối): ô 1–3 bảng màu phân loại, đã kiểm CVD cho mọi cặp
    ("precision", "Precision", "#257de0", "#338ced"),
    ("recall", "Recall", "#f47230", "#e76624"),
    ("f1", "F1", "#00b894", "#00a888"),
)
W, H = 720, 420
LEFT, RIGHT, TOP, BOTTOM = 64, 120, 56, 56


@dataclass(frozen=True)
class Row:
    threshold: float
    tp: int
    fp: int
    fn: int
    tn: int
    precision: float
    recall: float
    f1: float


def read_rows(path: Path) -> list[Row]:
    with path.open(encoding="utf-8", newline="") as f:
        rows = [Row(float(r["threshold"]), int(r["tp"]), int(r["fp"]), int(r["fn"]), int(r["tn"]),
                    float(r["precision"]), float(r["recall"]), float(r["f1"])) for r in csv.DictReader(f)]
    if not rows:
        raise SystemExit(f"{path} không có dòng nào")
    return sorted(rows, key=lambda r: r.threshold)


def best_f1(rows: list[Row]) -> Row:
    """Ngưỡng F1 cao nhất; bằng nhau thì lấy ngưỡng cao hơn (ít gợi ý sai hơn)."""
    return max(rows, key=lambda r: (round(r.f1, 4), r.threshold))


def _x(t: float, lo: float, hi: float) -> float:
    return LEFT + (t - lo) / (hi - lo) * (W - LEFT - RIGHT)


def _y(v: float) -> float:
    return TOP + (1 - v) * (H - TOP - BOTTOM)


def render_svg(rows: list[Row]) -> str:
    lo, hi = rows[0].threshold, rows[-1].threshold
    if hi <= lo:
        raise SystemExit("cần ít nhất 2 ngưỡng khác nhau")
    css = ["text{font-family:system-ui,-apple-system,'Segoe UI',sans-serif;font-size:12px;fill:#666666}",
           ".title{font-size:15px;font-weight:600;fill:#191919}", ".grid{stroke:#e7e7e7;stroke-width:1}",
           ".axis{stroke:#c2c2c2;stroke-width:1}", ".mark{stroke:#666666;stroke-width:1;stroke-dasharray:4 4}",
           ".bg{fill:#ffffff}", ".val{fill:#191919;font-weight:600}"]
    dark = ["text{fill:#9c9c9c}", ".title,.val{fill:#efefef}", ".grid{stroke:#303030}", ".axis{stroke:#474747}",
            ".mark{stroke:#9c9c9c}", ".bg{fill:#191919}"]
    for i, (_, _, light, night) in enumerate(SERIES):
        css.append(f".s{i}{{stroke:{light}}} .d{i}{{fill:{light}}}")
        dark.append(f".s{i}{{stroke:{night}}} .d{i}{{fill:{night}}}")
    out = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" width="{W}" height="{H}" role="img" '
           f'aria-labelledby="t d">',
           '<title id="t">Precision, recall và F1 theo ngưỡng điểm tương đồng danh tính</title>',
           f'<desc id="d">300 cặp có nhãn, ngưỡng {lo:.2f} đến {hi:.2f}. Số liệu đầy đủ ở bảng trong '
           'docs/testcases/US-40.md.</desc>',
           f"<style>{''.join(css)} @media (prefers-color-scheme: dark){{{''.join(dark)}}}</style>",
           f'<rect class="bg" width="{W}" height="{H}"/>',
           f'<text class="title" x="{LEFT}" y="24">Precision / recall / F1 theo ngưỡng (US-40, 300 cặp)</text>']
    for v in (0, 0.25, 0.5, 0.75, 1.0):  # lưới ngang mờ + nhãn trục y
        y = _y(v)
        out.append(f'<line class="{"axis" if v == 0 else "grid"}" x1="{LEFT}" x2="{W - RIGHT}" y1="{y:.1f}" '
                   f'y2="{y:.1f}"/>')
        out.append(f'<text x="{LEFT - 8}" y="{y + 4:.1f}" text-anchor="end">{v:.2f}</text>')
    for r in rows:  # nhãn trục x
        out.append(f'<text x="{_x(r.threshold, lo, hi):.1f}" y="{H - BOTTOM + 18}" text-anchor="middle">'
                   f'{r.threshold:.2f}</text>')
    out.append(f'<text x="{(LEFT + W - RIGHT) / 2:.0f}" y="{H - 14}" text-anchor="middle">Ngưỡng điểm (gợi ý khi '
               f'điểm ≥ ngưỡng)</text>')
    if lo <= DEFAULT_THRESHOLD <= hi:
        x = _x(DEFAULT_THRESHOLD, lo, hi)
        out.append(f'<line class="mark" x1="{x:.1f}" x2="{x:.1f}" y1="{TOP}" y2="{H - BOTTOM}"/>')
        out.append(f'<text x="{x + 6:.1f}" y="{H - BOTTOM - 8}">mặc định {DEFAULT_THRESHOLD:.2f}</text>')
    # Nhãn cuối đường: dàn ra nếu 2 đường kết thúc sát nhau
    ends = sorted(((getattr(rows[-1], col), i) for i, (col, *_rest) in enumerate(SERIES)), reverse=True)
    label_y: dict[int, float] = {}
    prev = None
    for v, i in ends:
        y = _y(v) + 4
        if prev is not None and y - prev < 14:
            y = prev + 14
        label_y[i] = prev = y
    for i, (col, name, _, _) in enumerate(SERIES):
        pts = " ".join(f"{_x(r.threshold, lo, hi):.1f},{_y(getattr(r, col)):.1f}" for r in rows)
        out.append(f'<polyline class="s{i}" fill="none" stroke-width="2" stroke-linejoin="round" points="{pts}"/>')
        for r in rows:
            out.append(f'<circle class="d{i}" cx="{_x(r.threshold, lo, hi):.1f}" cy="{_y(getattr(r, col)):.1f}" '
                       f'r="4"><title>{name} ở ngưỡng {r.threshold:.2f}: {getattr(r, col):.3f}</title></circle>')
        out.append(f'<text x="{W - RIGHT + 8}" y="{label_y[i]:.1f}">{name} {getattr(rows[-1], col):.2f}</text>')
    # Chú giải 1 hàng dưới tiêu đề
    lx = LEFT
    for i, (_, name, _, _) in enumerate(SERIES):
        out.append(f'<line class="s{i}" x1="{lx}" x2="{lx + 18}" y1="40" y2="40" stroke-width="2"/>')
        out.append(f'<text x="{lx + 24}" y="44">{name}</text>')
        lx += 110
    best = best_f1(rows)
    out.append(f'<text class="val" x="{W - RIGHT + 8}" y="{_y(0.45):.1f}">F1 cao nhất</text>')
    out.append(f'<text x="{W - RIGHT + 8}" y="{_y(0.45) + 16:.1f}">{best.f1:.3f} ở {best.threshold:.2f}</text>')
    out.append("</svg>")
    return "\n".join(out) + "\n"


def markdown_table(rows: list[Row]) -> str:
    lines = ["| Ngưỡng | TP | FP | FN | TN | Precision | Recall | F1 |", "|---|---|---|---|---|---|---|---|"]
    for r in rows:
        mark = " (mặc định)" if abs(r.threshold - DEFAULT_THRESHOLD) < 1e-9 else ""
        lines.append(f"| {r.threshold:.2f}{mark} | {r.tp} | {r.fp} | {r.fn} | {r.tn} | {r.precision:.3f} | "
                     f"{r.recall:.3f} | {r.f1:.3f} |")
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("csv", type=Path)
    parser.add_argument("--svg", type=Path, default=Path("docs/testcases/img/US-40-threshold.svg"))
    parser.add_argument("--md", action="store_true", help="in bảng markdown")
    args = parser.parse_args(argv)
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")  # console Windows mặc định cp1252, không in được tiếng Việt
    rows = read_rows(args.csv)
    args.svg.parent.mkdir(parents=True, exist_ok=True)
    args.svg.write_text(render_svg(rows), encoding="utf-8")
    best = best_f1(rows)
    print(f"Đã ghi {args.svg}. F1 cao nhất {best.f1:.3f} ở ngưỡng {best.threshold:.2f}")
    if args.md:
        print(markdown_table(rows))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
