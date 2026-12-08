"""T-58.14: nhóm hoạt chất của tools (sinh migration) khớp INCI_GROUPS của ai-brain và migration V15 / V24 / V43.
Chạy: python -m pytest tools/catalog -q"""

import ast
import re
from pathlib import Path

import csv_to_sql
import normalize_inci

ROOT = Path(__file__).resolve().parents[2]
MIGRATIONS = ROOT / "backend" / "src" / "main" / "resources" / "db" / "migration"
UPDATE = re.compile(r"UPDATE ingredient SET active_group = '(\w+)'.*?IN \(([^)]*)\)", re.S)


def brain_groups() -> dict[str, str]:
    tree = ast.parse((ROOT / "ai-brain" / "app" / "rules" / "ingredients.py").read_text(encoding="utf-8"))
    for node in tree.body:
        if isinstance(node, ast.AnnAssign) and getattr(node.target, "id", "") == "INCI_GROUPS":
            return ast.literal_eval(node.value)
    raise AssertionError("không thấy INCI_GROUPS")


def flat(groups: dict[str, list[str]]) -> dict[str, str]:
    return {name: group for group, names in groups.items() for name in names}


def test_tools_list_matches_brain():
    assert flat(normalize_inci.ACTIVE_GROUPS) == brain_groups()
    assert csv_to_sql.ACTIVE_GROUPS is normalize_inci.ACTIVE_GROUPS


def test_migrations_cover_brain_list():
    mapped: dict[str, str] = {}
    for name in ("V24__normalize_inci.sql", "V43__ingredient_active_group_derivatives.sql"):
        for group, names in UPDATE.findall((MIGRATIONS / name).read_text(encoding="utf-8")):
            for literal in re.findall(r"'([^']*)'", names):
                mapped[literal] = group
    assert mapped == brain_groups()
