# Hướng dẫn sử dụng cho admin cửa hàng (OmniAI)

> Cập nhật: 2026-12-04 · T-46.4 bản nháp 2 (LucVT): thêm xác nhận / huỷ đơn **Shopee** (T-53.3) và đánh giá từ
> **Shopee** (T-55.1). Ảnh chụp từ bản chạy local với simulator, dữ liệu mẫu. Mục cuối "Diễn tập" chưa chạy với người
> ngoài team.

Tài liệu cho người quản lý cửa hàng Lumi (cửa hàng mỹ phẩm thử nghiệm của OmniAI). Đọc từ đầu tới cuối một lần là làm
được mọi việc admin. Mỗi mục có: **làm gì**, **các bước**, **kết quả đúng**. Cửa hàng là bản thử nghiệm: không bán
hàng thật, không thanh toán, không giao hàng. Shopee và TikTok Shop là **simulator** (sàn giả lập chạy trên máy).

## Mục lục
0. [Khởi động hệ thống](#0-khởi-động-hệ-thống)
1. [Đăng nhập](#1-đăng-nhập)
2. [Kết nối TikTok Shop (làm 1 lần)](#2-kết-nối-tiktok-shop-làm-1-lần)
3. [Sản phẩm](#3-sản-phẩm)
4. [Khuyến mãi](#4-khuyến-mãi)
5. [Đơn sàn](#5-đơn-sàn)
6. [Hội thoại và hàng chờ nhân viên](#6-hội-thoại-và-hàng-chờ-nhân-viên)
7. [Thử luật kênh](#7-thử-luật-kênh)
8. [Sự cố thường gặp](#8-sự-cố-thường-gặp)
9. [Diễn tập](#9-diễn-tập)

---

## 0. Khởi động hệ thống

Cần máy Windows đã cài **JDK 21, Maven 3.9+, Python 3.11+, Node.js 20.19+, Docker Desktop** (đang bật).

1. Lần đầu: double-click `tools\systembat\setup.bat`. Mở file `.env` ở thư mục gốc, điền `LLM_API_KEY` (khoá của
   Gemini hoặc Groq do nhóm cấp). Không có khoá thì bot không trả lời được, các màn admin vẫn dùng được.
2. Mỗi lần dùng: double-click `tools\systembat\run-all.bat`. Script mở 5 cửa sổ (Brain, Backend, TikTok Sim, Shopee
   Sim, Web) và tự mở trình duyệt ở http://localhost:5173 khi backend sẵn sàng (khoảng 1 phút).
3. Tắt: `tools\systembat\stop-all.bat`.

| Địa chỉ | Là gì |
|---|---|
| http://localhost:5173 | Cửa hàng web. Các màn admin nằm trên thanh menu: **Admin · Sản phẩm / Khuyến mãi / Đơn sàn / Hội thoại / Thử luật kênh** |
| http://localhost:8090/ui | Simulator TikTok Shop: xem sản phẩm đã đẩy lên, tạo đơn, tạo đánh giá, nhắn tin như người mua |
| http://localhost:8091/ui | Simulator Shopee |

## 1. Đăng nhập

Mỗi người một tài khoản nhân viên (từ 08/12, T-58.6). Lần đầu chạy, hệ thống tạo ADMIN **`admin` / `admin`** từ `ADMIN_USERNAME`, `ADMIN_PASSWORD` trong `.env`; sau đó ADMIN tạo thêm tài khoản ở **Admin · Nhân viên** (`/admin/staff`): vai trò **ADMIN** vào mọi màn, **AGENT** chỉ vào **Admin · Hội thoại** để trả lời thay bot. Phiên đăng nhập là cookie, sống 12 giờ; bấm **Đăng xuất** là hết hiệu lực ngay.

1. Bấm một mục **Admin · …** trên menu.
2. Nhập tên đăng nhập, mật khẩu → **Đăng nhập**.

![Form đăng nhập admin](img/01-dang-nhap.png)

**Kết quả đúng:** hiện màn đã chọn. Đăng nhập một lần dùng được mọi màn admin cho tới khi đóng tab hoặc bấm
**Đăng xuất**. Sai mật khẩu thì form báo lỗi, không vào được.

## 2. Kết nối TikTok Shop (làm 1 lần)

Hub chỉ đẩy sản phẩm, nhận đơn, đọc đánh giá của TikTok Shop sau khi shop **ủy quyền** cho hub.

1. Mở http://localhost:8080/api/admin/channels/tiktok/authorize. Trình duyệt hỏi tài khoản: nhập `admin` / `admin`.
2. Trang trả về một dòng chữ có `"authorizeUrl":"http://localhost:8090/oauth/authorize?..."`. Chép địa chỉ đó (không
   gồm dấu ngoặc kép), dán vào thanh địa chỉ.
3. Trang của TikTok (simulator) hỏi có cho OmniAI truy cập shop không → **Đồng ý**.

**Kết quả đúng:** trang cuối hiện `"shops":[{"shopId":"7494049642642441621","shopName":"OmniAI Beauty (simulator)",
"status":"ACTIVE",...}]`. Từ lúc này cột **Đồng bộ sàn** (mục 3.3) bắt đầu đẩy sản phẩm lên TikTok.

> Tắt / bật lại simulator TikTok thì shop mất ủy quyền: làm lại mục này. Shopee simulator không cần ủy quyền.

## 3. Sản phẩm

Menu **Admin · Sản phẩm**. Bảng có mọi sản phẩm, kể cả đã ẩn: SKU, tên, loại, **giá theo từng kênh** (Web, Shopee,
TikTok Shop), tồn kho, trạng thái, **Đồng bộ sàn**, và các nút Sửa / Lịch sử giá / Đánh giá / Ẩn.

![Danh sách sản phẩm](img/02-san-pham.png)

### 3.1 Tìm, lọc
- Gõ SKU hoặc tên vào ô **Tìm theo SKU hoặc tên…** → **Tìm**.
- Ô **Mọi trạng thái**: chọn **Đang bán** hoặc **Đã ẩn**.
- Bên phải là số sản phẩm khớp. Cuối bảng có **‹ Trước / Sau ›** (20 sản phẩm/trang).

### 3.2 Thêm, sửa, ẩn sản phẩm
1. **+ Thêm sản phẩm** (hoặc **Sửa** ở một dòng) mở form.
2. Điền thương hiệu, tên, loại sản phẩm, buổi dùng, **loại da phù hợp** (chọn ít nhất 1), vấn đề da, thành phần (INCI),
   giá từng kênh, tồn kho. Form ghi chú ngay dưới ô nào có điều kiện.
3. **Lưu thay đổi** (hoặc **Thêm sản phẩm**).

![Form sửa sản phẩm](img/04-sua-san-pham.png)

Lưu ý:
- **SKU không sửa được.** Nhập sai thì ẩn sản phẩm đó rồi tạo SKU mới.
- **Không dùng từ như thuốc** trong tên, mô tả ("trị mụn", "đặc trị", "chữa"): sàn từ chối sản phẩm và bot không được
  nói như vậy.
- **Ẩn**: cửa hàng web không hiện, bot không gợi ý nữa. Không có xoá hẳn. Bấm **Hiện** để bán lại.

**Kết quả đúng:** bảng cập nhật ngay; sản phẩm đã đẩy lên sàn thì cột Đồng bộ sàn chuyển **Đang chờ** rồi
**Đã đồng bộ** sau vài giây (hub tự gửi nội dung, giá, tồn mới lên sàn).

### 3.3 Đồng bộ sàn
Mỗi kênh sàn có một nhãn:

| Nhãn | Nghĩa | Cần làm |
|---|---|---|
| **Đã đồng bộ** | Sàn đã có nội dung, giá, tồn mới nhất | Không |
| **Đang chờ** | Hub đang gửi (tự làm mới 3 giây/lần) | Chờ |
| **Lỗi** | Sàn từ chối hoặc không gọi được | Mở chi tiết, đọc lỗi, sửa sản phẩm rồi **Thử lại** |
| **Chưa đồng bộ** | Sản phẩm chưa có trên sàn đó | Shopee: hiện chưa đẩy tự động (dev liên kết tay); TikTok: kiểm tra đã làm mục 2 |
| **Đang duyệt / Bị từ chối / Bị khoá** | Sàn đang duyệt, từ chối, hoặc khoá sản phẩm | Mở chi tiết, ô **Duyệt trên sàn** có lý do và **Cách sửa** |

Bấm vào nhãn để mở chi tiết: mã trên sàn, từng phần (nội dung, giá, tồn kho), lúc lên sàn, giá trị đang ở trên sàn.
Phần nào **Lỗi** có nút **Thử lại**.

![Chi tiết đồng bộ TikTok Shop](img/03-dong-bo-san.png)

### 3.4 Lịch sử giá
Nút **Lịch sử giá** ở một dòng: mọi lần đổi giá theo kênh (giờ Việt Nam), giá cũ, giá mới, chênh lệch (tăng đỏ, giảm
xanh). Lọc theo kênh bằng chip. Chỉ để xem.

![Lịch sử giá](img/05-lich-su-gia.png)

### 3.5 Đánh giá từ sàn
Nút **Đánh giá** ở một dòng: đánh giá của khách trên Shopee, TikTok Shop cho sản phẩm đó, mới nhất trước. Thẻ trên cùng
là **điểm trung bình và số đánh giá từng sàn**. Tên người mua được che (`N***`). Hub đọc đánh giá **5 phút một lần**,
nên đánh giá mới có thể chưa hiện ngay. Chỉ để xem, không trả lời đánh giá ở đây.

![Đánh giá từ sàn](img/06-danh-gia.png)

> Thử: ở http://localhost:8090/ui (TikTok), mở một sản phẩm, thêm đánh giá; hoặc ở http://localhost:8091/ui (Shopee),
> tab **Đánh giá**, chọn sản phẩm (có thể chọn cả đơn), số sao, nội dung → **Tạo đánh giá**. Sau tối đa 5 phút mở lại
> **Đánh giá** của sản phẩm đó trên hub.
>
> Shopee: hub chỉ đọc đánh giá của sản phẩm **đã liên kết** với Shopee (cột Đồng bộ sàn không phải "Chưa đồng bộ").
> Hiện hub chưa tự đưa sản phẩm lên Shopee nên dev liên kết tay (xem mục 3.3).

## 4. Khuyến mãi

Menu **Admin · Khuyến mãi**. Mỗi khuyến mãi thuộc **đúng một kênh**. Có 2 loại:
- **Voucher**: giảm số tiền cố định cho cả đơn, có mã (vd. `LUMI50`) và đơn tối thiểu.
- **Flash sale**: giá sale riêng cho từng sản phẩm.

![Danh sách khuyến mãi](img/07-khuyen-mai.png)

Các bước thêm:
1. **+ Thêm khuyến mãi**, chọn loại, kênh, tên, thời gian bắt đầu / kết thúc (giờ Việt Nam).
2. Voucher: mã (3–20 chữ không dấu hoặc số), số tiền giảm, đơn tối thiểu. Flash sale: thêm từng SKU và giá sale.
3. Giữ tick **Đang bật** để áp dụng ngay khi tới giờ (bỏ tick = lưu nháp) → **Thêm khuyến mãi**.

![Form thêm khuyến mãi](img/08-them-khuyen-mai.png)

**Kết quả đúng:** dòng mới có nhãn **Đang chạy** / **Sắp diễn ra** / **Hết hạn** / **Đã tắt**. Bot trên mỗi kênh chỉ nói
khuyến mãi của chính kênh đó. Khuyến mãi TikTok Shop được hub đẩy lên sàn (riêng **voucher TikTok** phải tạo trong
Seller Center vì TikTok không có API tạo voucher). Hết giờ thì tự tắt. **Tắt / Bật** để dừng hay chạy lại; **Xoá** có
hỏi xác nhận.

## 5. Đơn sàn

Menu **Admin · Đơn sàn**. Đơn khách đặt trên Shopee, TikTok Shop tự về hub (vài giây sau khi đặt). Bảng có sàn, mã đơn,
giờ đặt, người mua (đã che), sản phẩm, tổng tiền, trạng thái. Lọc theo sàn (chip) và trạng thái.

![Danh sách đơn sàn](img/09-don-san.png)

- **Xác nhận**: hub báo sàn là shop đã nhận đơn và chuẩn bị giao. Đơn TikTok chuyển sang trạng thái chờ đơn vị vận chuyển
  lấy hàng (`AWAITING_COLLECTION`). Đơn Shopee chuyển sang `PROCESSED`: hub tự chọn địa chỉ lấy hàng mặc định của shop
  và **khung giờ lấy hàng sớm nhất** sàn đưa ra.
- **Huỷ…** → chọn lý do (**Hết hàng / Khách yêu cầu / Không giao được**) → **Huỷ đơn** (hoặc **Thôi**). Hub báo sàn huỷ
  đơn và **cộng lại tồn kho**, rồi đẩy tồn mới lên mọi sàn.

![Chọn lý do huỷ đơn](img/10-huy-don.png)

Nút chỉ hiện khi đơn còn xác nhận / huỷ được. Sàn từ chối thì màn báo lỗi và đơn giữ nguyên.

> Thử với Shopee: ở http://localhost:8091/ui tab **Đơn hàng**, chọn sản phẩm có trên hub, để trạng thái `READY_TO_SHIP`,
> tick **Đẩy push tới hub** → **Phát đơn**. Vài giây sau đơn hiện ở **Admin · Đơn sàn**; xác nhận hoặc huỷ xong thì
> trạng thái trong tab Đơn hàng của simulator đổi theo.

## 6. Hội thoại và hàng chờ nhân viên

Menu **Admin · Hội thoại**. Mọi hội thoại của khách trên web, Shopee, TikTok Shop, mới nhất trước.

### 6.1 Xem bot đã trả lời gì
Chọn một hội thoại bên trái. Bên phải là từng tin:
- Câu bot có **Khách nhận (finalText)** là câu khách thật sự thấy. Nếu câu gốc của AI bị luật của kênh sửa, có thêm
  **Câu gốc của AI (rawText)** và danh sách luật đã can thiệp.
- **Tô vàng nhạt** = câu bị sửa theo luật, **tô đỏ nhạt** = câu bị chặn hẳn.
- Lọc: chip kênh, **Từ ngày / Đến ngày**, **Có vi phạm**, **Cần nhân viên**.

![Hội thoại có câu bị sửa theo luật](img/11-hoi-thoai.png)

### 6.2 Hàng chờ nhân viên, trả lời thay bot
Khi khách xin gặp người (vd. "cho mình gặp nhân viên") hoặc bot lỗi, hội thoại vào **Hàng chờ nhân viên** với nhãn
**Chờ nhân viên · lý do** và **bot ngừng trả lời** hội thoại đó.

1. Tab **Hàng chờ nhân viên**, chọn hội thoại.
2. **Nhận hội thoại** (hoặc gõ câu trả lời và **Gửi**: gửi là nhận luôn).
3. Gõ câu trả lời (tối đa 2000 ký tự) → **Gửi**. Câu đi tới khách **qua đúng kênh** (khách TikTok nhận trong chat
   TikTok) và vẫn qua luật của kênh như câu bot.
4. Xong việc: **Trả cho bot** để bot trả lời tiếp.

![Hội thoại đang chờ nhân viên](img/12-hang-cho.png)

![Admin đã trả lời thay bot](img/13-tra-loi-thay-bot.png)

**Kết quả đúng:** câu của bạn hiện với nhãn **Nhân viên admin**; danh sách ghi **admin đang trả lời**. Admin khác bấm
nhận cùng hội thoại thì màn báo ai đang nhận. Câu vi phạm luật kênh thì không gửi và màn chỉ luật bị chặn (vd. Shopee
cấm nhắc tới web / link ngoài); không gửi được tới sàn thì màn báo lỗi để thử lại.

## 7. Thử luật kênh

Menu **Admin · Thử luật kênh**. Gõ một câu hỏi của khách → **Gửi vào 3 kênh**: cùng câu hỏi đi vào Web, Shopee, TikTok
Shop; mỗi kênh hiện **AI trả lời** (câu gốc) và **Khách nhận** (sau luật của kênh). Dùng để kiểm tra bot trước khi demo,
vd. câu "Web shop có rẻ hơn không? cho mình xin link" thì Shopee, TikTok phải bỏ phần nhắc web / link.

![Thử luật kênh](img/14-thu-luat-kenh.png)

> Cần AI Brain đang chạy và `.env` có `LLM_API_KEY`; mỗi lần gửi tốn 3 lượt gọi LLM.

## 8. Sự cố thường gặp

| Hiện tượng | Nguyên nhân thường gặp | Cách xử lý |
|---|---|---|
| Màn admin đá về form đăng nhập | Phiên hết (đóng tab) hoặc backend khởi động lại | Đăng nhập lại |
| Cột Đồng bộ sàn TikTok toàn **Chưa đồng bộ** | Shop chưa ủy quyền, hoặc simulator vừa khởi động lại | Làm lại mục 2 |
| Nhãn **Lỗi** ghi "chưa có ảnh công khai" | Máy không tới được kho ảnh sản phẩm (Supabase) | Kiểm tra mạng / `SUPABASE_URL` trong `.env`, rồi **Thử lại** |
| Đánh giá mới chưa hiện | Hub đọc 5 phút/lần | Chờ tối đa 5 phút, mở lại dialog |
| Đơn TikTok mới không về | Shop chưa ủy quyền hoặc backend tắt lúc đặt đơn | Làm mục 2, đặt đơn thử lại |
| Bot không trả lời, hội thoại vào hàng chờ "bot lỗi" | AI Brain tắt hoặc `LLM_API_KEY` sai / hết hạn mức | Mở cửa sổ Brain xem lỗi; trong lúc đó trả lời thay bot (mục 6.2) |
| Thử luật kênh không ra kết quả | AI Brain tắt | Như trên |

## 9. Diễn tập

Mục tiêu T-46.4: **người ngoài team tự làm theo tài liệu này được**. Người diễn tập chỉ đọc tài liệu, không được hỏi
nhóm; người quan sát ghi lại chỗ vướng.
Cách tổ chức buổi diễn tập và phiếu ghi kết quả in được: [../dien-tap/README.md](../dien-tap/README.md) (T-58.16).

| # | Việc | Đạt khi |
|---|---|---|
| 1 | Khởi động (mục 0), đăng nhập (mục 1) | Vào được Admin · Sản phẩm |
| 2 | Kết nối TikTok (mục 2) | Cột Đồng bộ sàn TikTok có **Đã đồng bộ** |
| 3 | Sửa giá TikTok của 1 sản phẩm (mục 3.2) | Lịch sử giá có dòng mới; chi tiết đồng bộ TikTok có giá mới |
| 4 | Tạo flash sale TikTok cho sản phẩm đó (mục 4) | Nhãn **Đang chạy** |
| 5 | Ở `:8090/ui` đặt 1 đơn, rồi xác nhận trên hub (mục 5) | Đơn đổi trạng thái, sàn thấy đơn đã xác nhận |
| 6 | Đặt 1 đơn khác rồi huỷ với lý do Hết hàng | Đơn huỷ, tồn kho sản phẩm cộng lại |
| 7 | Ở `:8090/ui` nhắn "cho mình gặp nhân viên", rồi trả lời thay bot và trả cho bot (mục 6.2) | Người mua thấy câu của admin trong chat simulator |
| 8 | Ở `:8090/ui` thêm 1 đánh giá, xem trên hub (mục 3.5) | Đánh giá hiện sau ≤ 5 phút |
| 9 | Ở `:8091/ui` phát 2 đơn Shopee; xác nhận đơn 1, huỷ đơn 2 với lý do Khách yêu cầu (mục 5) | Simulator Shopee thấy đơn 1 `PROCESSED`, đơn 2 `CANCELLED`; tồn kho cộng lại cho đơn 2 |

### Kết quả các lần diễn tập

| Ngày | Người diễn tập (ngoài team) | Người quan sát | Kết quả | Chỗ vướng / sửa tài liệu |
|---|---|---|---|---|
| | | | | |
