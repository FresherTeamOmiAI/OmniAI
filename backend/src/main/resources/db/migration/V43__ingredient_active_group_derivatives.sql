-- T-58.14 (US-58, decisions #102): nhóm hoạt chất của DB khớp đúng danh sách INCI_GROUPS của ai-brain
-- (ai-brain/app/rules/ingredients.py). Từ T-27.1 (04/12) brain đã tính các dẫn xuất dưới đây khi kiểm xung đột / mang thai,
-- nhưng V15 / V24 chỉ gắn nhóm cho tên gốc, nên "sản phẩm nào có retinoid" trên DB trả thiếu.
--   retinoid: các ester retinol (EU 2024/996 tính retinyl acetate / palmitate theo retinol equivalent) và HPR.
--   bha: capryloyl salicylic acid (LHA), betaine salicylate.
-- KHÔNG gắn: dẫn xuất vitamin C (pH trung tính, ổn định hơn nên lý do xung đột của ascorbic acid không áp dụng),
-- muối / ester salicylate dùng làm lọc UV hoặc hương liệu (ethylhexyl, benzyl, butyloctyl salicylate), PHA.
-- Các điểm này nằm trong phiếu review của dược sĩ (docs/guides/review-luat-thanh-phan.md).
-- Chỉ đổi dòng đang NULL: không ghi đè nhóm do admin / chuyên môn đã sửa trên DB dùng chung.
UPDATE ingredient SET active_group = 'retinoid'
 WHERE active_group IS NULL
   AND lower(inci_name) IN ('retinyl propionate', 'retinyl linoleate', 'retinyl acetate', 'hydroxypinacolone retinoate');
UPDATE ingredient SET active_group = 'bha'
 WHERE active_group IS NULL
   AND lower(inci_name) IN ('capryloyl salicylic acid', 'betaine salicylate');
