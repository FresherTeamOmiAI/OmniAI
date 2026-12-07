package com.omniai.channel.tiktok;

import java.util.Optional;

/** TikTok trả code khác 0 (hoặc HTTP 429). Giữ request_id để tra log phía sàn. */
public class TiktokApiException extends RuntimeException {

    private final int code;
    private final String requestId;
    private final int httpStatus;

    public TiktokApiException(int code, String message, String requestId, int httpStatus) {
        super("TikTok API lỗi " + code + ": " + message + " (request_id=" + requestId + ")");
        this.code = code;
        this.requestId = requestId;
        this.httpStatus = httpStatus;
    }

    public int code() {
        return code;
    }

    public String requestId() {
        return requestId;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public Optional<TiktokErrorCode> error() {
        return TiktokErrorCode.of(code);
    }

    public boolean is(TiktokErrorCode error) {
        return code == error.code();
    }

    /** Access token sai/hết hạn: refresh rồi gọi lại 1 lần. */
    public boolean isTokenError() {
        return is(TiktokErrorCode.ACCESS_TOKEN_INVALID) || is(TiktokErrorCode.ACCESS_TOKEN_EXPIRED);
    }

    public boolean isRateLimited() {
        return httpStatus == 429 || is(TiktokErrorCode.TOO_MANY_REQUESTS);
    }

    /**
     * Lỗi có thể tự hết khi gọi lại: rate limit, lỗi nội bộ 36009003, HTTP 5xx (T-57.2: trước chép ở 3 nơi). Bên gọi
     * cộng thêm điều kiện riêng (mã lỗi khuyến mãi, lỗi mạng -1, bỏ các lỗi phải chuyển nhân viên).
     */
    public boolean isTransient() {
        return isRateLimited() || is(TiktokErrorCode.INTERNAL_ERROR) || httpStatus >= 500;
    }
}
