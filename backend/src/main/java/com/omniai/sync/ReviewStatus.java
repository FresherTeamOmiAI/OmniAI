package com.omniai.sync;

/** Trạng thái duyệt sản phẩm trên sàn, chung cho mọi kênh (US-54, T-54.3). Mỗi connector tự đổi giá trị của sàn sang đây. */
public enum ReviewStatus {
    /** Sàn đang duyệt. */
    REVIEWING,
    /** Đã duyệt, đang bán được. */
    APPROVED,
    /** Duyệt không qua: sửa theo lý do rồi gửi lại. */
    REJECTED,
    /** Sàn khoá / gỡ vì vi phạm. */
    BANNED
}
