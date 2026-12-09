-- T-27.2: ai-brain kiểm xung đột hoạt chất theo thành phần thật của sản phẩm (UC-14), nên view search có thêm
-- danh sách INCI theo thứ tự trên bao bì. INCI là thông tin công khai (in trên bao bì, đã có trong GET /api/products).
-- CREATE OR REPLACE chỉ thêm cột ở cuối, giữ nguyên quyền của chatbot_reader.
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
        WHERE pi.product_id = p.id) AS ingredients_inci
FROM product p
JOIN product_text_pivot t ON t.product_id = p.id
JOIN product_price_pivot pp ON pp.product_id = p.id
WHERE p.active = true;
