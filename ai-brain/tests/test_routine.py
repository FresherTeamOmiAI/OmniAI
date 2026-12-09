"""Routine sáng/tối (T-31.1) và luật mang thai / dị ứng (T-31.2). Catalog thật từ CSV, không gọi mạng."""

import pytest

import app.agent.graph as graph
from app.agent.routine import ASK_SKIN, asks_routine, build_routine, routine_text
from app.rules.ingredients import check_items, Item, groups_in_inci
from app.rules.safety import allergen_hit, contraindication, safe_rows
from app.tools.customer_profile import SkinProfile
from tests.test_api import chat
from tests.test_search import catalog_rows

ROWS = catalog_rows()

# 10 hồ sơ mẫu của AC T-31.1.
PROFILES = [
    SkinProfile("oily", ("acne",)),
    SkinProfile("oily", ("acne", "pores"), (), True),
    SkinProfile("dry", ("hydration",)),
    SkinProfile("dry", ("hydration", "aging"), ("hương liệu",)),
    SkinProfile("combination", ("pores", "oil-control")),
    SkinProfile("sensitive", ("sensitivity",), ("cồn",)),
    SkinProfile("sensitive", ("barrier", "sensitivity"), ("hương liệu", "cồn"), True),
    SkinProfile("normal", ("dullness", "dark-spots")),
    SkinProfile("normal", ("aging",), ("paraben",)),
    SkinProfile("combination", ("acne", "dark-spots"), ("BHA",)),
]


def _skin_ok(row, skin):
    return skin in {part.strip() for part in row.skin_types.split(",")}


@pytest.mark.parametrize("profile", PROFILES, ids=lambda p: f"{p.skin_type}-{'+'.join(p.concerns)}")
def test_ten_profiles_get_a_sensible_routine(profile):
    routine = build_routine(profile, ROWS)
    am = [step for step in routine.steps if step.session == "am"]
    pm = [step for step in routine.steps if step.session == "pm"]
    # Sáng có làm sạch, dưỡng ẩm, chống nắng; tối có làm sạch, dưỡng ẩm, không chống nắng.
    assert [s.name for s in am if s.name != "Serum"] == ["Làm sạch", "Dưỡng ẩm", "Chống nắng"]
    assert [s.name for s in pm if s.name != "Hoạt chất"] == ["Làm sạch", "Dưỡng ẩm"]
    assert not any(word in step.row.name.lower() for step in routine.steps for word in ("eye", "olho", "lip"))
    for step in routine.steps:
        row = step.row
        assert row.active and row.price_web is not None
        assert _skin_ok(row, profile.skin_type), (row.sku, profile)
        assert step.session in row.usage_time
        # T-31.2: không còn sản phẩm chống chỉ định.
        assert contraindication(row.ingredients, pregnant=bool(profile.pregnant), allergies=profile.allergies) is None
    for session in (am, pm):
        items = [Item(s.row.name, frozenset(groups_in_inci(s.row.ingredients)), True) for s in session]
        assert check_items(items) == [], [s.row.sku for s in session]
    text = routine_text(routine, profile)
    assert "Buổi sáng" in text and "Buổi tối" in text
    if profile.pregnant:
        assert "bác sĩ" in text


def test_missing_skin_type_asks_first():
    assert build_routine(SkinProfile(concerns=("acne",)), ROWS) is None


def test_routine_questions_are_detected():
    assert asks_routine("Shop lên routine sáng tối cho mình với")
    assert asks_routine("Chu trình chăm sóc da dầu mụn")
    assert not asks_routine("Kem chống nắng cho da dầu")


# --- T-31.2: 100% ca chống chỉ định bị loại ---


def test_every_retinoid_product_is_removed_when_pregnant():
    retinoids = {row.sku for row in ROWS if "retinoid" in groups_in_inci(row.ingredients)}
    assert len(retinoids) >= 10
    kept, removed = safe_rows(ROWS, pregnant=True)
    assert {row.sku for row, _ in removed} == retinoids
    assert not retinoids & {row.sku for row in kept}


@pytest.mark.parametrize(
    ("allergy", "contains"),
    [
        ("cồn", lambda names: {"alcohol", "alcohol denat.", "alcohol denat", "denatured alcohol"} & names),
        ("hương liệu", lambda names: {"parfum", "fragrance", "aroma", "limonene", "linalool"} & names),
        ("paraben", lambda names: any(name.endswith("paraben") for name in names)),
        ("niacinamide", lambda names: "niacinamide" in names),
    ],
)
def test_every_product_with_the_allergen_is_removed(allergy, contains):
    def names(row):
        return {part.strip().lower() for part in row.ingredients.split(",")}

    expected = {row.sku for row in ROWS if contains(names(row))}
    assert expected
    kept, _ = safe_rows(ROWS, pregnant=False, allergies=(allergy,))
    assert not expected & {row.sku for row in kept}, allergy


def test_alcohol_allergy_does_not_ban_fatty_alcohols():
    assert allergen_hit("Aqua, Cetearyl Alcohol, Cetyl Alcohol, Glycerin", "cồn") is None
    assert allergen_hit("Aqua, Alcohol Denat., Glycerin", "cồn") == "alcohol denat."


def test_allergy_by_active_group_and_unknown_product_inci():
    assert allergen_hit("Aqua, Salicylic Acid", "BHA") == "BHA"
    assert contraindication("", pregnant=False, allergies=("hương liệu",)) == "chưa có bảng thành phần để kiểm dị ứng"
    assert contraindication("", pregnant=False) is None


# --- /chat ---


@pytest.fixture
def catalog(monkeypatch):
    monkeypatch.setattr(graph, "load_search_rows", lambda: ROWS)


def test_chat_routine_for_pregnant_oily_acne(catalog):
    body = chat("Mình da dầu mụn, đang mang thai, xin routine sáng tối")
    reply = body["reply"]
    assert "Buổi sáng" in reply and "Buổi tối" in reply and "bác sĩ" in reply
    assert body["products"]
    for card in body["products"]:
        row = next(row for row in ROWS if row.sku == card["sku"])
        assert "retinoid" not in groups_in_inci(row.ingredients)


def test_chat_routine_without_skin_type_asks(catalog):
    assert chat("Shop lên routine cho mình nhé")["reply"] == ASK_SKIN


def test_suggestions_drop_contraindicated_products_for_stored_profile(catalog, monkeypatch):
    monkeypatch.setattr(graph, "fetch_profile", lambda customer_id: SkinProfile("dry", (), ("hương liệu",), True))
    seen = {}

    def capture(request, system_prompt):
        seen["prompt"] = system_prompt
        return "Dạ shop gợi ý ạ."

    monkeypatch.setattr("app.main.provider.generate", capture)
    from fastapi.testclient import TestClient

    from app.main import app

    response = TestClient(app).post(
        "/chat",
        json={"message_id": "m", "channel": "WEB", "channel_owned": True, "user_id": "u", "customer_id": 3,
              "text": "Gợi ý serum cho da khô dưới 1 triệu", "history": []},
    )
    body = response.json()
    assert body["products"] and "prompt" in seen
    for card in body["products"]:
        row = next(row for row in ROWS if row.sku == card["sku"])
        assert contraindication(row.ingredients, pregnant=True, allergies=("hương liệu",)) is None, row.sku
    banned = [row.name for row in ROWS if contraindication(row.ingredients, pregnant=True, allergies=("hương liệu",))]
    assert not any(name in seen["prompt"] for name in banned)


# --- T-58.14: dẫn xuất được tính, chất cùng họ tên nhưng khác tác dụng thì không, đủ 26 chất hương liệu EU cũ ---
@pytest.mark.parametrize("inci, groups", [
    ("Aqua, Hydroxypinacolone Retinoate, Glycerin", {"retinoid"}),
    ("Aqua, Retinyl Propionate", {"retinoid"}),
    ("Aqua, Capryloyl Salicylic Acid", {"bha"}),
    ("Aqua, Betaine Salicylate", {"bha"}),
    ("Aqua, Ethylhexyl Salicylate, Benzyl Salicylate", set()),  # lọc UV, hương liệu
    ("Aqua, Sodium Ascorbyl Phosphate, Ascorbyl Glucoside", set()),  # dẫn xuất vitamin C (decisions #102)
    ("Aqua, Gluconolactone, Bakuchiol", set()),
])
def test_derivative_groups(inci, groups):
    assert groups_in_inci(inci) == groups


def test_retinoid_ester_is_avoided_when_pregnant():
    assert contraindication("Aqua, Retinyl Propionate", pregnant=True) is not None
    assert contraindication("Aqua, Sodium Ascorbyl Phosphate", pregnant=True) is None


@pytest.mark.parametrize("name", ["Evernia Prunastri Extract", "Evernia Furfuracea Extract", "Methyl 2-Octynoate",
                                  "Hydroxyisohexyl 3-Cyclohexene Carboxaldehyde"])
def test_full_eu_26_fragrance_allergens(name):
    assert allergen_hit(f"Aqua, Glycerin, {name}", "hương liệu") is not None
