"""T-10.4: câu LLM nêu hãng / sản phẩm ngoài các dòng trong prompt không tới khách."""

from app.rules.product_names import CODE, NOTE, strip_unknown_products

CATALOG = ["CeraVe", "La Roche-Posay", "Avène", "Bioré"]


def test_sentence_naming_a_brand_outside_the_shop_is_dropped():
    reply = "Bạn thử CeraVe Foaming Cleanser nhé. Innisfree Volcanic cũng rất hợp da dầu. Rửa mặt 2 lần mỗi ngày."
    cleaned, codes = strip_unknown_products(reply, ["CeraVe"], CATALOG)
    assert codes == [CODE]
    assert "Innisfree" not in cleaned
    assert "CeraVe Foaming Cleanser" in cleaned and "2 lần mỗi ngày" in cleaned
    assert cleaned.endswith(NOTE)


def test_shop_brand_not_in_this_turn_prompt_is_dropped_too():
    cleaned, codes = strip_unknown_products("Avene Cleanance cũng tốt. CeraVe dịu nhẹ.", ["CeraVe"], CATALOG)
    assert codes == [CODE]
    assert "Avene" not in cleaned and "CeraVe dịu nhẹ." in cleaned


def test_brands_in_the_prompt_and_plain_text_are_kept():
    reply = "La Roche-Posay Effaclar hợp da dầu.\nDùng sau bước rửa mặt."
    assert strip_unknown_products(reply, ["La Roche-Posay", "CeraVe"], CATALOG) == (reply, [])
    assert strip_unknown_products("Bạn nên chống nắng mỗi ngày.", [], CATALOG) == ("Bạn nên chống nắng mỗi ngày.", [])


def test_accents_and_case_do_not_hide_a_brand():
    cleaned, codes = strip_unknown_products("Thử LANCOME Genifique xem.", ["CeraVe"], CATALOG)
    assert codes == [CODE] and cleaned == NOTE
