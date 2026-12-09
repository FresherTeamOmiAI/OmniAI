"""Tạo khuyến mãi mẫu cho dataset `datasets/sale.jsonl` (US-34, T-34.2) qua API admin của hub.

    python -m bench.seed_sale --base-url http://localhost:8080      # admin/admin, hoặc env ADMIN_USERNAME/ADMIN_PASSWORD

Mốc giờ tính từ lúc chạy, nên chạy ngay trước bench. Chỉ dùng với DB thử: xoá các khuyến mãi tên bắt đầu bằng
"[bench]" rồi tạo lại, không đụng khuyến mãi khác.

Giá niêm yết (catalog): CERA-CLE-01 web 369.000 / Shopee 384.000 / TikTok 358.000;
SBM-CLE-01 web 229.000 / Shopee 238.000 / TikTok 222.000.
"""

import argparse
import os
from datetime import datetime, timedelta, timezone

import httpx

PREFIX = "[bench]"
VN = timezone(timedelta(hours=7))


def promotions(now: datetime) -> list[dict]:
    def at(days: float) -> str:
        return (now + timedelta(days=days)).astimezone(VN).isoformat(timespec="seconds")

    return [
        # WEB: CeraVe sắp flash sale 300.000 sau 3 ngày → trên web nên đợi.
        {"channel": "WEB", "type": "FLASH_SALE", "name": f"{PREFIX} Web 12.12", "startsAt": at(3), "endsAt": at(5),
         "items": [{"sku": "CERA-CLE-01", "salePrice": 300000}]},
        # SHOPEE: voucher đang chạy, giảm 20.000 cho đơn từ 300.000.
        {"channel": "SHOPEE", "type": "VOUCHER", "name": f"{PREFIX} Voucher Shopee", "voucherCode": "SHOPEE12",
         "discountAmount": 20000, "minOrderAmount": 300000, "startsAt": at(-1), "endsAt": at(6)},
        # SHOPEE: Some By Mi sắp flash sale 180.000 sau 2 ngày (giảm 24%).
        {"channel": "SHOPEE", "type": "FLASH_SALE", "name": f"{PREFIX} Shopee sale", "startsAt": at(2), "endsAt": at(3),
         "items": [{"sku": "SBM-CLE-01", "salePrice": 180000}]},
        # TIKTOK: Some By Mi đang flash sale 210.000 (giảm 5%).
        {"channel": "TIKTOK", "type": "FLASH_SALE", "name": f"{PREFIX} TikTok sale", "startsAt": at(-1),
         "endsAt": at(4), "items": [{"sku": "SBM-CLE-01", "salePrice": 210000}]},
    ]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Khuyến mãi mẫu cho bench sale (US-34)")
    parser.add_argument("--base-url", default=os.getenv("BENCH_BASE_URL", "http://localhost:8080"))
    args = parser.parse_args(argv)
    auth = (os.getenv("ADMIN_USERNAME", "admin"), os.getenv("ADMIN_PASSWORD", "admin"))
    with httpx.Client(base_url=args.base_url, auth=auth, timeout=10) as client:
        page = client.get("/api/admin/promotions", params={"size": 100}).raise_for_status().json()
        # API admin trả PageResponse {"items", "page", "size", "total"}; "content" là dạng Page cũ của Spring.
        for old in page.get("items", page.get("content", [])):
            if str(old.get("name", "")).startswith(PREFIX):
                client.delete(f"/api/admin/promotions/{old['id']}").raise_for_status()
        for body in promotions(datetime.now(timezone.utc)):
            created = client.post("/api/admin/promotions", json=body)
            if created.status_code >= 300:
                print(f"Lỗi tạo {body['name']}: HTTP {created.status_code} {created.text[:300]}")
                return 1
            print(f"Đã tạo {body['name']} (id {created.json()['id']})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
