package com.omniai.inbox;

/** Nhận 1 event của sàn vào inbox. Tách interface để test đơn vị của controller chạy handler ngay, không cần DB. */
public interface Inbox {

    /**
     * Lưu event (đã kiểm chữ ký) để worker xử lý sau.
     *
     * @return true nếu là event mới; false nếu (kênh, khoá) đã có, tức sàn gửi lại, bỏ qua
     */
    boolean accept(String channel, String eventKey, String payload);
}
