# Diễn tập 3 hướng dẫn với người ngoài nhóm

> Cập nhật: 2026-12-08 · T-58.16 (HungDQ). Dùng cho hướng dẫn kênh (T-46.3), hướng dẫn admin (T-46.4), tài liệu AI (T-46.5).
> Phiếu ghi kết quả: [phieu-ket-qua.md](phieu-ket-qua.md) (in ra, mỗi người diễn tập 1 bản).

## Mục đích
Kiểm xem **một người không thuộc nhóm** có tự làm theo tài liệu được không. Người diễn tập chỉ đọc tài liệu, không hỏi
nhóm. Chỗ nào họ dừng lại, đọc nhầm hay làm sai thì đó là chỗ tài liệu phải sửa, không phải lỗi của người diễn tập.

## Vai trò
| Vai trò | Ai | Làm gì |
|---|---|---|
| Người diễn tập | 1 người ngoài nhóm cho mỗi tài liệu (có thể cùng 1 người làm cả 3) | Đọc tài liệu, tự làm từng việc, nói to điều đang nghĩ ("mình đang tìm nút…") |
| Người quan sát | 1 thành viên nhóm | Bấm giờ, ghi vào phiếu, **không nhắc, không chỉ tay**. Chỉ được nói khi người diễn tập bị chặn quá 5 phút ở 1 việc: ghi "bị chặn" rồi cho qua việc đó |
| Người chuẩn bị máy | 1 thành viên nhóm | Làm phần "Trước buổi diễn tập", rời khỏi bàn khi bắt đầu |

## Trước buổi diễn tập (nhóm làm, ~20 phút)
1. Máy có Docker Desktop đang chạy, `.env` đã điền (LLM key, Supabase hoặc DB local), đã chạy `tools\systembat\setup.bat`.
2. Supabase: mở dashboard xem project đang chạy (gói Free tự dừng sau 7 ngày không dùng).
3. **Chưa** khởi động hệ thống: việc 1 của mỗi tài liệu là khởi động, người diễn tập tự làm.
4. Mở sẵn 3 tài liệu trên máy (hoặc in): [kênh](../channel/README.md), [admin](../admin/README.md), [AI](../ai/README.md).
5. In [phiếu](phieu-ket-qua.md), chuẩn bị đồng hồ bấm giờ.

## Thời gian gợi ý
| Tài liệu | Bảng việc | Thời gian tối đa |
|---|---|---|
| Hướng dẫn kênh | [mục 10](../channel/README.md#10-diễn-tập), 9 việc | 45 phút |
| Hướng dẫn admin | [mục 9](../admin/README.md#9-diễn-tập), 9 việc | 40 phút |
| Tài liệu AI | [mục 9](../ai/README.md#9-diễn-tập), 6 việc | 30 phút |

Nên làm theo thứ tự admin → kênh → AI: hướng dẫn admin có bước khởi động và kết nối TikTok mà 2 tài liệu sau dùng lại.

## Trong buổi
1. Người quan sát đọc to mục "Mục đích" ở trên cho người diễn tập.
2. Mỗi việc: bấm giờ khi người diễn tập bắt đầu đọc, dừng khi đạt cột "Đạt khi" của bảng việc (hoặc khi bị chặn 5 phút).
3. Ghi ngay vào phiếu: đạt / không đạt / bị chặn, số phút, **mục tài liệu** đang đọc khi vướng, câu họ hiểu sai (chép nguyên văn).
4. Không sửa máy giúp. Nếu hệ thống lỗi thật (không phải do tài liệu), ghi "lỗi hệ thống", người chuẩn bị máy vào sửa, rồi làm tiếp.

## Sau buổi (nhóm làm, trong ngày)
1. Chép kết quả vào bảng "Kết quả các lần diễn tập" cuối mỗi tài liệu (1 dòng mỗi lần diễn tập).
2. Mỗi chỗ vướng thành 1 sửa tài liệu cụ thể (thêm ảnh, đổi tên nút cho khớp màn hình, thêm bước…), làm trong 1 PR riêng.
3. Việc nào **không đạt do lỗi hệ thống** thì mở issue `bug`, ghi vào sheet Bug Log của Excel tracking.
4. Tiêu chí xong (AC của T-46.3 / T-46.4 / T-46.5): mọi việc đạt, không việc nào bị chặn, sau tối đa 2 lần diễn tập.
