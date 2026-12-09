package com.omniai.identity;

/** Lỗi nghiệp vụ của mã liên kết OMNI. {@link LinkExceptionHandler} đổi sang ProblemDetail có {@code code}. */
public final class LinkErrors {

    private LinkErrors() {
    }

    public abstract static class LinkError extends RuntimeException {
        LinkError(String message) {
            super(message);
        }

        public abstract String code();
    }

    /** Không có mã này (gõ sai): 404, kèm số lượt còn lại trước khi bị khoá. */
    public static final class LinkCodeInvalid extends LinkError {
        private final int attemptsLeft;

        LinkCodeInvalid(int attemptsLeft) {
            super("Mã liên kết không đúng");
            this.attemptsLeft = attemptsLeft;
        }

        public int attemptsLeft() {
            return attemptsLeft;
        }

        @Override
        public String code() {
            return "link_code_invalid";
        }
    }

    /** Mã hết hạn, đã thu hồi, đã dùng; hoặc yêu cầu liên kết đã xử lý/quá hạn xác nhận: 410. */
    public static final class LinkCodeExpired extends LinkError {
        private final Integer attemptsLeft;

        LinkCodeExpired(String message, Integer attemptsLeft) {
            super(message);
            this.attemptsLeft = attemptsLeft;
        }

        /** Chỉ có khi lỗi đến từ lần gõ mã trong chat (null với API xác nhận). */
        public Integer attemptsLeft() {
            return attemptsLeft;
        }

        @Override
        public String code() {
            return "link_code_expired";
        }
    }

    /** Danh tính kênh gõ sai 5 lần trong 1 giờ: 423. */
    public static final class LinkLocked extends LinkError {
        private final long retryAfterSeconds;

        LinkLocked(long retryAfterSeconds) {
            super("Gõ sai mã quá nhiều lần, tạm khoá nhập mã");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long retryAfterSeconds() {
            return retryAfterSeconds;
        }

        @Override
        public String code() {
            return "link_locked";
        }
    }

    /** Danh tính kênh đã gắn với một khách (không tự gộp, decisions #49): 409. */
    public static final class IdentityAlreadyLinked extends LinkError {
        IdentityAlreadyLinked() {
            super("Tài khoản trên kênh này đã được liên kết");
        }

        @Override
        public String code() {
            return "identity_already_linked";
        }
    }

    /** US-37: lúc xác nhận, điểm tương đồng tính lại không còn đạt ngưỡng (dữ liệu đơn đã đổi): 409. */
    public static final class SuggestionStale extends LinkError {
        SuggestionStale() {
            super("Gợi ý này không còn phù hợp, hãy tải lại danh sách gợi ý");
        }

        @Override
        public String code() {
            return "suggestion_stale";
        }
    }

    /** US-26: không có đơn, SĐT không khớp, hoặc đơn không có người mua. Gộp chung để không lộ đơn nào tồn tại. */
    public static final class OrderClaimInvalid extends LinkError {
        private final int attemptsLeft;

        OrderClaimInvalid(int attemptsLeft) {
            super("Không tìm thấy đơn hoặc số điện thoại không khớp");
            this.attemptsLeft = attemptsLeft;
        }

        public int attemptsLeft() {
            return attemptsLeft;
        }

        @Override
        public String code() {
            return "order_claim_invalid";
        }
    }

    /** US-26: Order API của sàn lỗi hoặc kênh chưa kết nối. Không tính là 1 lần nhập sai. */
    public static final class OrderLookupUnavailable extends LinkError {
        public OrderLookupUnavailable(String message) {
            super(message);
        }

        @Override
        public String code() {
            return "order_lookup_unavailable";
        }
    }

    /** Không có yêu cầu liên kết / gợi ý liên kết này của khách đang đăng nhập: 404. */
    public static final class LinkRequestNotFound extends RuntimeException {
        LinkRequestNotFound(long id) {
            super("Không có yêu cầu liên kết id=" + id);
        }
    }

    /** Token hợp lệ nhưng khách đã bị xoá: 401. */
    public static final class CustomerGone extends RuntimeException {
        CustomerGone() {
            super("Tài khoản không còn, hãy đăng nhập lại");
        }
    }
}
