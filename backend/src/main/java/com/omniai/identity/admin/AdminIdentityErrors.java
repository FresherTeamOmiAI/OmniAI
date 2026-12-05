package com.omniai.identity.admin;

import org.springframework.http.HttpStatus;

/** Lỗi nghiệp vụ của màn admin danh tính (US-38). {@link AdminIdentityController} đổi sang ProblemDetail có {@code code}. */
final class AdminIdentityErrors {

    private AdminIdentityErrors() {
    }

    abstract static class AdminIdentityError extends RuntimeException {
        AdminIdentityError(String message) {
            super(message);
        }

        abstract HttpStatus status();

        abstract String code();
    }

    /** Không có gợi ý / khách / danh tính: 404. */
    static final class NotFound extends AdminIdentityError {
        NotFound(String message) {
            super(message);
        }

        @Override
        HttpStatus status() {
            return HttpStatus.NOT_FOUND;
        }

        @Override
        String code() {
            return "not_found";
        }
    }

    /** Khách đã trả lời gợi ý, hoặc admin khác đã duyệt / bác: 409. */
    static final class SuggestionDecided extends AdminIdentityError {
        SuggestionDecided(String message) {
            super(message);
        }

        @Override
        HttpStatus status() {
            return HttpStatus.CONFLICT;
        }

        @Override
        String code() {
            return "suggestion_decided";
        }
    }

    /** Danh tính không còn gắn khách nào (đã bị tách): 409. */
    static final class NotLinked extends AdminIdentityError {
        NotLinked() {
            super("Danh tính này không còn gắn với khách nào");
        }

        @Override
        HttpStatus status() {
            return HttpStatus.CONFLICT;
        }

        @Override
        String code() {
            return "not_linked";
        }
    }

    /** Danh tính WEB chính là tài khoản khách: 400. */
    static final class WebIdentity extends AdminIdentityError {
        WebIdentity() {
            super("Danh tính WEB chính là tài khoản khách, không tách được");
        }

        @Override
        HttpStatus status() {
            return HttpStatus.BAD_REQUEST;
        }

        @Override
        String code() {
            return "web_identity";
        }
    }
}
