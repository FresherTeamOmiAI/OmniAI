package com.omniai.common;

import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Test: thêm X-Customer-Context hợp lệ cho đúng khách trong đường dẫn /api/internal/customers/{id}/** (T-24.6). */
public final class CustomerContextSupport {

    private static final Pattern ID = Pattern.compile("/api/internal/customers/(\\d+)");

    private CustomerContextSupport() {
    }

    public static RequestPostProcessor customerContext(CustomerContextTokens tokens) {
        return request -> {
            Matcher m = ID.matcher(request.getRequestURI());
            if (m.find()) {
                request.addHeader(CustomerContextTokens.HEADER, tokens.issue(Long.parseLong(m.group(1))).orElseThrow());
            }
            return request;
        };
    }
}
