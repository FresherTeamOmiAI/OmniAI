package com.omniai.channel.simulator;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.brain.BrainResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** T-24.3: API simulator nhận userId tuỳ ý nên chỉ admin/bench gọi được. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class SimulatorSecurityTest {

    private static final String BODY = "{\"messageId\":\"sec-1\",\"userId\":\"nguoi-mua-bat-ky\",\"text\":\"đơn của tôi\"}";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private BrainClient brain;

    @Test
    void anonymousCallerIsRejected() throws Exception {
        mvc.perform(post("/api/simulator/shopee/messages").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/simulator/web/messages").contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .with(httpBasic("admin", "sai")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminCanStillUseTheSimulatorForBenchAndPolicyPage() throws Exception {
        when(brain.ask(any(), any())).thenReturn(new BrainResponse("Dạ shop chào bạn", "test", List.of(), false));
        mvc.perform(post("/api/simulator/web/messages").contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .with(httpBasic("admin", "admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.finalText").value("Dạ shop chào bạn"));
    }
}
