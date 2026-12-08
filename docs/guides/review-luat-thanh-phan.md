# Phiếu review luật thành phần cho dược sĩ

> Cập nhật: 2026-12-08 · T-58.14 (HungDQ). In ra, dược sĩ / bác sĩ da liễu điền 3 cột cuối. Nhóm sửa code theo phiếu trong 1 PR riêng.
> Code đang áp: `ai-brain/app/rules/ingredients.py` (xung đột, mang thai), `ai-brain/app/rules/safety.py` (dị ứng, mang thai),
> `backend/.../catalog/ActiveGroups.java` + migration V43 (nhóm hoạt chất lưu trên DB). Quyết định: decisions #54, #78, #102.

**Người review:** ______________________ **Chức danh / nơi làm việc:** ______________________ **Ngày:** ____/____/2026

## Hệ thống dùng các luật này thế nào (đọc trước, 2 phút)
- Chatbot bán mỹ phẩm trên web, TikTok Shop, Shopee. Khi khách hỏi "dùng chung A với B được không", hoặc chatbot gợi ý routine,
  **code** (không phải AI) so danh sách thành phần INCI của từng sản phẩm với các luật dưới đây, rồi ghép câu cảnh báo đặt ở
  đầu câu trả lời. AI chỉ được giải thích thêm, không được bỏ cảnh báo.
- Code so **đúng tên INCI** (vd "Salicylic Acid"), không so chuỗi con, nên "Ethylhexyl Salicylate" (lọc UV) không bị tính là BHA.
- Catalog **không có nồng độ**. Một hoạt chất đứng cuối danh sách INCI (lượng rất nhỏ) vẫn bị tính. Hệ thống chấp nhận cảnh báo
  thừa hơn là bỏ sót.
- Xung đột chỉ tính giữa **2 sản phẩm khác nhau** (hoặc 2 hoạt chất khách nhắc). Một sản phẩm tự phối AHA + BHA là công thức của
  hãng, không cảnh báo.
- Mọi câu trả lời liên quan đều kèm khuyến nghị hỏi ý kiến bác sĩ khi có bệnh da, đang điều trị hoặc mang thai.

Cột **Ý kiến**: Đ = đồng ý giữ nguyên, S = cần sửa (ghi cách sửa), B = bỏ luật, T = cần thêm luật.

## A. Nhóm hoạt chất (tên INCI nào thuộc nhóm nào)

| # | Nhóm | Tên INCI code đang tính | Nguồn / lý do | Câu hỏi cho dược sĩ | Ý kiến | Sửa thành | Ghi chú |
|---|---|---|---|---|---|---|---|
| A1 | Retinoid | Retinol, Retinal, Retinaldehyde, Tretinoin, Adapalene | AAD liệt kê retinoid (tretinoin, tazarotene, adapalene) trong nhóm nên tránh khi mang thai [1] | Có thêm Tazarotene, Trifarotene không (thuốc kê đơn, catalog hiện không có)? | | | |
| A2 | Retinoid | Ester: Retinyl Palmitate, Retinyl Acetate, Retinyl Propionate, Retinyl Linoleate (V43) | EU 2024/996 giới hạn retinol, retinyl acetate, retinyl palmitate theo "retinol equivalent" (0,3 % mặt, 0,05 % body lotion), nhãn "Contains Vitamin A" [2] | Ester tác dụng yếu hơn retinol nhiều: có nên vẫn cảnh báo xung đột với AHA / BHA / vitamin C như retinol, hay chỉ giữ luật mang thai? | | | |
| A3 | Retinoid | Hydroxypinacolone Retinoate (HPR) (V43) | Ester của axit retinoic, quảng cáo "ít kích ứng" | HPR có xếp chung nhóm retinoid cho cả xung đột và mang thai không? | | | |
| A4 | Không tính | Bakuchiol | Không phải retinoid về hoá học | Đồng ý không tính? | | | |
| A5 | AHA | Glycolic Acid, Lactic Acid, Mandelic Acid | | Lactic Acid hay có trong công thức với vai trò chỉnh pH / giữ ẩm ở lượng nhỏ (11 SKU). Có nên chỉ tính khi đứng trong ~10 thành phần đầu? | | | |
| A6 | Không tính | PHA: Gluconolactone (5 SKU), Lactobionic Acid | PHA được xem là dịu hơn AHA | Có cần nhóm PHA riêng / gộp vào AHA khi dùng với retinoid không? | | | |
| A7 | Không tính | Citric Acid (121 SKU), Tartaric Acid | Phần lớn là chất chỉnh pH | Đồng ý không tính? | | | |
| A8 | BHA | Salicylic Acid, Capryloyl Salicylic Acid (LHA), Betaine Salicylate (V43) | | LHA và Betaine Salicylate có xếp chung nhóm BHA (cùng luật xung đột) không? | | | |
| A9 | Không tính | Ethylhexyl / Benzyl / Butyloctyl / Sodium Salicylate, Salicyloyl Phytosphingosine | Lọc UV, hương liệu, chất bảo quản: không có tác dụng tẩy da chết | Đồng ý không tính? | | | |
| A10 | BPO | Benzoyl Peroxide | | | | | |
| A11 | Vitamin C | Chỉ Ascorbic Acid (L-AA) | L-AA kém ổn định, cần pH thấp; dẫn xuất (SAP, MAP, Ascorbyl Glucoside) ổn định hơn, pH trung tính, ít kích ứng [5] | Dẫn xuất (Ascorbyl Glucoside 15 SKU, Sodium Ascorbyl Phosphate 10, Ascorbyl Palmitate 10, 3-O-Ethyl Ascorbic Acid 3...) hiện **không** bị tính trong luật xung đột. Đồng ý không? Nếu không, dẫn xuất nào cần tính, với cặp nào? | | | |
| A12 | Axit azelaic | Azelaic Acid | AAFP: azelaic acid, BPO là lựa chọn ưu tiên cho mụn khi mang thai [3] | Có cần luật xung đột nào cho azelaic acid không (hiện không có)? | | | |

## B. Cặp không nên dùng cùng một buổi (câu cảnh báo + cách tách buổi)

Câu khách thấy có dạng: "*X và Y không nên dùng cùng một buổi: <lý do>. Cách dùng: <cách tách>.*"

| # | Cặp | Lý do code đang nói | Cách tách code đang nói | Nguồn | Ý kiến | Sửa thành | Ghi chú |
|---|---|---|---|---|---|---|---|
| B1 | Retinoid + AHA | cùng buổi dễ gây kích ứng: da khô, bong tróc, châm chích | AHA và retinol vào buổi tối của những ngày khác nhau (xen kẽ ngày), buổi sáng chỉ dưỡng ẩm và chống nắng | Tẩy da chết acid làm tăng kích ứng do retinol, nhất là giai đoạn da mới làm quen [4] | | | |
| B2 | Retinoid + BHA | cùng buổi dễ làm da khô, kích ứng | BHA buổi sáng (hoặc buổi tối xen kẽ ngày), retinol buổi tối | [4] | | | |
| B3 | Retinoid + BPO | BPO có thể làm giảm tác dụng của một số retinoid và cộng dồn kích ứng | BPO buổi sáng, retinol buổi tối | BPO + ánh sáng làm phân huỷ > 50 % tretinoin sau ~2 giờ; adapalene thì ổn định [6]. Thông tin thuốc SingHealth: không bôi BPO cùng lúc với tretinoin [7] | Có nên miễn cảnh báo khi retinoid là adapalene (có sản phẩm phối sẵn adapalene + BPO)? | | |
| B4 | Retinoid + vitamin C | cùng buổi dễ kích ứng với da nhạy cảm | vitamin C buổi sáng (trước kem chống nắng), retinol buổi tối | 2 chất cần pH khác nhau; khuyên vitamin C sáng, retinol tối [4] | | | |
| B5 | BPO + vitamin C | BPO oxy hoá vitamin C, làm vitamin C mất tác dụng | vitamin C buổi sáng, BPO buổi tối | BPO là chất oxy hoá mạnh; L-AA dễ bị oxy hoá [5] | | | |
| B6 | AHA + BHA | hai loại tẩy da chết hoá học cùng buổi dễ làm da bị tẩy quá mức | BHA buổi sáng, AHA buổi tối, hoặc mỗi loại 1 buổi tối khác ngày | | Khuyên dùng BHA buổi sáng có ổn không (cần kem chống nắng)? | | |
| B7 | AHA + vitamin C | cùng buổi dễ châm chích và làm vitamin C kém ổn định | vitamin C buổi sáng, AHA buổi tối | | | | |
| B8 | BHA + vitamin C | cùng buổi dễ châm chích, kích ứng | vitamin C buổi sáng, BHA buổi tối | | | | |
| B9 | 2 sản phẩm cùng nhóm retinoid / AHA / BHA / BPO | dùng chồng dễ kích ứng | mỗi buổi chỉ chọn một sản phẩm | | | | |
| B10 | (thiếu?) | | | | Có cặp nào cần thêm (vd retinoid + vitamin C dẫn xuất, BPO + retinoid ester, hoạt chất + đang dùng thuốc trị mụn đường uống)? | | |

## C. Mang thai / cho con bú

| # | Luật code đang áp | Nguồn | Câu hỏi | Ý kiến | Sửa thành | Ghi chú |
|---|---|---|---|---|---|---|
| C1 | Hồ sơ khách ghi mang thai / cho con bú: **loại** mọi sản phẩm có nhóm retinoid khỏi gợi ý, kèm câu "nên hỏi ý kiến bác sĩ" | AAD: tránh retinoid khi mang thai [1]; AAFP: retinoid bôi nên tránh [3] | Gồm cả ester retinyl (A2) và HPR (A3) có hợp lý không? | | | |
| C2 | Salicylic acid: **không** loại | AAD: tránh salicylic acid nồng độ cao (> 2 %); lượng thấp, diện tích nhỏ được xem là an toàn [1][3] | Catalog không có nồng độ. Có nên loại sản phẩm BHA dạng peel / leave-on toàn thân, hoặc chỉ nhắc thêm 1 câu? | | | |
| C3 | BPO, azelaic acid: **không** loại | AAFP: BPO, azelaic acid là lựa chọn ưu tiên cho mụn khi mang thai [3] | Đồng ý? | | | |
| C4 | (thiếu?) | | Có nhóm nào khác cần tránh (hydroquinone, tinh dầu, lọc UV hoá học...)? | | | |

## D. Dị ứng (hồ sơ khách ghi chữ tự do, code đổi thành luật trên INCI)

Sản phẩm không có INCI thì bị loại khi khách có dị ứng (không chứng minh được an toàn).

| # | Khách ghi | Code loại sản phẩm có | Nguồn | Câu hỏi | Ý kiến | Sửa thành | Ghi chú |
|---|---|---|---|---|---|---|---|
| D1 | cồn, alcohol | Alcohol, Alcohol Denat., SD Alcohol, Ethanol, Isopropyl Alcohol. **Không** gồm cồn béo (Cetearyl / Cetyl / Stearyl Alcohol) | Cồn béo là chất làm mềm | Đồng ý? | | | |
| D2 | hương liệu, nước hoa | Parfum, Fragrance, Aroma và 26 chất gây dị ứng hương liệu phải ghi nhãn theo danh sách EU cũ (Limonene, Linalool, Citronellol, Geraniol, Benzyl Salicylate, Evernia Prunastri Extract...; 4 chất cuối thêm ngày 08/12) | EU 2023/1545 mở rộng danh sách phải ghi nhãn lên hơn 80 chất, áp dụng cho sản phẩm đưa ra thị trường sau 31/07/2026 [8] | Có cần cập nhật theo danh sách mới không? | | | |
| D3 | paraben | tên kết thúc bằng "paraben" | | | | | |
| D4 | tinh dầu | "... leaf / peel / flower / bark / herb / needle / rind oil" | | Dầu hạt (Seed Oil) không bị tính: đồng ý? | | | |
| D5 | silicone | tên kết thúc bằng "methicone", "siloxane" | | | | | |
| D6 | sulfate, SLS | sulfate có "lauryl" / "laureth" | | | | | |
| D7 | lưu huỳnh | Sulfur | | | | | |
| D8 | lanolin | tên có "lanolin" | | | | | |
| D9 | mục lạ (vd "niacinamide") | tìm đúng chuỗi đó trong INCI | | | | | |

## E. Câu chữ khách thấy

| # | Câu | Câu hỏi | Ý kiến | Sửa thành |
|---|---|---|---|---|
| E1 | "Nhóm retinoid thường được khuyên tránh khi mang thai/cho con bú, bạn nên hỏi ý kiến bác sĩ." | Câu này đủ mạnh chưa? | | |
| E2 | "Khi mang thai hoặc cho con bú, bạn nên hỏi ý kiến bác sĩ trước khi dùng sản phẩm mới." | | | |
| E3 | Luật `no-medical-claim` thay "điều trị", "chữa", "chữa khỏi", "đặc trị", "trị dứt điểm", "khỏi hẳn", "khỏi 100%", "trị mụn / nám / thâm / sẹo / tàn nhang" bằng "hỗ trợ cải thiện" | Có từ nào khác cần chặn? | | |

## Nguồn
1. American Academy of Dermatology, *Pregnancy skin care*: https://www.aad.org/public/everyday-care/skin-care-secrets/routine/pregnancy-skin-care
2. Commission Regulation (EU) 2024/996 (vitamin A, alpha-arbutin, arbutin trong mỹ phẩm): https://eur-lex.europa.eu/eli/reg/2024/996/oj
3. AAFP, *Common Skin Conditions During Pregnancy* (2023): https://www.aafp.org/pubs/afp/issues/2023/0200/skin-conditions-during-pregnancy.html
4. Patient.info, *Retinol skincare: benefits, side effects and more*: https://patient.info/features/skin-conditions/retinol-skincare-benefits-side-effects-and-more
5. Tổng quan dẫn xuất vitamin C, J Skin Stem Cell (2025): https://brieflands.com/journals/jssc/articles/163798
6. Martin B. et al., *Chemical stability of adapalene and tretinoin when combined with benzoyl peroxide in presence and in absence of visible light* (1998): https://pubmed.ncbi.nlm.nih.gov/9990414/
7. SingHealth, *Topical acne preparations — side effects*: https://www.singhealth.com.sg/patient-care/medicine/topical-acne-preparations/side-effects
8. Commission Regulation (EU) 2023/1545 (ghi nhãn chất gây dị ứng hương liệu): https://eur-lex.europa.eu/eli/reg/2023/1545/oj

Nguồn [4], [5] là tài liệu phổ thông / tổng quan, chưa phải hướng dẫn chuyên môn: nhờ dược sĩ thay bằng nguồn tốt hơn nếu có.

**Kết luận của người review:** ☐ Dùng được cho khách thật như hiện tại ☐ Dùng được sau khi sửa theo phiếu ☐ Chưa dùng được

Chữ ký: ______________________
