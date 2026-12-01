package com.omniai.privacy;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Lỗi của API dữ liệu cá nhân theo ProblemDetail. Token của khách đã xoá: 401 như các API /api/me khác. */
@RestControllerAdvice(assignableTypes = MePrivacyController.class)
class PrivacyExceptionHandler {

    @ExceptionHandler(PersonalDataService.CustomerNotFound.class)
    ProblemDetail customerNotFound() {
        return problem(HttpStatus.UNAUTHORIZED, "Chưa đăng nhập", "Tài khoản không còn, hãy đăng nhập lại");
    }

    @ExceptionHandler(PersonalDataService.IdentityNotFound.class)
    ProblemDetail identityNotFound(PersonalDataService.IdentityNotFound e) {
        return problem(HttpStatus.NOT_FOUND, "Không tìm thấy", e.getMessage());
    }

    @ExceptionHandler(PersonalDataService.WebIdentityNotUnlinkable.class)
    ProblemDetail webIdentity(PersonalDataService.WebIdentityNotUnlinkable e) {
        return problem(HttpStatus.CONFLICT, "Không gỡ được", e.getMessage());
    }

    @ExceptionHandler(PersonalDataService.ConfirmationMismatch.class)
    ProblemDetail mismatch(PersonalDataService.ConfirmationMismatch e) {
        return problem(HttpStatus.BAD_REQUEST, "Xác nhận không khớp", e.getMessage());
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class})
    ProblemDetail badRequest() {
        return problem(HttpStatus.BAD_REQUEST, "Yêu cầu không hợp lệ", "Cần gõ lại email tài khoản để xác nhận");
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        return pd;
    }
}
