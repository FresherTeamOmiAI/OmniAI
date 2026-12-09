package com.omniai.identity;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-58.5 (decisions #104): phiên web bằng cookie HttpOnly + CSRF cookie → header; Bearer vẫn dùng được cho client API;
 * đăng xuất thu hồi đúng phiên đó, xoá tài khoản thu hồi mọi phiên.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class SessionCookieApiTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    BrainClient brainClient;

    @MockitoBean
    OtpSender sender;

    @Autowired
    TokenService tokens;

    @Autowired
    com.omniai.customer.CustomerRepository customers;

    private final JsonMapper json = JsonMapper.builder().build();

    record Login(String token, Cookie session, String setCookie) {
    }

    private Login login(String email) throws Exception {
        mvc.perform(post("/api/auth/otp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"consent\":true}")).andExpect(status().isAccepted());
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(sender, atLeastOnce()).send(eq(email), code.capture(), any());
        MvcResult r = mvc.perform(post("/api/auth/otp/verify").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"code\":\"" + code.getValue() + "\"}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode body = json.readTree(r.getResponse().getContentAsString());
        String setCookie = r.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        Cookie session = r.getResponse().getCookie(SessionCookies.NAME);
        return new Login(body.get("token").asString(), session, setCookie);
    }

    /** Phiên thứ 2 của cùng khách (máy khác). Gửi OTP lần 2 trong 60 s bị giới hạn nên cấp thẳng token. */
    private Login another(Login first) {
        String payload = first.token().substring(first.token().indexOf('.') + 1, first.token().lastIndexOf('.'));
        long id = Long.parseLong(json.readTree(java.util.Base64.getUrlDecoder().decode(payload)).get("sub").asString());
        String token = tokens.issue(customers.findById(id).orElseThrow()).token();
        return new Login(token, new Cookie(SessionCookies.NAME, token), null);
    }

    private static String email() {
        return "cookie-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    /** GET /api/me bằng cookie → trả cookie XSRF-TOKEN để gửi lại ở header. */
    private Cookie csrf(Cookie session) throws Exception {
        MvcResult r = mvc.perform(get("/api/me").cookie(session)).andExpect(status().isOk()).andReturn();
        Cookie xsrf = r.getResponse().getCookie("XSRF-TOKEN");
        assertThat(xsrf).as("cookie XSRF-TOKEN").isNotNull();
        assertThat(xsrf.isHttpOnly()).isFalse();
        return xsrf;
    }

    @Test
    void loginSetsHttpOnlyLaxCookieAndJwtHasJti() throws Exception {
        Login l = login(email());
        assertThat(l.setCookie()).contains("omniai_session=").contains("HttpOnly").contains("SameSite=Lax").contains("Path=/");
        assertThat(l.session().getValue()).isEqualTo(l.token());
        JsonNode claims = json.readTree(java.util.Base64.getUrlDecoder().decode(l.token().split("\\.")[1]));
        assertThat(claims.get("jti").asString()).isNotBlank();
        mvc.perform(get("/api/me").cookie(l.session())).andExpect(status().isOk());
    }

    @Test
    void cookieWritesNeedCsrfButBearerDoesNot() throws Exception {
        Login l = login(email());
        // Cookie mà không có CSRF → 403 (trang khác không giả request ghi được).
        mvc.perform(post("/api/me/link-codes").cookie(l.session())).andExpect(status().isForbidden());
        Cookie xsrf = csrf(l.session());
        mvc.perform(post("/api/me/link-codes").cookie(l.session(), xsrf).header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().is2xxSuccessful());
        // Header sai giá trị → 403.
        mvc.perform(post("/api/me/link-codes").cookie(l.session(), xsrf).header("X-XSRF-TOKEN", "sai"))
                .andExpect(status().isForbidden());
        // Bearer (bench, Postman): không cookie nên không cần CSRF.
        mvc.perform(post("/api/me/link-codes").header(HttpHeaders.AUTHORIZATION, "Bearer " + l.token()))
                .andExpect(status().is2xxSuccessful());
    }

    @Test
    void logoutRevokesThatSessionOnlyAndClearsCookie() throws Exception {
        Login first = login(email());
        Login second = another(first);
        Cookie xsrf = csrf(first.session());
        MvcResult out = mvc.perform(post("/api/me/logout").cookie(first.session(), xsrf).header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isNoContent()).andReturn();
        assertThat(out.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("omniai_session=").contains("Max-Age=0");
        // Token đã thu hồi: cả cookie lẫn Bearer đều 401.
        mvc.perform(get("/api/me").cookie(first.session())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + first.token())).andExpect(status().isUnauthorized());
        // Phiên khác của cùng khách vẫn dùng được.
        mvc.perform(get("/api/me").cookie(second.session())).andExpect(status().isOk());
    }

    @Test
    void eraseRevokesEverySessionOfTheCustomer() throws Exception {
        String email = email();
        Login l = login(email);
        Login other = another(l);
        Cookie xsrf = csrf(l.session());
        mvc.perform(post("/api/me/data/erase").cookie(l.session(), xsrf).header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"confirmEmail\":\"" + email + "\"}"))
                .andExpect(status().isOk());
        for (String token : List.of(l.token(), other.token())) {
            mvc.perform(get("/api/me/data").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andExpect(status().isUnauthorized());
        }
    }
}
