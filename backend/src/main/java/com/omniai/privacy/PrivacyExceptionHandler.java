package com.omniai.privacy;

import com.omniai.common.Problems;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Lỗi của API dữ liệu cá nhân theo ProblemDetail. Token của khách đã xoá: 401 như các API /api/me khác. */
@RestControllerAdvice(assignableTypes = MePrivacyController.class)
// Đứng trước ApiExceptionHandler: lỗi body của API này có câu riêng (T-57.1).
@Order(Ordered.HIGHEST_PRECEDENCE)
class PrivacyExceptionHandler {

    @ExceptionHandler(PersonalDataService.CustomerNotFound.class)
    ProblemDetail customerNotFound() {
        return Problems.of(HttpStatus.UNAUTHORIZED, "Chưa đăng nhập", "Tài khoản không còn, hãy đăng nhập lại");
    }

    @ExceptionHandler(PersonalDataService.IdentityNotFound.class)
    ProblemDetail identityNotFound(PersonalDataService.IdentityNotFound e) {
        return Problems.of(HttpStatus.NOT_FOUND, "Không tìm thấy", e.getMessage());
    }

    @ExceptionHandler(PersonalDataService.WebIdentityNotUnlinkable.class)
    ProblemDetail webIdentity(PersonalDataService.WebIdentityNotUnlinkable e) {
        return Problems.of(HttpStatus.CONFLICT, "Không gỡ được", e.getMessage());
    }

    @ExceptionHandler(PersonalDataService.ConfirmationMismatch.class)
    ProblemDetail mismatch(PersonalDataService.ConfirmationMismatch e) {
        return Problems.of(HttpStatus.BAD_REQUEST, "Xác nhận không khớp", e.getMessage());
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class})
    ProblemDetail badRequest() {
        return Problems.of(HttpStatus.BAD_REQUEST, "Yêu cầu không hợp lệ", "Cần gõ lại email tài khoản để xác nhận");
    }
}
