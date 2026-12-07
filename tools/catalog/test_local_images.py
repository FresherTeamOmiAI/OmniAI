"""Test phần không cần mạng của local_images.py: ánh xạ URL -> file, danh sách ảnh còn thiếu, server trả 200 / 404."""

import sys
import threading
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).parent))

from local_images import PUBLIC_PREFIX, ImageHandler, resolve, wanted  # noqa: E402

BUCKET = "product-images"


@pytest.fixture
def image_dir(tmp_path: Path) -> Path:
    (tmp_path / "OMNI-0001.webp").write_bytes(b"RIFF....WEBP")
    (tmp_path / ".secret").write_text("x")
    (tmp_path / "sub").mkdir()
    (tmp_path / "sub" / "a.webp").write_bytes(b"x")
    return tmp_path


def test_resolve_dung_duong_dan_public(image_dir: Path) -> None:
    assert resolve(f"{PUBLIC_PREFIX}{BUCKET}/OMNI-0001.webp", BUCKET, image_dir) == image_dir / "OMNI-0001.webp"
    # query string (cache bust) bị bỏ qua
    assert resolve(f"{PUBLIC_PREFIX}{BUCKET}/OMNI-0001.webp?v=2", BUCKET, image_dir) == image_dir / "OMNI-0001.webp"


@pytest.mark.parametrize("path", [
    "/storage/v1/object/public/other-bucket/OMNI-0001.webp",  # sai bucket
    f"{PUBLIC_PREFIX}{BUCKET}/OMNI-9999.webp",  # không có file
    f"{PUBLIC_PREFIX}{BUCKET}/sub/a.webp",  # thư mục con
    f"{PUBLIC_PREFIX}{BUCKET}/../OMNI-0001.webp",
    f"{PUBLIC_PREFIX}{BUCKET}/%2e%2e%2fOMNI-0001.webp",  # .. mã hoá URL
    f"{PUBLIC_PREFIX}{BUCKET}/..%5cOMNI-0001.webp",  # backslash mã hoá
    f"{PUBLIC_PREFIX}{BUCKET}/C:%2fWindows%2fwin.ini",
    f"{PUBLIC_PREFIX}{BUCKET}/.secret",  # file ẩn
    f"{PUBLIC_PREFIX}{BUCKET}/",
    "/OMNI-0001.webp",  # sai tiền tố
])
def test_resolve_tu_choi(path: str, image_dir: Path) -> None:
    assert resolve(path, BUCKET, image_dir) is None


def test_wanted_chi_lay_dong_thieu_anh(tmp_path: Path) -> None:
    csv_path = tmp_path / "products.csv"
    csv_path.write_text(
        "sku,image_key,image_source_url\n"
        "A,A.webp,https://img/a.jpg\n"  # đã có file
        "B,B.webp,https://img/b.jpg\n"  # thiếu
        "C,,https://img/c.jpg\n"  # không có key
        "D,D.webp,\n",  # không có nguồn
        encoding="utf-8")
    (tmp_path / "A.webp").write_bytes(b"x")
    assert wanted(csv_path, tmp_path) == [("B.webp", "https://img/b.jpg")]


def test_server_tra_anh_va_404(image_dir: Path) -> None:
    ImageHandler.bucket, ImageHandler.image_dir = BUCKET, image_dir
    server = ThreadingHTTPServer(("127.0.0.1", 0), ImageHandler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    base = f"http://127.0.0.1:{server.server_address[1]}{PUBLIC_PREFIX}{BUCKET}/"
    try:
        with urllib.request.urlopen(base + "OMNI-0001.webp") as response:
            assert response.status == 200
            assert response.headers["Content-Type"] == "image/webp"
            assert response.headers["Access-Control-Allow-Origin"] == "*"
            assert response.read() == b"RIFF....WEBP"
        with pytest.raises(urllib.error.HTTPError) as error:
            urllib.request.urlopen(base + "OMNI-9999.webp")
        assert error.value.code == 404
        assert b"not_found" in error.value.read()
    finally:
        server.shutdown()
        server.server_close()
