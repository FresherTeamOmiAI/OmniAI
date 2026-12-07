/**
 * Inbox bền cho webhook / push của sàn (T-29.4, US-29, V39). Owner: HungDQ.
 * <p>
 * Controller của kênh kiểm chữ ký, timestamp rồi {@link com.omniai.inbox.Inbox#accept} (INSERT ... ON CONFLICT DO
 * NOTHING) và trả 200 ngay. {@link com.omniai.inbox.InboxWorker} nhận các dòng đến hạn bằng FOR UPDATE SKIP LOCKED,
 * giữ chỗ bằng lease, gọi {@link com.omniai.inbox.InboxHandler} của kênh; lỗi thì thử lại có backoff, hết lượt hoặc lỗi
 * không thử lại được thì DEAD. Admin xem / thử lại DEAD qua {@link com.omniai.inbox.AdminInboxController}.
 */
package com.omniai.inbox;
