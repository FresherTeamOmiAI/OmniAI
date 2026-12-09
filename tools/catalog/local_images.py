"""Ảnh sản phẩm chạy local thay Supabase Storage (project Supabase cũ không còn từ 05/12/2026, decisions #92).

    pip install -r tools/catalog/requirements.txt          # Pillow, chỉ lệnh fetch cần
    python tools/catalog/local_images.py fetch             # 1 lần: tải lại ảnh từ image_source_url (~7 phút)
    python tools/catalog/local_images.py serve             # hoặc tools/systembat/run-images.bat (run-all.bat tự bật)

fetch: mỗi dòng của shared/catalog/products.csv có image_key + image_source_url mà chưa có file thì tải ảnh gốc trên
Open Beauty Facts (1 request/giây, User-Agent chung của dự án như obf_fetch.py), thu về WebP <= 800 px, <= 150 KB,
ghi shared/catalog/real/images/<image_key> (thư mục đã ignore, ảnh CC BY-SA 3.0).

serve: phục vụ đúng đường dẫn public của Supabase Storage ``/storage/v1/object/public/<bucket>/<key>``, nên backend
(``ProductImages``, connector TikTok/Shopee tải ảnh để upload) không đổi gì: chỉ cần ``SUPABASE_URL=http://localhost:8093``.
Chỉ dùng cho dev / demo trên 1 máy; chạy thật thì dùng lại một object storage (Supabase, S3...).
"""

from __future__ import annotations

import argparse
import csv
import io
import json
import mimetypes
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from obf_fetch import IMAGE_DIR, MAX_BYTES, MAX_SIDE, USER_AGENT
from validate_catalog import DEFAULT_CSV

PUBLIC_PREFIX = "/storage/v1/object/public/"
DEFAULT_PORT = 8093
DEFAULT_BUCKET = "product-images"
MIN_INTERVAL_S = 1.0  # dưới hạn mức tải ảnh của Open Beauty Facts

mimetypes.add_type("image/webp", ".webp")


def resolve(path: str, bucket: str, image_dir: Path) -> Path | None:
    """Đường dẫn URL -> file ảnh, None nếu không hợp lệ hoặc không có.

    Chỉ nhận ``/storage/v1/object/public/<bucket>/<tên file>``: không thư mục con, không ``..``, bỏ query string.
    """
    path = path.split("?", 1)[0].split("#", 1)[0]
    if not path.startswith(PUBLIC_PREFIX):
        return None
    parts = urllib.parse.unquote(path[len(PUBLIC_PREFIX):]).split("/")
    if len(parts) != 2 or parts[0] != bucket:
        return None
    name = parts[1]
    if not name or name in (".", "..") or "\\" in name or ":" in name or name.startswith("."):
        return None
    file = image_dir / name
    return file if file.is_file() else None


def to_webp(raw: bytes) -> bytes:
    """Ảnh bất kỳ -> WebP cạnh dài <= MAX_SIDE, cỡ <= MAX_BYTES (giảm chất lượng dần như obf_fetch.save_webp)."""
    from PIL import Image  # chỉ fetch cần Pillow

    with Image.open(io.BytesIO(raw)) as img:
        img = img.convert("RGB")
        img.thumbnail((MAX_SIDE, MAX_SIDE))
        data = b""
        for quality in (82, 72, 62, 52, 42):
            buffer = io.BytesIO()
            img.save(buffer, "WEBP", quality=quality, method=6)
            data = buffer.getvalue()
            if len(data) <= MAX_BYTES:
                break
    return data


def wanted(csv_path: Path, image_dir: Path) -> list[tuple[str, str]]:
    """(image_key, image_source_url) của các dòng còn thiếu file ảnh."""
    with csv_path.open(encoding="utf-8", newline="") as f:
        rows = list(csv.DictReader(f))
    out = []
    for row in rows:
        key, url = (row.get("image_key") or "").strip(), (row.get("image_source_url") or "").strip()
        if key and url and not (image_dir / key).is_file():
            out.append((key, url))
    return out


def download(url: str) -> bytes:
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                return response.read()
        except urllib.error.HTTPError as error:
            if error.code not in (429, 503) or attempt == 2:
                raise
            print(f"  Open Beauty Facts trả {error.code}, chờ 60 s rồi thử lại", file=sys.stderr)
            time.sleep(60)
    raise RuntimeError("unreachable")


def cmd_fetch(args: argparse.Namespace) -> int:
    image_dir = Path(args.dir)
    todo = wanted(Path(args.csv), image_dir)
    if args.limit:
        todo = todo[:args.limit]
    if not todo:
        print(f"Đủ ảnh trong {image_dir}, không cần tải.")
        return 0
    print(f"Tải {len(todo)} ảnh vào {image_dir} (~{len(todo) * MIN_INTERVAL_S / 60:.0f} phút)...")
    image_dir.mkdir(parents=True, exist_ok=True)
    failed, last = [], 0.0
    for i, (key, url) in enumerate(todo, 1):
        wait = MIN_INTERVAL_S - (time.monotonic() - last)
        if wait > 0:
            time.sleep(wait)
        last = time.monotonic()
        try:
            (image_dir / key).write_bytes(to_webp(download(url)))
        except Exception as error:  # 1 ảnh lỗi không dừng cả lượt
            failed.append(key)
            print(f"  lỗi {key}: {error}", file=sys.stderr)
        if i % 50 == 0 or i == len(todo):
            print(f"  {i}/{len(todo)}")
    print(f"Xong: {len(todo) - len(failed)} ảnh mới, {len(failed)} lỗi" + (f": {', '.join(failed)}" if failed else ""))
    return 1 if failed else 0


class ImageHandler(BaseHTTPRequestHandler):
    bucket = DEFAULT_BUCKET
    image_dir = IMAGE_DIR

    def do_GET(self) -> None:  # noqa: N802 (tên do http.server đặt)
        self._serve(with_body=True)

    def do_HEAD(self) -> None:  # noqa: N802
        self._serve(with_body=False)

    def _serve(self, with_body: bool) -> None:
        file = resolve(self.path, self.bucket, self.image_dir)
        if file is None:
            body = json.dumps({"statusCode": "404", "error": "not_found", "message": "Object not found"}).encode()
            self.send_response(HTTPStatus.NOT_FOUND)
            self.send_header("Content-Type", "application/json")
        else:
            body = file.read_bytes()
            self.send_response(HTTPStatus.OK)
            self.send_header("Content-Type", mimetypes.guess_type(file.name)[0] or "application/octet-stream")
            self.send_header("Cache-Control", "public, max-age=86400")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if with_body:
            self.wfile.write(body)

    def log_message(self, format: str, *args) -> None:  # noqa: A002 (chữ ký của http.server)
        pass  # 1 trang store tải 20 ảnh, không in từng dòng


def cmd_serve(args: argparse.Namespace) -> int:
    ImageHandler.bucket = args.bucket
    ImageHandler.image_dir = Path(args.dir)
    count = len(list(Path(args.dir).glob("*.webp"))) if Path(args.dir).is_dir() else 0
    if count == 0:
        print(f"[canh bao] {args.dir} chưa có ảnh: chạy 'python tools/catalog/local_images.py fetch' trước.")
    server = ThreadingHTTPServer(("127.0.0.1", args.port), ImageHandler)
    print(f"Ảnh sản phẩm ({count} file): http://localhost:{args.port}{PUBLIC_PREFIX}{args.bucket}/<SKU>.webp")
    print(f"Đặt SUPABASE_URL=http://localhost:{args.port} trong .env. Ctrl+C để dừng.")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    sub = parser.add_subparsers(dest="command", required=True)
    fetch = sub.add_parser("fetch", help="tải lại ảnh còn thiếu từ image_source_url")
    fetch.add_argument("--csv", default=str(DEFAULT_CSV))
    fetch.add_argument("--dir", default=str(IMAGE_DIR))
    fetch.add_argument("--limit", type=int, default=0, help="chỉ tải N ảnh đầu (thử)")
    fetch.set_defaults(func=cmd_fetch)
    serve = sub.add_parser("serve", help="phục vụ ảnh theo đường dẫn public của Supabase Storage")
    serve.add_argument("--port", type=int, default=int(os.getenv("IMAGES_PORT") or DEFAULT_PORT))
    serve.add_argument("--bucket", default=os.getenv("SUPABASE_BUCKET") or DEFAULT_BUCKET)
    serve.add_argument("--dir", default=str(IMAGE_DIR))
    serve.set_defaults(func=cmd_serve)
    args = parser.parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
