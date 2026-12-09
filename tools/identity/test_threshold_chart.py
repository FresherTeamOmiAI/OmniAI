"""T-40.1: biểu đồ ngưỡng danh tính đọc CSV của IdentityThresholdSweepTest, vẽ SVG hợp lệ, chọn đúng F1 cao nhất."""

import xml.etree.ElementTree as ET

import threshold_chart as tc

CSV = """threshold,tp,fp,fn,tn,precision,recall,f1
0.50,140,20,10,130,0.8750,0.9333,0.9032
0.80,120,0,30,150,1.0000,0.8000,0.8889
0.95,90,0,60,150,1.0000,0.6000,0.7500
"""


def _rows(tmp_path):
    path = tmp_path / "sweep.csv"
    path.write_text(CSV, encoding="utf-8")
    return tc.read_rows(path)


def test_best_f1_and_markdown(tmp_path):
    rows = _rows(tmp_path)
    assert tc.best_f1(rows).threshold == 0.50
    table = tc.markdown_table(rows)
    assert "| 0.80 (mặc định) | 120 | 0 | 30 | 150 | 1.000 | 0.800 | 0.889 |" in table


def test_svg_is_well_formed_with_three_lines_legend_and_default_marker(tmp_path):
    svg = tc.render_svg(_rows(tmp_path))
    root = ET.fromstring(svg)
    ns = "{http://www.w3.org/2000/svg}"
    assert len(root.findall(f"{ns}polyline")) == 3
    texts = [t.text for t in root.iter(f"{ns}text")]
    assert {"Precision", "Recall", "F1"} <= set(texts)
    assert "mặc định 0.80" in texts
    assert "prefers-color-scheme: dark" in svg


def test_main_writes_svg(tmp_path, capsys):
    path = tmp_path / "sweep.csv"
    path.write_text(CSV, encoding="utf-8")
    out = tmp_path / "img" / "chart.svg"
    assert tc.main([str(path), "--svg", str(out), "--md"]) == 0
    assert out.read_text(encoding="utf-8").startswith("<svg")
    assert "F1 cao nhất 0.903 ở ngưỡng 0.50" in capsys.readouterr().out
