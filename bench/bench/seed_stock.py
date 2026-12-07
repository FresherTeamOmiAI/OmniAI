"""Đặt tồn kho 0 cho các SKU của ca "hết hàng" trong `datasets/price-stock.jsonl` (T-15.3), rồi trả lại sau bench.

    python -m bench.seed_stock                    # tồn = 0 cho SKU có expect.out_of_stock, lưu tồn cũ vào reports/
    python -m bench.run --dataset datasets/price-stock.jsonl
    python -m bench.seed_stock --restore          # trả tồn cũ

Đi qua API admin của hub (PUT /api/admin/products/{id}, cùng đường admin sửa trên web), nên tồn mới cũng được đồng bộ
ra 2 sàn. Chỉ dùng với DB thử. Tài khoản: env ADMIN_USERNAME / ADMIN_PASSWORD, mặc định admin/admin như khi dev.
"""

from __future__ import annotations

import argparse
import json
import os
from pathlib import Path

import httpx

ROOT = Path(__file__).resolve().parents[1]
DATASET = ROOT / "datasets" / "price-stock.jsonl"
BACKUP = ROOT / "reports" / "stock-backup.json"  # reports/ đã ignore
FIELDS = ("sku", "name", "brand", "category", "skinTypes", "skinConcerns", "usageTime", "description",
          "ingredientsInci", "sizeMl", "paoMonths", "prices", "stock", "active")


def out_of_stock_skus(dataset: Path) -> list[str]:
    skus = []
    for line in dataset.read_text(encoding="utf-8").splitlines():
        if line.strip():
            sku = json.loads(line).get("expect", {}).get("out_of_stock")
            if sku and sku not in skus:
                skus.append(sku)
    return skus


def find_product(client: httpx.Client, sku: str) -> dict:
    items = client.get("/api/admin/products", params={"q": sku, "size": 20}).raise_for_status().json()["items"]
    for item in items:
        if item["sku"] == sku:
            return client.get(f"/api/admin/products/{item['id']}").raise_for_status().json()
    raise SystemExit(f"Không thấy SKU {sku} trong catalog")


def set_stock(client: httpx.Client, product: dict, stock: int) -> None:
    body = {k: product.get(k) for k in FIELDS}
    body["stock"] = stock
    client.put(f"/api/admin/products/{product['id']}", json=body).raise_for_status()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--dataset", default=str(DATASET))
    parser.add_argument("--restore", action="store_true", help="trả tồn kho đã lưu ở lần đặt 0 trước")
    args = parser.parse_args(argv)
    auth = (os.environ.get("ADMIN_USERNAME") or "admin", os.environ.get("ADMIN_PASSWORD") or "admin")
    with httpx.Client(base_url=args.base_url, timeout=30, auth=auth) as client:
        if args.restore:
            if not BACKUP.exists():
                print("Không có bản lưu tồn kho, không cần trả.")
                return 0
            saved = json.loads(BACKUP.read_text(encoding="utf-8"))
            for sku, stock in saved.items():
                set_stock(client, find_product(client, sku), stock)
                print(f"{sku}: trả tồn {stock}")
            BACKUP.unlink()
            return 0
        saved = json.loads(BACKUP.read_text(encoding="utf-8")) if BACKUP.exists() else {}
        for sku in out_of_stock_skus(Path(args.dataset)):
            product = find_product(client, sku)
            saved.setdefault(sku, product["stock"])  # chạy 2 lần liền không ghi đè tồn gốc bằng 0
            set_stock(client, product, 0)
            print(f"{sku}: tồn {saved[sku]} -> 0")
        BACKUP.parent.mkdir(parents=True, exist_ok=True)
        BACKUP.write_text(json.dumps(saved, indent=2), encoding="utf-8")
        print(f"Đã lưu tồn cũ ở {BACKUP}. Chạy bench xong: python -m bench.seed_stock --restore")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
