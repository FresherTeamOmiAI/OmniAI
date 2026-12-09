# Hướng dẫn kênh bán hàng: TikTok Shop, Shopee và chat (OmniAI)

> Cập nhật: 2026-12-05 · T-46.3 bản nháp 1 (TuTM). Ảnh chụp từ bản chạy local với 2 simulator, LLM thật, dữ liệu mẫu.
> Mục cuối "Diễn tập" **chưa chạy** với người ngoài team.

Tài liệu cho người **vận hành và demo kênh**: chạy 2 sàn giả lập, nhắn tin như người mua, xem hub trả lời, liên kết
tài khoản sàn với tài khoản web, chuyển nhân viên, giả lập lỗi mạng, xem độ trễ và chi phí. Phần quản trị sản phẩm,
khuyến mãi, đơn có ở [hướng dẫn admin](../admin/README.md); phần bot tư vấn ở [tài liệu AI](../ai/README.md).

Cửa hàng là bản thử nghiệm: không bán hàng thật. Shopee và TikTok Shop là **simulator** (sàn giả lập chạy trên máy,
cùng hợp đồng API với sàn thật). Mỗi mục có: **làm gì**, **các bước**, **kết quả đúng**.

## Mục lục
0. [Khởi động và kết nối](#0-khởi-động-và-kết-nối)
1. [Một tin nhắn đi qua hệ thống thế nào](#1-một-tin-nhắn-đi-qua-hệ-thống-thế-nào)
2. [Nhắn tin như người mua](#2-nhắn-tin-như-người-mua)
3. [Chuyển nhân viên](#3-chuyển-nhân-viên)
4. [Liên kết tài khoản sàn với tài khoản web](#4-liên-kết-tài-khoản-sàn-với-tài-khoản-web)
5. [Gộp / tách danh tính (admin)](#5-gộp--tách-danh-tính-admin)
6. [Đơn, khuyến mãi, duyệt sản phẩm, đánh giá từ sàn](#6-đơn-khuyến-mãi-duyệt-sản-phẩm-đánh-giá-từ-sàn)
7. [Giả lập lỗi mạng (trùng, trễ, sai thứ tự)](#7-giả-lập-lỗi-mạng-trùng-trễ-sai-thứ-tự)
8. [Độ trễ và chi phí của bot](#8-độ-trễ-và-chi-phí-của-bot)
9. [Sự cố thường gặp](#9-sự-cố-thường-gặp)
10. [Diễn tập](#10-diễn-tập)

---

## 0. Khởi động và kết nối

1. Khởi động như [hướng dẫn admin, mục 0](../admin/README.md#0-khởi-động-hệ-thống): `tools\systembat\run-all.bat`
   mở Brain, Backend, TikTok Sim, Shopee Sim, Web. Cần `LLM_API_KEY` trong `.env` để bot trả lời.
2. Ủy quyền TikTok Shop cho hub như [hướng dẫn admin, mục 2](../admin/README.md#2-kết-nối-tiktok-shop-làm-1-lần).
   **Mỗi lần tắt / bật lại simulator TikTok phải ủy quyền lại** (simulator giữ token trong bộ nhớ).
3. Shopee không cần ủy quyền: khoá `SHOPEE_PARTNER_ID/KEY`, `SHOPEE_SHOP_ID`, `SHOPEE_ACCESS_TOKEN` trong `.env` dùng
   chung cho simulator và backend.

| Địa chỉ | Là gì |
|---|---|
| http://localhost:8090/ui | Simulator TikTok Shop: Chat, Sản phẩm, Đơn hàng, API hub gọi, Webhook, Điều khiển |
| http://localhost:8091/ui | Simulator Shopee: Chat, Sản phẩm, Đơn hàng, Đánh giá, API hub gọi, Push, Điều khiển |
| http://localhost:5173 | Cửa hàng web (có khung chat) và các màn **Admin ·** (đăng nhập `admin` / `admin`) |

**Kết quả đúng:** góc phải trên của `:8090/ui` hiện **OAuth: 1 token hợp lệ**; của `:8091/ui` hiện **Push: hub nhận**
sau tin đầu tiên.

## 1. Một tin nhắn đi qua hệ thống thế nào

```
Người mua (simulator / web) ──webhook TikTok · push Shopee · WebSocket web──▶ Hub (backend)
    Hub: chống trùng (Redis) → lưu tin → AI Brain trả lời → luật kênh (policy) lọc câu → lưu câu ra
Hub ──Send Message (TikTok) · send_message (Shopee) · WebSocket (web)──▶ Người mua
```

- Mỗi sàn có **luật riêng**: Shopee cấm nhắc kênh khác, số điện thoại, link; TikTok cấm hứa hẹn chữa bệnh... Câu vi
  phạm bị sửa hoặc thay bằng câu an toàn trước khi gửi (xem ở **Admin · Hội thoại**, câu bị chặn tô đỏ, bị sửa tô vàng).
- Sàn gửi lại cùng một webhook / push (mạng chập chờn) thì hub chỉ trả lời **1 lần** (US-29).
- Hub ghi thời gian trả lời và số token của từng câu (mục 8).

## 2. Nhắn tin như người mua

**TikTok Shop** (`:8090/ui`, tab **Chat**):
1. Bấm **+ Buyer mới** (hoặc gõ `buyer_user_id` bất kỳ), gõ câu hỏi hoặc bấm một câu mẫu ("Da dầu mụn dùng được
   không ạ?", "Cho mình xin số zalo để tư vấn nhé"...), **Gửi**.
2. Chờ 3–6 giây.

![Chat trên simulator TikTok](img/01-tiktok-chat.png)

**Kết quả đúng:** dưới tin của người mua có câu của shop (nhãn ROBOT). Tab **Webhook** có dòng `NEW_MESSAGE` giao
thành công (HTTP 200); tab **API hub gọi** có `Send Message` của hub.

![Tab Webhook](img/02-tiktok-webhook.png)

**Shopee** (`:8091/ui`, tab **Chat**): như trên; tab **Push** ghi push code 10 đã giao cho hub, hub trả lời qua
`v2.sellerchat.send_message`.

![Chat trên simulator Shopee](img/05-shopee-chat.png)

**Web**: mở http://localhost:5173, bấm nút chat góc phải dưới. Web có thẻ sản phẩm bấm được; sàn chỉ nhận chữ.

Thử luật kênh: trên Shopee gõ "Cho mình xin zalo nhé": câu trả lời **không** có zalo, số điện thoại hay link.

## 3. Chuyển nhân viên

1. Người mua gõ "cho mình gặp nhân viên" (TikTok, Shopee hay web đều được).
2. Hub trả câu "đã chuyển cuộc trò chuyện cho nhân viên", bot **ngừng trả lời** hội thoại đó.
3. Admin mở **Admin · Hội thoại** → tab **Hàng chờ nhân viên**, mở hội thoại, **Nhận hội thoại**, gõ câu trả lời →
   **Gửi**. Câu đi qua luật của đúng sàn: câu có zalo / số điện thoại trên Shopee bị chặn và báo luật bị khớp.
4. Xong thì **Trả cho bot**.

![Hàng chờ nhân viên](img/08-hang-cho.png)

**Kết quả đúng:** câu của admin hiện trong chat của simulator (TikTok: vai CUSTOMER_SERVICE). Khi AI Brain lỗi, hội
thoại cũng tự vào hàng chờ với lý do "bot lỗi". Chi tiết màn admin: [hướng dẫn admin, mục 6.2](../admin/README.md#62-hàng-chờ-nhân-viên-trả-lời-thay-bot).

## 4. Liên kết tài khoản sàn với tài khoản web

Liên kết để bot nhận ra người mua trên sàn chính là khách đã khai hồ sơ da trên web, và khách xem được đơn mọi kênh.
**Hub không bao giờ tự gộp**: mọi cách đều cần khách đồng ý.

| Cách | Khách làm | Kết quả đúng |
|---|---|---|
| **Mã OMNI** | Web: đăng nhập (email + mã OTP; khi chạy local mã OTP in ở cửa sổ Backend), mở **Liên kết sàn** → **Lấy mã liên kết** → được `OMNI-XXXXXX` (hạn 15 phút). Trên simulator, người mua gõ đúng mã đó vào chat. Quay lại web, tick đồng ý → **Xác nhận** | Chat sàn nhận câu "đã liên kết"; web hiện tài khoản sàn trong danh sách đã liên kết. Gõ sai mã: bot báo "Mã liên kết chưa đúng ... còn N lần thử"; sai 5 lần trong 1 giờ thì tạm khoá |
| **Mã đơn sàn** | Web **Liên kết sàn** → "Hoặc liên kết bằng mã đơn": nhập mã đơn trên sàn + 3 số cuối SĐT nhận hàng | Đơn đó và các đơn khác của tài khoản sàn hiện trong lịch sử đơn của khách |
| **Gợi ý** | Web **Liên kết sàn** hiện thẻ "Có phải bạn cũng mua ở TikTok Shop?" khi hub thấy tài khoản sàn có tên + SĐT + khu vực giống một tài khoản khách đã liên kết. Tick đồng ý → **Đúng, liên kết**, hoặc **Không phải tôi** | Đúng: gắn như 2 cách trên. Không phải tôi: không hỏi lại |

Gỡ liên kết: web **Dữ liệu của tôi** → **Gỡ liên kết** ở tài khoản sàn.

## 5. Gộp / tách danh tính (admin)

**Admin · Danh tính** dành cho nhân viên shop xử lý gợi ý và liên kết sai.

![Admin · Danh tính](img/09-danh-tinh.png)

- Tab **Gợi ý gộp**: danh sách gợi ý của mọi khách, điểm, lý do. **So sánh** mở 2 hồ sơ cạnh nhau (SĐT chỉ hiện 3 số
  cuối). **Duyệt gộp** chỉ báo cho khách là shop đã kiểm tra (thẻ của khách có dòng "Nhân viên shop đã kiểm tra gợi ý
  này"), **khách vẫn phải tự bấm đồng ý**. **Bác, khác người**: khách không thấy gợi ý đó nữa.
- Tab **Khách & liên kết**: tìm khách theo email, xem các tài khoản sàn đã liên kết. **Tách…** → ghi lý do → **Tách
  liên kết**: gỡ ngay; hội thoại và đơn của tài khoản sàn đó không còn tính cho khách, hub không gợi ý lại cặp này.
  **Tính gợi ý**: cho hub tính gợi ý của khách ngay.
- Tab **Nhật ký**: ai làm gì, lúc nào, ghi chú.

## 6. Đơn, khuyến mãi, duyệt sản phẩm, đánh giá từ sàn

Các luồng này chạy tự động giữa hub và sàn; trên simulator xem được từng lời gọi.

| Luồng | Làm ở đâu | Xem kết quả |
|---|---|---|
| Sản phẩm, giá, tồn hub → sàn | **Admin · Sản phẩm** ([admin mục 3](../admin/README.md#3-sản-phẩm)) | Simulator tab **Sản phẩm**; tab **API hub gọi** |
| Sàn duyệt sản phẩm | Simulator tự duyệt theo luật kênh (mô tả có link, SĐT, nhắc sàn khác → từ chối) | Cột **Đồng bộ sàn** trên Admin · Sản phẩm có nhãn duyệt |
| Khuyến mãi hub → sàn | **Admin · Khuyến mãi** | TikTok: http://localhost:8090/sim/promotions; Shopee: http://localhost:8091/sim/ui/promotions |
| Đơn sàn → hub | TikTok `:8090/ui` tab **Đơn hàng** → tạo đơn; Shopee tab **Đơn hàng** | **Admin · Đơn sàn** có đơn trong vài giây, tồn kho hub giảm |
| Xác nhận / huỷ đơn hub → sàn | **Admin · Đơn sàn** ([admin mục 5](../admin/README.md#5-đơn-sàn)) | Simulator: đơn đổi trạng thái |
| Đánh giá sàn → hub | Simulator: mở sản phẩm → thêm đánh giá | Admin · Sản phẩm → **Đánh giá** (hub đọc 5 phút / lần) |

![Đơn hàng trên simulator TikTok](img/04-tiktok-don.png)

## 7. Giả lập lỗi mạng (trùng, trễ, sai thứ tự)

Dùng để chứng minh hub vẫn trả lời **đúng 1 lần** mỗi tin khi sàn gửi lặp / chậm / lộn thứ tự (US-29).

**TikTok**: `:8090/ui` tab **Điều khiển** → mục **Lỗi giả lập**: "Số bản trùng của mỗi webhook" (vd. 2), "Trễ trước
khi gửi webhook" (ms), "Xáo thứ tự" (ms) → **Lưu fault**. Nhắn tin như mục 2. **Tắt hết fault** khi xong.

![Điều khiển simulator TikTok](img/03-tiktok-dieu-khien.png)

**Shopee**: chưa có form trên `/ui`, đặt bằng lệnh (PowerShell):
```powershell
Invoke-RestMethod -Method Post http://localhost:8091/sim/faults -ContentType 'application/json' `
  -Body '{"push_duplicates":2,"push_delay_ms":0,"push_reorder_ms":1500}'
# tắt: gửi lại với 0, 0, 0
```

**Kết quả đúng:** tab **Webhook** / **Push** có nhiều lần giao cùng một tin (dòng `duplicate`), cửa sổ Backend ghi
`... trùng, bỏ qua`; mỗi hội thoại chỉ có **1** câu của shop.

Đo hàng loạt bằng bench (mỗi tin 1 lượt gọi LLM):
```
cd bench
python -m bench.faults --channel tiktok --messages 20 --duplicates 2 --delay-ms 500 --reorder-ms 1500
python -m bench.faults --channel shopee --messages 20 --duplicates 2 --reorder-ms 1500
```
Đạt khi tỉ lệ ≥ 99% (lần chạy 05/12: cả 2 sàn 20/20).

## 8. Độ trễ và chi phí của bot

**Admin · Độ trễ & chi phí**: thời gian từ lúc hub nhận tin tới khi có câu trả lời (gồm gọi AI Brain, chưa gồm gửi
ra sàn) và chi phí token LLM. Lọc theo kênh và khoảng ngày.

![Admin · Độ trễ & chi phí](img/10-do-tre.png)

- Ô **p95**: 95% câu trả lời nhanh hơn số này; mục tiêu dưới 5 giây.
- **Chi phí / hội thoại**: free tier nên là 0đ; dòng nhỏ "nếu trả phí ≈" là ước tính theo bảng giá cấu hình ở backend.
- Bảng cuối trang có đủ số liệu từng kênh (dùng khi cần chép vào báo cáo).
- Câu cố định (mã liên kết, chuyển nhân viên) và câu của nhân viên không tính.

## 9. Sự cố thường gặp

| Hiện tượng | Nguyên nhân thường gặp | Cách xử lý |
|---|---|---|
| Nhắn trên simulator TikTok mà không có câu trả lời; hội thoại vào hàng chờ "gửi tin lỗi" | Simulator TikTok vừa tắt / bật lại nên token hub đang giữ hết hiệu lực | Ủy quyền lại (mục 0, bước 2). Hội thoại đã vào hàng chờ: trả lời thay bot hoặc **Trả cho bot** |
| `:8090/ui` hiện **OAuth: 0 token** | Chưa ủy quyền | Mục 0, bước 2 |
| Shopee không trả lời, tab **Push** ghi lỗi kết nối | Backend chưa chạy, hoặc `SHOPEE_PUSH_CALLBACK_URL` không trỏ về hub | Mở cửa sổ Backend xem đã "Started"; kiểm tra `.env` |
| Bot trả câu "hệ thống tư vấn đang bận..." và hội thoại vào hàng chờ "bot lỗi" | Cửa sổ Brain tắt, `LLM_API_KEY` sai hoặc hết hạn mức | Xem lỗi ở cửa sổ Brain; trong lúc đó trả lời thay bot (mục 3) |
| Gõ mã OMNI mà bot báo "chưa đúng" | Gõ sai, mã hết hạn 15 phút, hoặc đã lấy mã mới (mã cũ mất hiệu lực) | Lấy mã mới trên web, gõ lại |
| Đơn tạo trên simulator không về **Admin · Đơn sàn** | TikTok chưa ủy quyền; Shopee: backend tắt lúc tạo đơn | Ủy quyền / bật backend rồi tạo đơn mới |
| Sản phẩm không lên sàn, nhãn **Lỗi** "không tải được ảnh" | Máy không tới được kho ảnh (Supabase) | Kiểm tra mạng và `SUPABASE_URL` trong `.env`, rồi **Thử lại** |
| Backend không khởi động, lỗi kết nối Postgres | Docker chưa chạy, hoặc máy có Postgres khác chiếm cổng 5432 (vd. trong WSL) | Bật Docker Desktop, `infra-up.bat`; đổi `POSTGRES_PORT` trong `.env` nếu cổng bị chiếm |
| **Admin · Độ trễ & chi phí** trống | Chưa có câu bot nào trong khoảng ngày đã chọn | Nhắn vài tin (mục 2), bấm **7 ngày** |

## 10. Diễn tập

Mục tiêu T-46.3: **người ngoài team tự làm theo tài liệu này được**. Người diễn tập chỉ đọc tài liệu, không được hỏi
nhóm; người quan sát ghi lại chỗ vướng (mục nào, mất bao lâu, đọc nhầm gì).
Cách tổ chức buổi diễn tập và phiếu ghi kết quả in được: [../dien-tap/README.md](../dien-tap/README.md) (T-58.16).

| # | Việc | Đạt khi |
|---|---|---|
| 1 | Khởi động, ủy quyền TikTok (mục 0) | `:8090/ui` hiện **OAuth: 1 token hợp lệ** |
| 2 | Nhắn 1 câu tư vấn trên TikTok và 1 câu trên Shopee (mục 2) | Cả 2 có câu trả lời của shop trong ≤ 10 s |
| 3 | Trên Shopee hỏi xin zalo (mục 2) | Câu trả lời không có zalo / số điện thoại / link |
| 4 | Trên TikTok xin gặp nhân viên, trả lời thay bot rồi trả cho bot (mục 3) | Người mua thấy câu của admin; sau khi trả, bot trả lời lại |
| 5 | Liên kết tài khoản TikTok với tài khoản web bằng mã OMNI (mục 4) | Web hiện TikTok trong danh sách đã liên kết |
| 6 | Admin tách liên kết vừa làm, có ghi lý do (mục 5) | Web không còn TikTok; tab **Nhật ký** có dòng "Tách liên kết" |
| 7 | Bật trùng 2 bản ở simulator TikTok, nhắn 1 tin, rồi tắt fault (mục 7) | Tab Webhook có dòng `duplicate`; hội thoại chỉ có 1 câu của shop |
| 8 | Mở **Admin · Độ trễ & chi phí**, lọc **TikTok Shop** (mục 8) | Thấy p95 của TikTok và số hội thoại khớp số tin đã nhắn |
| 9 | Tắt / bật lại simulator TikTok rồi nhắn tin, tự xử lý theo mục 9 | Người diễn tập tìm được cách ủy quyền lại mà không hỏi nhóm |

### Kết quả các lần diễn tập

| Ngày | Người diễn tập (ngoài team) | Người quan sát | Kết quả | Chỗ vướng / sửa tài liệu |
|---|---|---|---|---|
| | | | | |
