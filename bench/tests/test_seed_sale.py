"""bench.seed_sale: chỉ xoá khuyến mãi "[bench]", tạo 4 khuyến mãi mẫu với mốc giờ tương đối (T-34.2)."""

import json
from datetime import datetime, timezone

import httpx

from bench import seed_sale


def test_seed_replaces_only_bench_promotions(monkeypatch):
    calls = []

    def handler(request):
        calls.append((request.method, request.url.path, request.content))
        if request.method == "GET":
            return httpx.Response(200, json={"content": [{"id": 1, "name": "[bench] cũ"}, {"id": 2, "name": "Sale thật"}]})
        if request.method == "POST":
            return httpx.Response(201, json={"id": 10})
        return httpx.Response(204)

    real_client = httpx.Client
    monkeypatch.setattr(seed_sale.httpx, "Client", lambda **kw: real_client(transport=httpx.MockTransport(handler), **kw))
    assert seed_sale.main(["--base-url", "http://hub"]) == 0
    deletes = [path for method, path, _ in calls if method == "DELETE"]
    assert deletes == ["/api/admin/promotions/1"]
    created = [json.loads(body) for method, _, body in calls if method == "POST"]
    assert [p["channel"] for p in created] == ["WEB", "SHOPEE", "SHOPEE", "TIKTOK"]
    assert all(p["name"].startswith("[bench]") for p in created)


def test_times_are_relative_to_now():
    now = datetime(2026, 12, 4, 3, 0, tzinfo=timezone.utc)
    web = seed_sale.promotions(now)[0]
    assert web["startsAt"] == "2026-12-07T10:00:00+07:00"
