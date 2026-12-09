# US-58 · Bảo mật T3 + widget (T-58.5 – T-58.9)

> Cập nhật: 2026-12-08 · T-58.5 – T-58.9 · Người viết: HungDQ (agent)
> Code liên quan: `identity/SessionCookies`, `TokenRevocations`, `common/SecurityConfig`, `staff/*`, `channel/web/WebPushBus`, `GuestCookies`, `ChatHistoryController`, `conversation/MeConversationController`, `channel/credential/TokenCipher`, V44, V45; `web/src/shared/lib/http.ts`, `features/account/session.ts`, `features/product-admin/auth.ts`, `features/staff-admin/*`, `features/chat/useChatSocket.ts`; ai-brain `tools/customer_profile.py`, `agent/graph.py`
> Quyết định: decisions #104 – #108

## A. Test tự động
| Task | Test | Kiểm |
|---|---|---|
| T-58.5 | `identity/SessionCookieApiTest` (4) | cookie HttpOnly + SameSite=Lax, JWT có `jti`; ghi bằng cookie thiếu / sai CSRF → 403, đúng → 2xx; Bearer không cần CSRF; đăng xuất thu hồi đúng phiên đó (cookie lẫn Bearer 401, phiên khác vẫn dùng được); xoá tài khoản thu hồi mọi phiên |
| T-58.5 | web `http.test.ts`, `useChatSocket.test.ts` | gửi `X-XSRF-TOKEN` từ cookie, chưa có thì GET lấy trước (kèm `X-Requested-With`); vé WebSocket đổi bằng cookie |
| T-58.6 | `staff/StaffApiTest` (6), `common/StartupSafetyCheckTest`, web `auth.test.ts`, `LoginForm.test.tsx` | ADMIN đầu tiên từ env (bcrypt); cookie `omniai_staff`; CSRF cho ghi; AGENT chỉ vào hội thoại (403 có câu tiếng Việt); khoá → phiên + Basic hết hiệu lực; không tự khoá / còn ≥ 1 ADMIN; JWT nhân viên và khách không dùng lẫn; chuỗi Basic cũ trong sessionStorage bị xoá |
| T-58.7 | `channel/web/WebPushBusIT` (2) | 2 instance chung 1 Redis: khách nối B, nhân viên gửi qua A → widget nhận; khách đóng tab → A báo không gửi được; không Redis thì chỉ tại chỗ |
| T-58.8 | `channel/credential/TokenCipherTest` (3), ai-brain `test_customer_memory.py`, `test_security.py` | DB chỉ có `enc:v1:`, đọc ra đúng token; IV ngẫu nhiên; sai khoá / bị sửa → lỗi; dòng cũ dạng rõ đọc được và được mã hoá khi ghi; prompt không có "mang thai" khi chỉ có ở hồ sơ, vẫn có khi khách nói trong chat |
| T-58.9 | `channel/web/ChatHistoryApiTest` (2), `WebChatAdapterTest`, web `useChatSocket.test.ts` | cookie `omniai_guest` cấp lần đầu; lịch sử chỉ của chính mình, không có câu gốc AI; cookie sai dạng bị bỏ qua; vãng lai giữ 1 hội thoại qua các session; khách chỉ xoá được hội thoại của mình (của người khác 404), xoá luôn tin |

## B. Trình duyệt (Playwright, `web/e2e`)
| TC | Spec | Kỳ vọng |
|---|---|---|
| TC-58-05 | `store-account.spec.ts` "T-58.5 …" | cookie `omniai_session` HttpOnly + Lax, `localStorage` / `document.cookie` không có JWT; widget của khách đăng nhập vẫn nối; đăng xuất → token cũ 401 |
| TC-58-06 | `staff-admin.spec.ts` | ADMIN tạo AGENT ở `/admin/staff`; `sessionStorage` không có `Basic`; AGENT đăng nhập chỉ thấy "Admin · Hội thoại", vào `/admin/products` báo không có quyền; khoá thì AGENT về form đăng nhập |
| TC-58-09 | `store-account.spec.ts` "T-58.9 …" | vãng lai chat rồi tải lại trang: thấy câu đã hỏi; khách đăng nhập chat rồi xoá hội thoại ở `/account/data` |
| Hồi quy | toàn bộ `web/e2e` | các TC US-08, 14, 35, 38, 42, 52, 53, 54 vẫn đạt với cách đăng nhập mới |

## Kết quả các lần chạy
| Ngày | Người chạy | Code | Tự động | Trình duyệt | Ghi chú |
|---|---|---|---|---|---|
| 2026-12-09 | HungDQ (agent) | nhánh `feature/hungdq-w7-bao-mat-t3` | backend 619/619, ai-brain 322, bench 187, web Vitest 34 + lint + build + `e2e:typecheck` | Playwright toàn bộ **65/65** trên Supabase + Gemini (64 + TC-35-07 khi tắt ai-brain), gồm TC-58-05, TC-58-06, TC-58-09 | Lượt 08/12 có 2 TC lỗi do test chờ chưa đúng (dòng "đang trả lời" khớp `.chat-line-bot`; log webhook ghi bất đồng bộ), đã sửa test |
