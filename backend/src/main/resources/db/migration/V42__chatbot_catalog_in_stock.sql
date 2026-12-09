-- T-58.2 (bug E2E-04): gợi ý sản phẩm của ai-brain không biết món nào đang hết hàng nên có thể gợi ý món hết.
-- View search thêm cờ in_stock (stock > 0). Chỉ lộ cờ còn / hết, KHÔNG lộ số tồn cho role chatbot_reader
-- (số tồn chính xác vẫn chỉ đi qua tool get_price_and_stock → GET /api/products/sku/{sku}).
-- CREATE OR REPLACE VIEW chỉ cho thêm cột ở cuối, nên giữ nguyên thứ tự cột của V35; quyền của chatbot_reader giữ nguyên.
CREATE OR REPLACE VIEW chatbot_catalog_search WITH (security_invoker = false) AS
SELECT p.sku,
       t.brand,
       p.name,
       p.category,
       t.skin_types,
       t.skin_concerns,
       t.usage_time,
       pp.price_web,
       pp.price_shopee,
       pp.price_tiktok,
       p.embedding,
       p.description,
       (SELECT string_agg(i.inci_name, ', ' ORDER BY pi.position)
        FROM product_ingredient pi JOIN ingredient i ON i.id = pi.ingredient_id
        WHERE pi.product_id = p.id) AS ingredients_inci,
       (p.stock > 0) AS in_stock
FROM product p
JOIN product_text_pivot t ON t.product_id = p.id
JOIN product_price_pivot pp ON pp.product_id = p.id
WHERE p.active = true;
