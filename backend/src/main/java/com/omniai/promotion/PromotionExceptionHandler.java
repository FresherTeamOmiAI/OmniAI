package com.omniai.promotion;

import com.omniai.common.Problems;
import com.omniai.catalog.ProductErrors;
import com.omniai.catalog.ProductErrors.FieldViolation;
import com.omniai.promotion.PromotionErrors.DuplicateVoucher;
import com.omniai.promotion.PromotionErrors.Invalid;
import com.omniai.promotion.PromotionErrors.NotFound;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

/** Lỗi của API khuyến mãi và lịch sử giá theo ProblemDetail, cùng hình dạng với API sản phẩm. */
@RestControllerAdvice(assignableTypes = {AdminPromotionController.class, PromotionController.class,
        AdminPriceHistoryController.class})
class PromotionExceptionHandler {

    @ExceptionHandler(Invalid.class)
    ProblemDetail invalid(Invalid e) {
        return withErrors(e.violations());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidBody(MethodArgumentNotValidException e) {
        return withErrors(Problems.fieldErrors(e));
    }

    @ExceptionHandler({NotFound.class, ProductErrors.NotFound.class})
    ProblemDetail notFound(RuntimeException e) {
        return Problems.of(HttpStatus.NOT_FOUND, "Không tìm thấy", e.getMessage());
    }

    @ExceptionHandler(DuplicateVoucher.class)
    ProblemDetail duplicate(DuplicateVoucher e) {
        return Problems.of(HttpStatus.CONFLICT, "Trùng mã voucher", e.getMessage());
    }

    private static ProblemDetail withErrors(List<FieldViolation> errors) {
        return Problems.invalid("Dữ liệu không hợp lệ", "Có " + errors.size() + " trường sai", errors);
    }
}
