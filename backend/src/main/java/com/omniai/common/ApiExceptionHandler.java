package com.omniai.common;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.core.PropertyReferenceException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Lỗi chung cho mọi controller (T-57.1): 400 JSON hỏng / sai kiểu / sort lạ (trước đây 6 handler theo module chép lại
 * cùng 1 đoạn) và {@link ResponseStatusException}. Handler của module
 * vẫn xử lý lỗi nghiệp vụ riêng; handler nào cần câu khác cho các lỗi này (vd. {@code PrivacyExceptionHandler}) thì
 * đặt {@code @Order} cao hơn. Controller có {@code @ExceptionHandler} riêng luôn được ưu tiên trước advice.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class ApiExceptionHandler {

    static final String TITLE = "Yêu cầu không hợp lệ";

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail unreadableBody(HttpMessageNotReadableException e) {
        return Problems.of(HttpStatus.BAD_REQUEST, TITLE, "Body không phải JSON hợp lệ hoặc sai kiểu dữ liệu");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ProblemDetail typeMismatch(MethodArgumentTypeMismatchException e) {
        return Problems.of(HttpStatus.BAD_REQUEST, TITLE, "Tham số '" + e.getName() + "' sai kiểu dữ liệu");
    }

    /**
     * {@code throw new ResponseStatusException(...)} trong controller (hội thoại, đánh giá, đồng bộ): trước T-57.1 đi
     * trang lỗi mặc định của Spring Boot ({@code {timestamp, status, error, path}}, không có câu lỗi), nay cùng
     * ProblemDetail với các API khác, {@code detail} là câu lỗi của controller.
     */
    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail statusException(ResponseStatusException e) {
        HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
        String title = status == HttpStatus.NOT_FOUND ? "Không tìm thấy"
                : status == HttpStatus.BAD_REQUEST ? TITLE
                : status != null ? status.getReasonPhrase() : "Lỗi";
        return Problems.of(e.getStatusCode(), title, e.getReason());
    }

    /** {@code ?sort=} theo field không có. Câu của Spring Data chỉ nêu tên field và kiểu, không lộ gì thêm. */
    @ExceptionHandler(PropertyReferenceException.class)
    ProblemDetail unknownSortProperty(PropertyReferenceException e) {
        return Problems.of(HttpStatus.BAD_REQUEST, TITLE, e.getMessage());
    }
}
