package com.omniai.common;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-57.1: lỗi 400 chung (JSON hỏng, sai kiểu tham số, sort theo field lạ) cùng 1 định dạng ở mọi module, kể cả
 * module trước đây không có handler (hàng chờ nhân viên trả lỗi mặc định của Spring).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@TestPropertySource(properties = {"omniai.images.base-url=https://test.supabase.co/", "omniai.sync.enabled=false"})
@Transactional
class ApiExceptionHandlerTest {

    private static final RequestPostProcessor ADMIN = httpBasic("admin", "admin");
    private static final String BROKEN = "{khong phai json";

    @Autowired
    MockMvc mvc;
    @MockitoBean
    BrainClient brainClient;

    @Test
    void malformedJsonHasSameShapeInEveryModule() throws Exception {
        for (String url : new String[]{"/api/admin/products", "/api/admin/promotions", "/api/conversations/1/reply"}) {
            mvc.perform(post(url).with(ADMIN).contentType(MediaType.APPLICATION_JSON).content(BROKEN))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.title").value("Yêu cầu không hợp lệ"))
                    .andExpect(jsonPath("$.detail").value("Body không phải JSON hợp lệ hoặc sai kiểu dữ liệu"));
        }
    }

    @Test
    void typeMismatchNamesTheParameterWithoutSpringInternals() throws Exception {
        mvc.perform(get("/api/admin/products/abc").with(ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Yêu cầu không hợp lệ"))
                .andExpect(jsonPath("$.detail").value("Tham số 'id' sai kiểu dữ liệu"));
    }

    @Test
    void unknownSortPropertyIsBadRequest() throws Exception {
        // Admin sản phẩm tự kiểm sort trước (lỗi nghiệp vụ "Dữ liệu không hợp lệ"); dù đi nhánh nào vẫn là ProblemDetail 400.
        mvc.perform(get("/api/admin/products").param("sort", "khongCo").with(ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").exists())
                .andExpect(jsonPath("$.detail").exists());
    }

    @Test
    void responseStatusExceptionBecomesProblemDetailWithReason() throws Exception {
        mvc.perform(get("/api/conversations/999999999/messages").with(ADMIN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Không tìm thấy"))
                .andExpect(jsonPath("$.detail").value("Không có hội thoại 999999999"));
        mvc.perform(get("/api/conversations").param("size", "0").with(ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Yêu cầu không hợp lệ"))
                .andExpect(jsonPath("$.detail").exists());
    }
}
