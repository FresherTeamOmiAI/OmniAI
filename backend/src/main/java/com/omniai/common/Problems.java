package com.omniai.common;

import com.omniai.catalog.ProductErrors.FieldViolation;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;

import java.util.List;

/**
 * Dựng lỗi API theo ProblemDetail (RFC 9457) cùng 1 định dạng cho mọi module (T-57.1), thay cho hàm {@code problem()}
 * chép ở từng handler. Định dạng chung:
 * <ul>
 *   <li>{@code status}, {@code title} (tiếng Việt, ngắn), {@code detail} (câu cho người đọc);</li>
 *   <li>{@code code} (tuỳ chọn): mã máy đọc, snake_case, để web rẽ nhánh ({@code otp_rate_limited}, {@code order_not_found});</li>
 *   <li>{@code errors} (tuỳ chọn, chỉ 400): {@code [{field, message}]} khi body sai từng trường.</li>
 * </ul>
 * Lỗi chung (JSON hỏng, sai kiểu tham số, sort theo field lạ) do {@link ApiExceptionHandler} xử lý.
 */
public final class Problems {

    private Problems() {
    }

    public static ProblemDetail of(HttpStatusCode status, String title, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        return pd;
    }

    public static ProblemDetail of(HttpStatusCode status, String title, String detail, String code) {
        ProblemDetail pd = of(status, title, detail);
        pd.setProperty("code", code);
        return pd;
    }

    /** 400 kèm danh sách trường sai. */
    public static ProblemDetail invalid(String title, String detail, List<FieldViolation> errors) {
        ProblemDetail pd = of(HttpStatus.BAD_REQUEST, title, detail);
        pd.setProperty("errors", errors);
        return pd;
    }

    /** Lỗi {@code @Valid} của Spring thành {@code [{field, message}]}. */
    public static List<FieldViolation> fieldErrors(MethodArgumentNotValidException e) {
        return e.getBindingResult().getFieldErrors().stream()
                .map(f -> new FieldViolation(f.getField(), f.getDefaultMessage()))
                .toList();
    }
}
