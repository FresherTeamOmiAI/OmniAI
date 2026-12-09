package com.omniai.order;

import com.omniai.common.Problems;
import com.omniai.catalog.ProductErrors.FieldViolation;
import com.omniai.catalog.ProductErrors.Invalid;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

/**
 * Lỗi của /api/orders, /api/me/orders, /api/internal/customers/{id}/orders theo ProblemDetail (RFC 9457), cùng dạng với
 * API sản phẩm: {@code errors: [{field, message}]}.
 */
@RestControllerAdvice(assignableTypes = {OrderController.class, MeOrderController.class, InternalOrderController.class})
class OrderExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidBody(MethodArgumentNotValidException e) {
        return withErrors("Không đặt được đơn", Problems.fieldErrors(e));
    }

    @ExceptionHandler(Invalid.class)
    ProblemDetail invalidOrder(Invalid e, HttpServletRequest request) {
        String title = "GET".equals(request.getMethod()) ? "Tham số không hợp lệ" : "Không đặt được đơn";
        return withErrors(title, e.violations());
    }

    @ExceptionHandler(OrderService.OrderNotFound.class)
    ProblemDetail notFound(OrderService.OrderNotFound e) {
        return Problems.of(HttpStatus.NOT_FOUND, "Không tìm thấy", e.getMessage());
    }

    @ExceptionHandler(OrderService.CustomerGone.class)
    ProblemDetail customerGone(OrderService.CustomerGone e) {
        return Problems.of(HttpStatus.UNAUTHORIZED, "Chưa đăng nhập", e.getMessage());
    }

    /** Khách không còn: /api/me trả 401 như token hết hiệu lực (giống hồ sơ da), API nội bộ trả 404. */
    @ExceptionHandler(OrderHistoryService.CustomerNotFound.class)
    ProblemDetail customerNotFound(OrderHistoryService.CustomerNotFound e, HttpServletRequest request) {
        if (request.getRequestURI().startsWith("/api/me")) {
            return Problems.of(HttpStatus.UNAUTHORIZED, "Chưa đăng nhập", "Tài khoản không còn, hãy đăng nhập lại");
        }
        return Problems.of(HttpStatus.NOT_FOUND, "Không tìm thấy", e.getMessage());
    }

    private static ProblemDetail withErrors(String title, List<FieldViolation> errors) {
        return Problems.invalid(title, "Có " + errors.size() + " lỗi", errors);
    }
}
