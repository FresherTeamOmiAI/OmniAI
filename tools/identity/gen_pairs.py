"""Sinh dữ liệu tổng hợp có nhãn để đo gợi ý liên kết danh tính (US-37, T-37.2).

Mỗi dòng của shared/identity/pairs.jsonl là 1 cặp danh tính kênh (a, b) kèm nhãn:
  label = 1: cùng 1 người (có nhiễu: bỏ dấu, đảo tên, gõ sai, SĐT che/đổi số, địa chỉ khác cách viết...)
  label = 0: 2 người khác nhau, gồm ca dễ (ngẫu nhiên) và ca khó (trùng tên, cùng quận, trùng 3 số cuối SĐT,
             cùng mua sản phẩm bán chạy).

Toàn bộ là dữ liệu giả, không có người thật. Seed cố định nên chạy lại cho đúng file đang commit:
    python tools/identity/gen_pairs.py            # ghi shared/identity/pairs.jsonl
    python tools/identity/gen_pairs.py --check    # chỉ so với file đang có, khác thì mã thoát 1
"""

from __future__ import annotations

import argparse
import csv
import json
import random
import sys
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "shared" / "identity" / "pairs.jsonl"
PRODUCTS = ROOT / "shared" / "catalog" / "products.csv"

SEED = 3702
POSITIVES = 120
HARD_NEGATIVES = 90
EASY_NEGATIVES = 90

# Họ theo tỉ lệ gần với thực tế (Nguyễn chiếm ~38%), để ca "trùng tên" xảy ra tự nhiên.
FAMILY = [("Nguyễn", 38), ("Trần", 11), ("Lê", 9), ("Phạm", 7), ("Hoàng", 5), ("Huỳnh", 5), ("Phan", 4),
          ("Vũ", 4), ("Võ", 4), ("Đặng", 2), ("Bùi", 2), ("Đỗ", 2), ("Hồ", 2), ("Ngô", 2), ("Dương", 1), ("Lý", 1)]
MIDDLE = [("Thị", 40), ("Ngọc", 10), ("Thu", 8), ("Minh", 8), ("Thanh", 8), ("Hoài", 5), ("Bảo", 5), ("Kim", 5),
          ("Phương", 4), ("Văn", 4), ("Gia", 3)]
GIVEN = ["Lan", "Hương", "Linh", "Trang", "Ngọc", "Anh", "Mai", "Hà", "Thảo", "Vy", "Nhung", "Hạnh", "Yến", "Trâm",
         "Quỳnh", "Phương", "Hằng", "My", "Tâm", "Nhi", "Uyên", "Giang", "Chi", "Huyền", "Thư", "Duyên", "Khánh",
         "Nam", "Huy", "Đức"]
EMAIL_DOMAINS = ["gmail.com", "gmail.com", "gmail.com", "yahoo.com", "outlook.com", "fpt.edu.vn"]
PHONE_PREFIX = ["090", "093", "096", "097", "098", "086", "032", "033", "035", "037", "039", "070", "076", "077",
                "081", "083", "085", "088", "091", "094"]

# (tên chuẩn, các cách viết khác, quận/huyện)
PROVINCES = [
    ("Hồ Chí Minh", ["TP.HCM", "TP Hồ Chí Minh", "Ho Chi Minh", "HCM", "Sài Gòn"],
     ["Quận 1", "Quận 3", "Quận 7", "Quận 10", "Bình Thạnh", "Gò Vấp", "Tân Bình", "Phú Nhuận", "Thủ Đức"]),
    ("Hà Nội", ["Ha Noi", "TP Hà Nội", "HN", "Hanoi"],
     ["Cầu Giấy", "Đống Đa", "Ba Đình", "Hai Bà Trưng", "Thanh Xuân", "Hoàng Mai", "Long Biên", "Nam Từ Liêm"]),
    ("Đà Nẵng", ["Da Nang", "TP Đà Nẵng", "DN"], ["Hải Châu", "Thanh Khê", "Sơn Trà", "Ngũ Hành Sơn"]),
    ("Cần Thơ", ["Can Tho", "TP Cần Thơ"], ["Ninh Kiều", "Bình Thủy", "Cái Răng"]),
    ("Hải Phòng", ["Hai Phong", "TP Hải Phòng"], ["Lê Chân", "Ngô Quyền", "Hồng Bàng"]),
    ("Bình Dương", ["Binh Duong"], ["Thủ Dầu Một", "Dĩ An", "Thuận An"]),
    ("Đồng Nai", ["Dong Nai"], ["Biên Hòa", "Long Khánh"]),
    ("Khánh Hòa", ["Khanh Hoa"], ["Nha Trang", "Cam Ranh"]),
]
PROVINCE_WEIGHTS = [34, 26, 8, 6, 6, 8, 6, 6]


def strip_accents(s: str) -> str:
    s = s.replace("đ", "d").replace("Đ", "D")
    return "".join(c for c in unicodedata.normalize("NFD", s) if unicodedata.category(c) != "Mn")


def weighted(rng: random.Random, items):
    return rng.choices([i[0] for i in items], weights=[i[1] for i in items])[0]


def load_skus() -> list[str]:
    with PRODUCTS.open(encoding="utf-8", newline="") as f:
        return [row["sku"] for row in csv.DictReader(f) if row["active"].strip().lower() in ("true", "1", "t")]


class World:
    """Nguồn người giả và sản phẩm; SKU bán chạy được nhiều người mua nên trùng sản phẩm không chứng minh gì."""

    def __init__(self, rng: random.Random, skus: list[str]):
        self.rng = rng
        self.popular = skus[:15]
        self.long_tail = skus[15:]
        self.phones: set[str] = set()

    def phone(self, tail: str | None = None) -> str:
        while True:
            p = self.rng.choice(PHONE_PREFIX) + "".join(self.rng.choice("0123456789") for _ in range(7))
            if tail:
                p = p[:-3] + tail
            if p not in self.phones:
                self.phones.add(p)
                return p

    def basket(self) -> list[str]:
        n_pop = self.rng.randint(0, 2)
        n_tail = self.rng.randint(1, 4)
        return sorted(set(self.rng.sample(self.popular, n_pop) + self.rng.sample(self.long_tail, n_tail)))

    def person(self, name: tuple[str, str, str] | None = None, province: int | None = None,
               district: str | None = None, phone_tail: str | None = None) -> dict:
        rng = self.rng
        family, middle, given = name or (weighted(rng, FAMILY), weighted(rng, MIDDLE), rng.choice(GIVEN))
        p = province if province is not None else rng.choices(range(len(PROVINCES)), PROVINCE_WEIGHTS)[0]
        d = district or rng.choice(PROVINCES[p][2])
        local = strip_accents(rng.choice([f"{given}{family}", f"{given}.{family}", f"{family}{given}"])).lower()
        email = f"{local}{rng.randint(80, 2005)}@{rng.choice(EMAIL_DOMAINS)}"
        return {"family": family, "middle": middle, "given": given, "phone": self.phone(phone_tail), "email": email,
                "province": p, "district": d, "skus": self.basket()}


def full_name(p: dict) -> str:
    return f"{p['family']} {p['middle']} {p['given']}"


def mask(phone: str) -> str:
    # Sàn trả SĐT nhận hàng đã che, chỉ để lộ 3 số cuối (decisions #57; cách che của sàn thật chưa đối chiếu).
    return "*" * (len(phone) - 3) + phone[-3:]


def typo(rng: random.Random, s: str) -> str:
    words = s.split(" ")
    i = max(range(len(words)), key=lambda k: len(words[k]))
    w = words[i]
    j = rng.randrange(1, len(w))
    op = rng.choice(["drop", "swap", "double"])
    if op == "drop":
        w = w[:j] + w[j + 1:]
    elif op == "swap" and j < len(w) - 1:
        w = w[:j] + w[j + 1] + w[j] + w[j + 2:]
    else:
        w = w[:j] + w[j] + w[j:]
    words[i] = w
    return " ".join(words)


def view(rng: random.Random, world: World, p: dict, channel: str, noise: list[str] | None = None) -> dict:
    """Danh tính của người p trên 1 kênh. WEB: tên, email, SĐT đầy đủ (không bắt buộc), SKU đơn web, không địa chỉ.
    Sàn: tên người nhận, SĐT đã che, tỉnh + quận nhận hàng, SKU đơn sàn, không email."""
    noise = noise or []
    name = full_name(p)
    if "name_reorder" in noise:
        name = rng.choice([f"{p['given']} {p['family']}", f"{p['family']} {p['given']}",
                           f"{p['given']} {p['middle']} {p['family']}"])
    if "given_only" in noise:
        name = rng.choice([p["given"], f"Chị {p['given']}", f"{p['given']} {strip_accents(p['family'])[0]}"])
    if "typo" in noise:
        name = typo(rng, name)
    if "no_accent" in noise:
        name = strip_accents(name)
    if "case_space" in noise:
        name = "  ".join(rng.choice([name.upper(), name.lower()]).split(" "))

    phone = p["phone"]
    if "phone_changed" in noise:
        while phone[-3:] == p["phone"][-3:]:  # số mới, khác cả 3 số cuối
            phone = world.phone()
    prov_name, variants, _ = PROVINCES[p["province"]]
    province = rng.choice(variants) if "address_variant" in noise else prov_name
    district = p["district"]
    if "address_moved" in noise:
        district = rng.choice([d for d in PROVINCES[p["province"]][2] if d != district])
    if "address_variant" in noise and rng.random() < 0.5:
        district = strip_accents(district)

    skus = list(p["skus"])
    if "sku_partial" in noise:
        keep = rng.sample(skus, max(1, len(skus) // 2))
        skus = sorted(set(keep + rng.sample(world.long_tail, rng.randint(1, 2))))
    if "sku_disjoint" in noise:
        skus = sorted(rng.sample(world.long_tail, rng.randint(1, 3)))

    if channel == "WEB":
        out = {"channel": channel, "name": name, "phone": phone, "email": p["email"],
               "province": None, "district": None, "skus": skus}
        if "phone_missing" in noise:
            out["phone"] = None
    else:
        out = {"channel": channel, "name": name, "phone": mask(phone), "email": None,
               "province": province, "district": district, "skus": skus}
        if "phone_missing" in noise:
            out["phone"] = None
        if "address_missing" in noise:
            out["province"] = out["district"] = None
    return out


CHANNEL_PAIRS = [("WEB", "SHOPEE"), ("WEB", "TIKTOK"), ("WEB", "SHOPEE"), ("WEB", "TIKTOK"), ("SHOPEE", "TIKTOK")]

# Nhiễu ở phía b của cặp cùng người. Mỗi cặp lấy 1–3 loại, không lấy 2 loại loại trừ nhau.
POSITIVE_NOISE = ["no_accent", "name_reorder", "given_only", "typo", "case_space", "phone_missing", "phone_changed",
                  "address_variant", "address_moved", "address_missing", "sku_partial", "sku_disjoint"]
EXCLUSIVE = [{"name_reorder", "given_only"}, {"phone_missing", "phone_changed"}, {"sku_partial", "sku_disjoint"},
             {"address_missing", "address_variant"}, {"address_missing", "address_moved"}]

HARD_KINDS = ["same_name", "same_name_area", "similar_name_area", "phone_tail", "phone_tail_area", "popular_skus"]


def pick_noise(rng: random.Random) -> list[str]:
    while True:
        chosen = set(rng.sample(POSITIVE_NOISE, rng.choice([1, 2, 2, 3])))
        if not any(pair <= chosen for pair in EXCLUSIVE):
            return [n for n in POSITIVE_NOISE if n in chosen]


def positive(rng, world) -> dict:
    p = world.person()
    ca, cb = rng.choice(CHANNEL_PAIRS)
    noise = pick_noise(rng)
    return {"label": 1, "kind": "positive", "noise": noise, "a": view(rng, world, p, ca),
            "b": view(rng, world, p, cb, noise)}


def hard_negative(rng, world, kind: str) -> dict:
    p = world.person()
    if kind == "same_name":
        q = world.person(name=(p["family"], p["middle"], p["given"]))
    elif kind == "same_name_area":
        q = world.person(name=(p["family"], p["middle"], p["given"]), province=p["province"], district=p["district"])
    elif kind == "similar_name_area":
        q = world.person(name=(p["family"], weighted(rng, MIDDLE), p["given"]), province=p["province"],
                         district=p["district"])
    elif kind == "phone_tail":
        q = world.person(phone_tail=p["phone"][-3:])
    elif kind == "phone_tail_area":
        q = world.person(phone_tail=p["phone"][-3:], province=p["province"])
    else:  # popular_skus: cùng mua 2 SKU bán chạy, cùng tỉnh
        q = world.person(province=p["province"])
        both = rng.sample(world.popular, 2)
        p["skus"] = sorted(set(p["skus"]) | set(both))
        q["skus"] = sorted(set(q["skus"]) | set(both))
    ca, cb = rng.choice(CHANNEL_PAIRS)
    # Nhiễu nhẹ ở b để ca âm không "sạch" hơn ca dương.
    noise = [n for n in rng.sample(["no_accent", "case_space"], rng.randint(0, 1))]
    return {"label": 0, "kind": f"hard_negative:{kind}", "noise": noise, "a": view(rng, world, p, ca),
            "b": view(rng, world, q, cb, noise)}


def easy_negative(rng, world) -> dict:
    p, q = world.person(), world.person()
    ca, cb = rng.choice(CHANNEL_PAIRS)
    return {"label": 0, "kind": "easy_negative", "noise": [], "a": view(rng, world, p, ca),
            "b": view(rng, world, q, cb)}


def generate() -> list[dict]:
    rng = random.Random(SEED)
    skus = load_skus()
    world = World(rng, skus)
    pairs = [positive(rng, world) for _ in range(POSITIVES)]
    pairs += [hard_negative(rng, world, HARD_KINDS[i % len(HARD_KINDS)]) for i in range(HARD_NEGATIVES)]
    pairs += [easy_negative(rng, world) for _ in range(EASY_NEGATIVES)]
    rng.shuffle(pairs)
    return [{"id": f"IDP-{i:03d}", **pair} for i, pair in enumerate(pairs, 1)]


def render(pairs: list[dict]) -> str:
    return "".join(json.dumps(p, ensure_ascii=False) + "\n" for p in pairs)


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--check", action="store_true", help="so với file đang có, không ghi")
    args = ap.parse_args(argv)
    if hasattr(sys.stdout, "reconfigure"):  # console Windows mặc định cp1252, in tiếng Việt sẽ lỗi
        sys.stdout.reconfigure(encoding="utf-8")
        sys.stderr.reconfigure(encoding="utf-8")
    text = render(generate())
    if args.check:
        current = OUT.read_text(encoding="utf-8") if OUT.exists() else ""
        if current != text:
            print(f"{OUT} khác với kết quả sinh lại; chạy: python tools/identity/gen_pairs.py", file=sys.stderr)
            return 1
        print("pairs.jsonl khớp")
        return 0
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with OUT.open("w", encoding="utf-8", newline="\n") as f:
        f.write(text)
    print(f"đã ghi {OUT.relative_to(ROOT)}: {text.count(chr(10))} cặp")
    return 0


if __name__ == "__main__":
    sys.exit(main())
