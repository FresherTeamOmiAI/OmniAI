package com.omniai.catalog;

import com.omniai.common.Problems;
import com.omniai.catalog.ProductErrors.DuplicateSku;
import com.omniai.catalog.ProductErrors.FieldViolation;
import com.omniai.catalog.ProductErrors.Invalid;
import com.omniai.catalog.ProductErrors.NotFound;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

/**
 * Lỗi của API sản phẩm (admin, và bộ lọc store T-09.2) theo ProblemDetail (RFC 9457):
 * {@code {type, title, status, detail, instance, errors?: [{field, message}]}}.
 */
@RestControllerAdvice(assignableTypes = {AdminProductController.class, ProductController.class})
class AdminProductExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidBody(MethodArgumentNotValidException e) {
        List<FieldViolation> errors = Problems.fieldErrors(e);
        return withErrors(errors);
    }

    @ExceptionHandler(Invalid.class)
    ProblemDetail invalidProduct(Invalid e) {
        return withErrors(e.violations());
    }

    @ExceptionHandler(NotFound.class)
    ProblemDetail notFound(NotFound e) {
        return Problems.of(HttpStatus.NOT_FOUND, "Không tìm thấy", e.getMessage());
    }

    @ExceptionHandler(DuplicateSku.class)
    ProblemDetail duplicateSku(DuplicateSku e) {
        return Problems.of(HttpStatus.CONFLICT, "Trùng SKU", e.getMessage());
    }

    private static ProblemDetail withErrors(List<FieldViolation> errors) {
        return Problems.invalid("Dữ liệu không hợp lệ", "Có " + errors.size() + " trường sai", errors);
    }
}
