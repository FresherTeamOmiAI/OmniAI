package com.omniai.profile;

import com.omniai.common.Problems;
import com.omniai.catalog.ProductErrors.FieldViolation;
import com.omniai.catalog.ProductErrors.Invalid;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

/**
 * Lỗi của API hồ sơ da theo ProblemDetail, cùng dạng {@code errors: [{field, message}]} như đơn hàng, sản phẩm.
 * Khách không còn trong DB: với /api/me (token của khách đã xoá) là 401, với /api/internal là 404.
 */
@RestControllerAdvice(assignableTypes = {MeProfileController.class, InternalProfileController.class})
class ProfileExceptionHandler {

    @ExceptionHandler(Invalid.class)
    ProblemDetail invalid(Invalid e) {
        return withErrors(e.violations());
    }

    @ExceptionHandler(SkinProfileService.ProfileNotFound.class)
    ProblemDetail notFound(SkinProfileService.ProfileNotFound e) {
        return Problems.of(HttpStatus.NOT_FOUND, "Chưa có hồ sơ", e.getMessage());
    }

    @ExceptionHandler(SkinProfileService.CustomerNotFound.class)
    ProblemDetail customerNotFound(SkinProfileService.CustomerNotFound e,
                                   HttpServletRequest request) {
        if (request.getRequestURI().startsWith("/api/me")) {
            return Problems.of(HttpStatus.UNAUTHORIZED, "Chưa đăng nhập", "Tài khoản không còn, hãy đăng nhập lại");
        }
        return Problems.of(HttpStatus.NOT_FOUND, "Không tìm thấy", e.getMessage());
    }

    private static ProblemDetail withErrors(List<FieldViolation> errors) {
        return Problems.invalid("Hồ sơ da không hợp lệ", "Có " + errors.size() + " lỗi", errors);
    }
}
