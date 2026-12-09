package com.omniai.staff;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-58.6 (decisions #105): tài khoản nhân viên trong DB. ADMIN đầu tiên tạo từ ADMIN_USERNAME / ADMIN_PASSWORD; màn admin
 * đăng nhập bằng cookie HttpOnly + CSRF; AGENT chỉ vào hội thoại; khoá tài khoản thì phiên hết hiệu lực; Basic vẫn dùng được.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class StaffApiTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    BrainClient brainClient;

    private final JsonMapper json = JsonMapper.builder().build();

    private Cookie login(String username, String password) throws Exception {
        MvcResult r = mvc.perform(post("/api/admin/session").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn();
        assertThat(r.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("omniai_staff=").contains("HttpOnly").contains("SameSite=Lax");
        return r.getResponse().getCookie(StaffSessions.COOKIE);
    }

    private Cookie csrf(Cookie session) throws Exception {
        return mvc.perform(get("/api/admin/session").cookie(session)).andExpect(status().isOk()).andReturn()
                .getResponse().getCookie("XSRF-TOKEN");
    }

    private long createAgent(Cookie admin, String username) throws Exception {
        Cookie xsrf = csrf(admin);
        MvcResult r = mvc.perform(post("/api/admin/staff").cookie(admin, xsrf).header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"mat-khau-lan\",\"role\":\"AGENT\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("AGENT")).andReturn();
        return json.readTree(r.getResponse().getContentAsString()).get("id").asLong();
    }

    private static String agentName() {
        return "lan." + UUID.randomUUID().toString().substring(0, 6);
    }

    @Test
    void bootstrapAdminLogsInWithCookieAndBasicStillWorks() throws Exception {
        assertThat(jdbc.queryForObject("SELECT role FROM staff_account WHERE username = 'admin'", String.class)).isEqualTo("ADMIN");
        assertThat(jdbc.queryForObject("SELECT password_hash FROM staff_account WHERE username = 'admin'", String.class))
                .startsWith("{bcrypt}");
        mvc.perform(post("/api/admin/session").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"admin\",\"password\":\"sai\"}")).andExpect(status().isUnauthorized());
        Cookie admin = login("ADMIN", "admin");
        mvc.perform(get("/api/admin/session").cookie(admin))
                .andExpect(jsonPath("$.username").value("admin")).andExpect(jsonPath("$.role").value("ADMIN"));
        mvc.perform(get("/api/admin/products?size=1").cookie(admin)).andExpect(status().isOk());
        mvc.perform(get("/api/admin/products?size=1").with(httpBasic("admin", "admin"))).andExpect(status().isOk());
    }

    @Test
    void cookieWritesNeedCsrf() throws Exception {
        Cookie admin = login("admin", "admin");
        mvc.perform(post("/api/admin/staff").cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + agentName() + "\",\"password\":\"mat-khau-lan\",\"role\":\"AGENT\"}"))
                .andExpect(status().isForbidden());
        createAgent(admin, agentName());
    }

    /** Trình duyệt còn cookie admin vẫn đăng nhập khách được: đường công khai không đòi CSRF của phiên nhân viên. */
    @Test
    void staffCookieDoesNotBlockPublicWrites() throws Exception {
        Cookie admin = login("admin", "admin");
        mvc.perform(post("/api/auth/otp").cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + agentName() + "@example.com\",\"consent\":true}"))
                .andExpect(status().isAccepted());
    }

    @Test
    void agentOnlyReachesConversationsAndAuditUsesOwnName() throws Exception {
        Cookie admin = login("admin", "admin");
        String name = agentName();
        createAgent(admin, name);
        Cookie agent = login(name, "mat-khau-lan");
        mvc.perform(get("/api/admin/session").cookie(agent)).andExpect(jsonPath("$.role").value("AGENT"));
        mvc.perform(get("/api/conversations?size=1").cookie(agent)).andExpect(status().isOk());
        mvc.perform(get("/api/admin/products?size=1").cookie(agent)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Tài khoản của bạn không có quyền vào mục này"));
        mvc.perform(get("/api/admin/staff").with(httpBasic(name, "mat-khau-lan"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/simulator/web/messages").cookie(agent)).andExpect(status().isForbidden());
    }

    @Test
    void lockingAgentEndsSessionAndBasic() throws Exception {
        Cookie admin = login("admin", "admin");
        String name = agentName();
        long id = createAgent(admin, name);
        Cookie agent = login(name, "mat-khau-lan");
        Cookie xsrf = csrf(admin);
        mvc.perform(patch("/api/admin/staff/" + id).cookie(admin, xsrf).header("X-XSRF-TOKEN", xsrf.getValue())
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}")).andExpect(status().isOk());
        mvc.perform(get("/api/conversations?size=1").cookie(agent)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/conversations?size=1").with(httpBasic(name, "mat-khau-lan"))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/session").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + name + "\",\"password\":\"mat-khau-lan\"}")).andExpect(status().isUnauthorized());
    }

    @Test
    void cannotLockSelfOrLastAdminAndValidatesInput() throws Exception {
        Cookie admin = login("admin", "admin");
        Cookie xsrf = csrf(admin);
        long adminId = jdbc.queryForObject("SELECT id FROM staff_account WHERE username = 'admin'", Long.class);
        mvc.perform(patch("/api/admin/staff/" + adminId).cookie(admin, xsrf).header("X-XSRF-TOKEN", xsrf.getValue())
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}")).andExpect(status().isConflict());
        mvc.perform(post("/api/admin/staff").cookie(admin, xsrf).header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"A B\",\"password\":\"ngan\",\"role\":\"AGENT\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/admin/staff").cookie(admin, xsrf).header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"admin\",\"password\":\"mat-khau-moi\",\"role\":\"AGENT\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void logoutRevokesCookieAndTokensDoNotCrossOver() throws Exception {
        Cookie admin = login("admin", "admin");
        Cookie xsrf = csrf(admin);
        mvc.perform(delete("/api/admin/session").cookie(admin, xsrf).header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/admin/products?size=1").cookie(admin)).andExpect(status().isUnauthorized());
        // JWT nhân viên không phải phiên khách, và ngược lại.
        Cookie fresh = login("admin", "admin");
        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + fresh.getValue())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").cookie(new Cookie("omniai_session", fresh.getValue()))).andExpect(status().isUnauthorized());
    }
}
