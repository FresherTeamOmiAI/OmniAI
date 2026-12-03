"""Kiểm tra dữ liệu cặp danh tính (T-37.2). Chạy: python -m pytest tools/identity -q"""

import json
import re

import gen_pairs


def load():
    with gen_pairs.OUT.open(encoding="utf-8") as f:
        return [json.loads(line) for line in f]


def test_file_matches_generator():
    """File đang commit đúng là kết quả của seed cố định: ai sửa tay hoặc đổi script thì phải sinh lại."""
    assert gen_pairs.OUT.read_text(encoding="utf-8") == gen_pairs.render(gen_pairs.generate())


def test_at_least_200_labelled_pairs_with_unique_ids():
    pairs = load()
    assert len(pairs) >= 200
    assert len({p["id"] for p in pairs}) == len(pairs)
    assert {p["label"] for p in pairs} == {0, 1}
    assert sum(p["label"] for p in pairs) == gen_pairs.POSITIVES


def test_negatives_include_every_hard_kind():
    kinds = {p["kind"] for p in load() if p["label"] == 0}
    assert {f"hard_negative:{k}" for k in gen_pairs.HARD_KINDS} | {"easy_negative"} == kinds


def test_every_noise_type_used_and_never_contradictory():
    positives = [p for p in load() if p["label"] == 1]
    used = {n for p in positives for n in p["noise"]}
    assert used == set(gen_pairs.POSITIVE_NOISE)
    for p in positives:
        assert 1 <= len(p["noise"]) <= 3
        assert not any(pair <= set(p["noise"]) for pair in gen_pairs.EXCLUSIVE), p["id"]


def test_channel_shape():
    """WEB có email, SĐT đầy đủ, không địa chỉ; sàn không email, SĐT chỉ lộ 3 số cuối."""
    for p in load():
        assert p["a"]["channel"] != p["b"]["channel"]
        for side in (p["a"], p["b"]):
            assert side["skus"], p["id"]
            if side["channel"] == "WEB":
                assert re.fullmatch(r"[\w.]+@[\w.]+", side["email"])
                assert side["phone"] is None or re.fullmatch(r"0\d{9}", side["phone"])
                assert side["province"] is None and side["district"] is None
            else:
                assert side["email"] is None
                assert side["phone"] is None or re.fullmatch(r"\*{7}\d{3}", side["phone"])


def test_hard_negative_really_collides():
    """Ca âm khó phải trùng đúng thứ nó mô tả, nếu không thì chỉ là ca dễ."""
    for p in load():
        a, b, kind = p["a"], p["b"], p["kind"]
        if kind in ("hard_negative:same_name", "hard_negative:same_name_area"):
            assert gen_pairs.strip_accents(a["name"]).lower().split() == \
                gen_pairs.strip_accents(b["name"]).lower().split(), p["id"]
        if kind.startswith("hard_negative:phone_tail"):
            assert a["phone"][-3:] == b["phone"][-3:], p["id"]
        if kind == "hard_negative:popular_skus":
            assert len(set(a["skus"]) & set(b["skus"])) >= 2, p["id"]
