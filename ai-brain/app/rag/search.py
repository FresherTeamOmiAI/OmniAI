"""Tool search_product: lọc loại da, giá, nhóm hàng rồi xếp theo embedding. Owner: ChienPX. T-10.2.

Catalog đọc từ view chatbot_catalog_search được nhớ CATALOG_CACHE_TTL_SECONDS giây (mặc định 120) và dùng chung cho
mọi việc của một câu chat: gợi ý, dòng sản phẩm trong prompt, cách dùng, ảnh (US-43, T-43.4).
Hết TTL thì câu chat vẫn dùng bản cũ trong lúc catalog được làm mới ngầm, và catalog được nạp sẵn lúc khởi động,
nên câu chat không phải chờ database (T-43.5, decisions #50).
"""

import logging
import os
import re
import threading
import time
import unicodedata
from dataclasses import dataclass, replace

import psycopg

from app.catalog_access import run_select
from app.llm.embeddings import EmbeddingError, dot
from app.rag import semantic
from app.rag.embed import cosine, embed
from app.rules.sql_guard import LEGACY_SEARCH_SQL, SEARCH_PAGE_SIZE, SEARCH_SQL, SqlRejected

log = logging.getLogger(__name__)

SKIN = (
    ("da hỗn hợp", "combination"),
    ("da nhạy cảm", "sensitive"),
    ("da thường", "normal"),
    ("da dầu", "oily"),
    ("da khô", "dry"),
)
# Cụm dài đứng trước để "kem chống nắng" không bị nuốt thành nhóm khác.
CATEGORY = (
    ("kem chống nắng", "sunscreen"),
    ("chống nắng", "sunscreen"),
    ("sữa rửa mặt", "cleanser"),
    ("nước tẩy trang", "cleanser"),
    ("tẩy trang", "cleanser"),
    ("kem dưỡng", "moisturizer"),
    ("son dưỡng", "lip-care"),
    ("mặt nạ", "mask"),
    ("serum", "serum"),
    ("toner", "toner"),
)
# Số tiền trong câu hỏi (T-10.4): "300k", "300.000", "300 nghìn", "1 triệu", "1tr", "1.5tr", "1,2 triệu", "1tr5", "2 củ".
# Possessive (Python ≥ 3.11) để "25 tuổi" không bị tách thành "2" + "5".
_NUMBER = r"(\d++(?:[.,]\d++)*+)"
_UNIT = r"(k|nghìn|ngàn|triệu|tr|củ)?"
# Số đi kèm đơn vị khác không phải giá: "từ 2 đến 3 lần", "dưới 25 tuổi", "trên 50ml".
_NOT_MONEY = r"(?!\s*(?:lần|ngày|đêm|tuổi|ml|g\b|gr|gam|%|giờ|phút|tuần|tháng|năm|bước|giọt|spf|pa\b|buổi|tiếng|sản phẩm|sp\b|món))"
# Phần lẻ ("1tr5", "1 triệu 2") chỉ đứng ngay sau tr / triệu / củ.
_AMOUNT = _NUMBER + r"\s*" + _UNIT + r"(?:(?<=[rủu])\s*(\d{1,3})(?![\d.,]))?" + _NOT_MONEY
_RANGE = re.compile(r"(?:từ|khoảng|tầm|giá)?\s*" + _AMOUNT + r"\s*(?:đến|tới|-|–)\s*" + _AMOUNT, re.IGNORECASE)
_AROUND = re.compile(r"(?:tầm|khoảng|cỡ|chừng|tầm giá|khoảng giá)\s*" + _AMOUNT, re.IGNORECASE)
_MAX = re.compile(r"(?:dưới|không quá|tối đa|đổ lại|trở xuống|<=?)\s*" + _AMOUNT, re.IGNORECASE)
_MIN = re.compile(r"(?:trên|hơn|từ|tối thiểu|>=?)\s*" + _AMOUNT, re.IGNORECASE)
_MILLION = {"triệu", "tr", "củ", "trieu", "cu"}
_THOUSAND = {"k", "nghìn", "ngàn", "nghin", "ngan"}
# "tầm 300k" = 300k ± 20%.
AROUND_MARGIN = 0.2
# Hỏi rẻ/đắt nhất thì xếp theo giá của kênh, không theo độ gần câu chữ.
_CHEAPEST = ("rẻ nhất", "giá thấp nhất")
_PRICIEST = ("đắt nhất", "mắc nhất", "giá cao nhất")


def fold(text: str) -> str:
    """Bỏ dấu tiếng Việt, viết thường: "Kem chống nắng" → "kem chong nang"."""
    text = unicodedata.normalize("NFD", text.lower()).replace("đ", "d")
    return "".join(ch for ch in text if unicodedata.category(ch) != "Mn")


# T-45.5: khách gõ không dấu ("kem chong nang cho da dau duoi 300k"). Chỉ dùng khi bản có dấu không khớp gì,
# để câu có dấu giữ đúng hành vi cũ.
SKIN_FOLDED = tuple((fold(phrase), code) for phrase, code in SKIN)
CATEGORY_FOLDED = tuple((fold(phrase), code) for phrase, code in CATEGORY)
# Bản bỏ dấu của "tầm X" không có "cỡ": bỏ dấu thành "co", trùng "có" ("Aveeno có 99.000đ đúng không" bị đọc thành
# tầm 99k và lọc mất chính sản phẩm khách hỏi; lỗi bench price-stock 07/12, T-15.3).
_AROUND_WORDS_FOLDED = r"(?:tam|khoang|chung|tam gia|khoang gia)\s*"
_RANGE_FOLDED, _MAX_FOLDED, _MIN_FOLDED = (
    re.compile(fold(pattern.pattern), re.IGNORECASE) for pattern in (_RANGE, _MAX, _MIN)
)
_AROUND_FOLDED = re.compile(_AROUND_WORDS_FOLDED + fold(_AMOUNT), re.IGNORECASE)

DEFAULT_CACHE_TTL_S = 120.0
# Hết TTL vẫn trả bản cũ trong lúc làm mới ngầm, nhưng bản cũ quá STALE_LIMIT_FACTOR × TTL thì không dùng nữa
# (DB lỗi lâu thì bot báo không có catalog, không nói giá quá cũ).
STALE_LIMIT_FACTOR = 10
_state_lock = threading.Lock()  # giữ _cache và _refreshing, nắm rất ngắn
_load_lock = threading.Lock()  # chỉ 1 lần đọc database tại một thời điểm
_cache: "tuple[float, tuple[ProductRow, ...]] | None" = None
_refreshing = False
# Thời điểm (monotonic) phát hiện view chưa có cột in_stock (DB chưa chạy V42): đọc bằng câu SELECT cũ, mọi sản phẩm
# coi là còn hàng. Sau LEGACY_RETRY_S giây thử lại câu mới, vì backend có thể vừa chạy migration xong (brain khởi động
# trước backend).
_legacy_since: float | None = None
LEGACY_RETRY_S = 600.0


def _spawn(task) -> None:
    """Chạy task ở thread nền. pytest thay hàm này để chạy ngay hoặc chỉ ghi lại."""
    threading.Thread(target=task, name="catalog-refresh", daemon=True).start()


@dataclass(frozen=True)
class ProductRow:
    sku: str
    brand: str
    name: str
    category: str
    skin_types: str
    skin_concerns: str
    usage_time: str
    # None khi sản phẩm chưa có giá ở kênh đó (V13 cho phép). Không gợi ý sản phẩm ở kênh nó không có giá.
    price_web: int | None
    price_shopee: int | None
    price_tiktok: int | None
    description: str = ""
    active: bool = True
    embedding: tuple[float, ...] | None = None
    # INCI theo thứ tự bao bì, cách nhau ", " (V35, T-27.2). Rỗng khi DB cũ chưa có cột hoặc sản phẩm chưa khai.
    ingredients: str = ""
    # Còn hàng hay không (V42, T-58.2): chỉ là cờ, view không lộ số tồn. DB cũ chưa có cột thì coi là còn hàng.
    in_stock: bool = True

    def vector(self) -> tuple[float, ...]:
        return self.embedding if self.embedding is not None else embed(product_text(self))


@dataclass(frozen=True)
class CatalogSnapshot:
    """Các dòng sản phẩm đưa cho LLM và đúng các mức giá trong các dòng đó (whitelist của grounding.py)."""

    lines: tuple[str, ...] = ()
    prices: frozenset[int] = frozenset()


@dataclass(frozen=True)
class Constraints:
    skin: str | None = None
    category: str | None = None
    max_price: int | None = None
    min_price: int | None = None

    @property
    def active(self) -> bool:
        return bool(self.skin or self.category or self.max_price is not None or self.min_price is not None)


def product_text(row: ProductRow) -> str:
    skins = []
    for code in row.skin_types.split(","):
        code = code.strip()
        label = next((phrase for phrase, skin in SKIN if skin == code), "")
        if code:
            skins.append(f"{label} {code}".strip())
    name = row.name
    return " ".join(
        part
        for part in (name, name, row.brand, row.category, " ".join(skins), row.skin_concerns, row.description)
        if part
    )


def _amount(number: str, unit: str | None, tail: str | None, default_unit: str | None = None) -> int | None:
    """Đổi 1 số tiền sang đồng. Không đơn vị: < 10 thì không phải giá, < 1000 thì hiểu là nghìn ("dưới 300" = 300.000đ)."""
    unit = (unit or default_unit or "").lower()
    try:
        if unit in _MILLION:
            # "1.5tr", "1,2 triệu" là số thập phân; "1tr5" = 1,5 triệu, "1 triệu 2" = 1,2 triệu.
            value = float(number.replace(",", "."))
            if tail:
                value += int(tail) / 10 ** len(tail)
            return round(value * 1_000_000)
        if unit in _THOUSAND:
            return round(float(number.replace(",", ".")) * 1_000)
        digits = int(number.replace(".", "").replace(",", ""))
    except ValueError:
        return None
    if digits < 10:
        # "từ 2 đến 3 tuần", "bước 1": số nhỏ không đơn vị không phải giá.
        return None
    return digits * 1000 if digits < 1000 else digits


def parse_price(text: str) -> tuple[int | None, int | None]:
    """(giá tối thiểu, giá tối đa) trong câu hỏi, đồng. Thứ tự ưu tiên: khoảng, "tầm X", "dưới X", "trên X".

    Không thấy gì thì đọc lại trên bản bỏ dấu ("duoi 300k", "tu 200 den 400k").
    """
    found = _parse_price(text.lower(), _RANGE, _AROUND, _MAX, _MIN)
    if found == (None, None):
        found = _parse_price(fold(text), _RANGE_FOLDED, _AROUND_FOLDED, _MAX_FOLDED, _MIN_FOLDED)
    return found


def _parse_price(text: str, range_re, around_re, max_re, min_re) -> tuple[int | None, int | None]:
    for match in range_re.finditer(text):
        if not (match.group(2) or match.group(5) or "từ" in match.group(0) or match.group(0).lstrip().startswith("tu ")):
            continue
        # "từ 200 đến 400k": số đầu mượn đơn vị của số sau.
        low = _amount(match.group(1), match.group(2), match.group(3), default_unit=match.group(5))
        high = _amount(match.group(4), match.group(5), match.group(6), default_unit=match.group(2))
        if low is not None and high is not None:
            return min(low, high), max(low, high)
    for match in around_re.finditer(text):
        value = _amount(*match.groups())
        if value is not None:
            return round(value * (1 - AROUND_MARGIN)), round(value * (1 + AROUND_MARGIN))
    for pattern, is_max in ((max_re, True), (min_re, False)):
        for match in pattern.finditer(text):
            value = _amount(*match.groups())
            if value is not None:
                return (None, value) if is_max else (value, None)
    return None, None


def parse_constraints(question: str) -> Constraints:
    text = question.lower()
    folded = fold(question)
    skin = next((code for phrase, code in SKIN if phrase in text), None)
    if skin is None:
        skin = next((code for phrase, code in SKIN_FOLDED if phrase in folded), None)
    category = next((code for phrase, code in CATEGORY if phrase in text), None)
    if category is None:
        category = next((code for phrase, code in CATEGORY_FOLDED if phrase in folded), None)
    min_price, max_price = parse_price(text)
    return Constraints(skin, category, max_price, min_price)


def channel_price(row: ProductRow, channel: str, owned: bool) -> int | None:
    if owned or channel.upper() == "WEB":
        return row.price_web
    if channel.upper() == "TIKTOK":
        return row.price_tiktok
    return row.price_shopee


def search_product(
    question: str,
    products: list[ProductRow],
    *,
    channel: str = "WEB",
    owned: bool = True,
    limit: int = 3,
    default_skin: str | None = None,
) -> list[ProductRow]:
    """Top sản phẩm active có giá ở kênh này, đúng ràng buộc trong câu hỏi, gần câu hỏi nhất.

    Câu hỏi "rẻ nhất" / "đắt nhất" thì xếp theo giá của kênh, cùng giá thì theo độ gần.
    `default_skin` (loại da trong hồ sơ khách) lọc khi câu hỏi không nêu loại da.
    """
    constraints = parse_constraints(question)
    score = _semantic_score(question, products)
    if score is None:
        # Không có embedder (Groq, thiếu key, test) hoặc gọi lỗi: xếp bằng hash từ vựng như trước T-57.6.
        query_vector = embed(question)

        def score(row: ProductRow) -> float:
            return cosine(query_vector, row.vector())
    matched = []
    for row in products:
        price = channel_price(row, channel, owned)
        if not row.active or price is None:
            continue
        if constraints.category and row.category != constraints.category:
            continue
        skin = constraints.skin or default_skin
        if skin and skin not in {part.strip() for part in row.skin_types.split(",")}:
            continue
        if constraints.max_price is not None and price > constraints.max_price:
            continue
        if constraints.min_price is not None and price < constraints.min_price:
            continue
        matched.append(row)
    if not matched and default_skin and not constraints.skin:
        # Loại da trong hồ sơ (T-19.2) chỉ là ưu tiên: không còn món nào thì tìm như khách chưa có hồ sơ.
        return search_product(question, products, channel=channel, owned=owned, limit=limit)
    matched.sort(key=lambda row: (-score(row), row.name))
    order = _price_order(question)
    if order:
        matched.sort(key=lambda row: order * channel_price(row, channel, owned))
    return matched[:limit]


def _semantic_score(question: str, products: list[ProductRow]):
    """Hàm chấm độ gần theo embedding ngữ nghĩa (T-57.6), hoặc None để dùng hash."""
    from app.rules import scope  # import trễ: scope không phụ thuộc rag

    embedder = scope.current_embedder()
    if embedder is None or not products:
        return None
    # Vector tính cho cả catalog đang nhớ (ổn định), không cho riêng tập con của câu này (T-58.2): tập con đổi theo hồ sơ,
    # tồn kho, hoạt chất nên trước đây mỗi tập con là 1 lượt nhúng lại.
    vectors = semantic.catalog_vectors(embedder, {row.sku: product_text(row) for row in _rows_for_vectors(products)})
    if vectors is None:
        return None
    query = scope.last_query_vector()
    if query is None:
        try:
            query = embedder.embed_one(scope.normalize(question), task="classification")
        except EmbeddingError:
            return None
    return lambda row: dot(query, vectors[row.sku]) if row.sku in vectors else -1.0


def _rows_for_vectors(products: list[ProductRow]) -> list[ProductRow]:
    """Cả catalog đang nhớ nếu nó chứa mọi sản phẩm của câu này (đúng nội dung), không thì chính các sản phẩm đó."""
    with _state_lock:
        cached = _cache
    if cached is None:
        return products
    by_sku = {row.sku: row for row in cached[1]}
    if all(by_sku.get(row.sku) is not None and product_text(by_sku[row.sku]) == product_text(row) for row in products):
        return list(cached[1])
    return products


def _price_order(question: str) -> int:
    text = question.lower()
    if any(phrase in text for phrase in _CHEAPEST):
        return 1
    if any(phrase in text for phrase in _PRICIEST):
        return -1
    return 0


def suggestion_lines(hits: list[ProductRow], channel: str, owned: bool) -> list[str]:
    """Dòng thẻ "1. Hãng — Tên — giá" cho widget. Sản phẩm không có giá ở kênh này bị bỏ."""
    lines = []
    for row in hits:
        amount = channel_price(row, channel, owned)
        if amount is not None:
            lines.append(f"{len(lines) + 1}. {row.brand} — {row.name} — {_vnd(amount)}")
    return lines


def catalog_snapshot(rows: list[ProductRow], channel: str, owned: bool, with_prices: bool = True) -> CatalogSnapshot:
    """Dòng sản phẩm cho prompt. Kênh owned thấy giá cả 3 kênh, kênh sàn chỉ thấy giá của sàn đó.

    with_prices=False (T-44.1): thẻ gợi ý đã hiện giá nên dòng prompt bỏ giá, LLM không có giá để chép lại.
    `prices` vẫn là giá của các dòng đó, để câu LLM lỡ nêu đúng giá trên thẻ không bị xoá.
    """
    lines = []
    prices: set[int] = set()
    for row in rows:
        if owned:
            labelled = (("web", row.price_web), ("Shopee", row.price_shopee), ("TikTok", row.price_tiktok))
            shown = [(label, amount) for label, amount in labelled if amount is not None]
            price_text = "giá " + ", ".join(f"{label} {_vnd(amount)}" for label, amount in shown)
        else:
            amount = channel_price(row, channel, owned)
            shown = [("", amount)] if amount is not None else []
            price_text = f"giá {_vnd(amount)}" if amount is not None else ""
        if not shown:
            continue
        prices.update(amount for _, amount in shown)
        detail = ", ".join(part for part in (row.category, row.skin_types, row.usage_time) if part)
        line = f"{row.brand} — {row.name}" + (f" ({detail})" if detail else "")
        lines.append(line + f" — {price_text}" if with_prices else line)
    return CatalogSnapshot(tuple(lines), frozenset(prices))


def search_page_sql(offset: int) -> str:
    """Một trang 100 SKU, thứ tự sku cố định để ghép đủ catalog."""
    if offset < 0 or offset % SEARCH_PAGE_SIZE != 0:
        raise ValueError("offset trang search phải là bội số của 100")
    base = LEGACY_SEARCH_SQL if _use_legacy_sql() else SEARCH_SQL
    if offset == 0:
        return base
    return f"{base} OFFSET {offset}"


def in_stock_only(rows: list[ProductRow]) -> list[ProductRow]:
    """Bỏ món đang hết hàng khỏi gợi ý, routine và dòng sản phẩm trong prompt (bug E2E-04, T-58.2).

    Hỏi thẳng giá / tồn của 1 món vẫn dùng cả catalog để trả lời đúng "hết hàng".
    """
    return [row for row in rows if row.in_stock]


def cache_ttl() -> float:
    raw = os.getenv("CATALOG_CACHE_TTL_SECONDS", "").strip()
    try:
        return max(0.0, float(raw)) if raw else DEFAULT_CACHE_TTL_S
    except ValueError:
        log.warning("CATALOG_CACHE_TTL_SECONDS không phải số, dùng %.0f", DEFAULT_CACHE_TTL_S)
        return DEFAULT_CACHE_TTL_S


def clear_cache() -> None:
    global _cache, _refreshing, _legacy_since
    with _state_lock:
        _cache = None
        _refreshing = False
        _legacy_since = None


def _use_legacy_sql() -> bool:
    return _legacy_since is not None and time.monotonic() - _legacy_since < LEGACY_RETRY_S


def load_search_rows() -> list[ProductRow] | None:
    """Mọi SKU active của view search. None khi không đọc được database (lỗi không được nhớ).

    - Cache còn hạn: trả ngay.
    - Hết hạn nhưng chưa quá STALE_LIMIT_FACTOR × TTL: trả ngay bản cũ, làm mới ngầm (tối đa 1 lần cùng lúc).
    - Chưa có cache hoặc bản cũ quá giới hạn: đọc đồng bộ. FastAPI chạy /chat trong threadpool, các câu chat tới
      cùng lúc chờ đúng một lần đọc.
    TTL = 0 nghĩa là không cache: lần nào cũng đọc đồng bộ.
    """
    global _refreshing
    ttl = cache_ttl()
    with _state_lock:
        cached = _cache
        age = None if cached is None else time.monotonic() - cached[0]
        if cached is not None and age < ttl:
            return list(cached[1])
        use_stale = cached is not None and ttl > 0 and age < ttl * STALE_LIMIT_FACTOR
        start_refresh = use_stale and not _refreshing
        if start_refresh:
            _refreshing = True
    if use_stale:
        if start_refresh:
            _spawn(_refresh_in_background)
        return list(cached[1])
    return _load_now(ttl)


def prewarm() -> None:
    """Nạp catalog ngầm lúc ai-brain khởi động để câu chat đầu không phải chờ database. Lỗi thì câu chat đầu tự đọc."""
    global _refreshing
    with _state_lock:
        if _cache is not None or _refreshing:
            return
        _refreshing = True
    _spawn(_refresh_in_background)


def _fresh_rows(ttl: float) -> list[ProductRow] | None:
    with _state_lock:
        if _cache is not None and time.monotonic() - _cache[0] < ttl:
            return list(_cache[1])
    return None


def _load_now(ttl: float) -> list[ProductRow] | None:
    with _load_lock:
        # Luồng chờ khoá trong lúc luồng trước (hoặc lần nạp sẵn) vừa đọc xong thì dùng luôn kết quả đó.
        fresh = _fresh_rows(ttl) if ttl > 0 else None
        return fresh if fresh is not None else _read_and_store()


def _read_and_store() -> list[ProductRow] | None:
    global _cache
    loaded = _read_all_rows()
    if loaded is not None:
        with _state_lock:
            _cache = (time.monotonic(), tuple(loaded))
    return loaded


def _refresh_in_background() -> None:
    global _refreshing
    try:
        with _load_lock:
            if _fresh_rows(cache_ttl()) is not None:
                return
            started = time.monotonic()
            loaded = _read_and_store()
            if loaded is None:
                log.warning("Làm mới catalog lỗi, tạm dùng bản cũ (nếu có)")
            else:
                log.info("catalog refreshed rows=%d ms=%.0f", len(loaded), (time.monotonic() - started) * 1000)
    except Exception:  # noqa: BLE001 (thread nền: lỗi lạ không được làm kẹt cờ _refreshing)
        log.exception("Làm mới catalog lỗi")
    finally:
        with _state_lock:
            _refreshing = False


def _read_all_rows() -> list[ProductRow] | None:
    global _legacy_since
    loaded: list[ProductRow] = []
    offset = 0
    while offset <= SEARCH_PAGE_SIZE * 20:
        try:
            rows = run_select(search_page_sql(offset))
        except psycopg.errors.UndefinedColumn:
            if _use_legacy_sql():
                log.warning("Không đọc được chatbot_catalog_search: UndefinedColumn")
                return None
            log.warning("View chatbot_catalog_search chưa có cột in_stock (DB chưa chạy V42): coi mọi món là còn hàng,"
                        " thử lại sau %.0f giây", LEGACY_RETRY_S)
            _legacy_since = time.monotonic()
            loaded, offset = [], 0
            continue
        except (SqlRejected, psycopg.Error, OSError) as error:
            log.warning("Không đọc được chatbot_catalog_search: %s", error.__class__.__name__)
            return None
        loaded.extend(_row_from_record(record) for record in rows)
        if len(rows) < SEARCH_PAGE_SIZE:
            return loaded
        offset += SEARCH_PAGE_SIZE
    log.warning("chatbot_catalog_search dài hơn số trang cho phép")
    return None


def optional_price(value) -> int | None:
    return None if value is None else int(value)


def _row_from_record(record: tuple) -> ProductRow:
    sku, brand, name, category, skin_types, concerns, usage_time, web, shopee, tiktok, description, raw_vector = record[:12]
    inci = record[12] if len(record) > 12 else None
    in_stock = record[13] if len(record) > 13 and record[13] is not None else True
    row = ProductRow(
        sku=sku,
        brand=brand,
        name=name,
        category=category,
        skin_types=skin_types or "",
        skin_concerns=concerns or "",
        usage_time=usage_time or "",
        price_web=optional_price(web),
        price_shopee=optional_price(shopee),
        price_tiktok=optional_price(tiktok),
        description=description or "",
        embedding=_parse_vector(raw_vector),
        ingredients=inci or "",
        in_stock=bool(in_stock),
    )
    # Vector có sẵn trong DB thì parse 1 lần lúc nạp; sản phẩm chưa index thì nhúng 1 lần ở đây, không mỗi câu chat.
    return row if row.embedding is not None else replace(row, embedding=embed(product_text(row)))


def _parse_vector(raw: str | None) -> tuple[float, ...] | None:
    if not raw:
        return None
    body = raw.strip().strip("[]")
    if not body:
        return None
    return tuple(float(part) for part in body.split(","))


def _vnd(amount: int) -> str:
    return f"{amount:,}".replace(",", ".") + "đ"
