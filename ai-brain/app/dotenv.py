"""Nạp file .env của repo khi ai-brain chạy thẳng từ IDE / terminal (T-58.17). Owner: HungDQ.

Trước đây chỉ `tools/systembat/run-brain.bat` nạp hộ (`_env.bat`). Quy tắc giống `_env.bat`: dòng `KEY=VALUE`, bỏ dòng
bắt đầu bằng `#`, giá trị rỗng coi như không đặt, giá trị giữ nguyên từng ký tự (kể cả khoảng trắng cuối, như `_env.bat`). Biến môi trường đã có thì giữ nguyên (biến thật được ưu tiên).
Tìm `.env` ở thư mục chạy rồi lên tối đa 2 cấp cha, hoặc đường dẫn `OMNIAI_DOTENV_FILE`. Tắt bằng `OMNIAI_DOTENV=false`
(pytest tắt trong tests/conftest.py để test không phụ thuộc file .env của máy dev). Không in giá trị ra log.
"""

import os
from pathlib import Path


def locate(start: Path, explicit: str | None = None) -> Path | None:
    if explicit and explicit.strip():
        path = Path(explicit.strip())
        return path if path.is_file() else None
    directory = start
    for _ in range(3):
        candidate = directory / ".env"
        if candidate.is_file():
            return candidate
        if directory.parent == directory:
            break
        directory = directory.parent
    return None


def read(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.lstrip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        key = key.strip()
        if key and value:
            values[key] = value
    return values


def load(environ=os.environ, start: Path | None = None) -> int:
    """Đặt các biến của .env chưa có trong `environ`. Trả số biến đã đặt."""
    if environ.get("OMNIAI_DOTENV", "true").strip().lower() == "false":
        return 0
    path = locate(start or Path.cwd(), environ.get("OMNIAI_DOTENV_FILE"))
    if path is None:
        return 0
    added = 0
    for key, value in read(path).items():
        if key not in environ:
            environ[key] = value
            added += 1
    return added
