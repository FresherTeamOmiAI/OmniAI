"""Test phần không cần hệ thống chạy của bench.e2e: hash kiểu Java, đọc OTP trong log, tách nội dung tin simulator."""

from bench.e2e import CONTACT, RETINOIDS, find_otp, java_hash, phone_last3, text_of


def test_java_hash_giong_string_hashcode() -> None:
    assert java_hash("") == 0
    assert java_hash("Aa") == 2112
    assert java_hash("hello") == 99162322
    assert java_hash("polygenelubricants") == -2147483648  # tràn int: Integer.MIN_VALUE


def test_phone_last3_dung_floormod() -> None:
    # Math.floorMod(Integer.MIN_VALUE, 1000) = 352: số âm vẫn ra 3 chữ số dương, có số 0 đứng đầu khi cần.
    assert phone_last3("polygenelubricants") == "352"
    assert phone_last3("Aa") == "112"
    assert len(phone_last3("lan-e2e-1207101447")) == 3


def test_find_otp_lay_ma_moi_nhat_cua_dung_email() -> None:
    log = ("INFO [DEV] OTP cho lan@example.com: 111111 (hết hạn sau 5 phút)\n"
           "INFO [DEV] OTP cho mai@example.com: 222222 (hết hạn sau 5 phút)\n"
           "INFO [DEV] OTP cho lan@example.com: 333333 (h?t h?n sau 5 ph�t)\n")
    assert find_otp(log, "lan@example.com") == "333333"
    assert find_otp(log, "lan@example") is None  # không khớp nhầm email là tiền tố của email khác
    assert find_otp(log, "khong@co.vn") is None


def test_text_of_tiktok_va_shopee() -> None:
    assert text_of('{"content": "chào shop"}') == "chào shop"  # TikTok: chuỗi JSON
    assert text_of({"text": "Dạ shop chào bạn"}) == "Dạ shop chào bạn"  # Shopee: object
    assert text_of("không phải json") == "không phải json"
    assert text_of(None) == ""


def test_regex_lo_lien_he_va_retinoid() -> None:
    assert CONTACT.search("nhắn zalo 0912345678 nhé")
    assert CONTACT.search("mua trên website rẻ hơn")
    assert not CONTACT.search("Shop hỗ trợ tư vấn ngay trong khung chat này của Shopee")
    assert RETINOIDS.search("Aqua, Retinol, Glycerin")
    assert not RETINOIDS.search("Aqua, Salicylic Acid, Niacinamide")
