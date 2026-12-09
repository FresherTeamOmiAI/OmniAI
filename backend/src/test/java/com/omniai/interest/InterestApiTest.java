package com.omniai.interest;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.common.ChannelType;
import com.omniai.common.CustomerContextTokens;
import com.omniai.customer.Customer;
import com.omniai.customer.CustomerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static com.omniai.common.CustomerContextSupport.customerContext;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Sản phẩm khách quan tâm ở mọi kênh (T-59.2, V46): brain đọc qua /api/internal (token + context), admin qua /api/admin. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@TestPropertySource(properties = "omniai.internal.token=test-internal-token")
@Transactional
class InterestApiTest {

    private static final String INTERNAL = "test-internal-token";

    @Autowired
    MockMvc mvc;

    @Autowired
    CustomerInterests interests;

    @Autowired
    CustomerRepository customers;

    @Autowired
    CustomerContextTokens contextTokens;

    @MockitoBean
    BrainClient brainClient;

    private long lan;

    @BeforeEach
    void setUp() {
        Customer c = new Customer();
        c.setEmail("interest-" + UUID.randomUUID() + "@example.com");
        lan = customers.saveAndFlush(c).getId();
    }

    @Test
    void brainReadsDistinctSkusNewestFirstAcrossChannels() throws Exception {
        interests.record(lan, "cera-cle-01", ChannelType.SHOPEE, CustomerProductInterest.Kind.ASKED);
        interests.record(lan, "LRP-SUN-01", ChannelType.WEB, CustomerProductInterest.Kind.ASKED);
        interests.record(lan, "CERA-CLE-01", ChannelType.TIKTOK, CustomerProductInterest.Kind.ORDERED);
        interests.record(null, "CERA-CLE-01", ChannelType.TIKTOK, CustomerProductInterest.Kind.ASKED);

        mvc.perform(get("/api/internal/customers/{id}/interests", lan).header("X-Internal-Token", INTERNAL)
                        .with(customerContext(contextTokens)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interests.length()").value(2))
                .andExpect(jsonPath("$.interests[0].sku").value("CERA-CLE-01"))
                .andExpect(jsonPath("$.interests[0].channel").value("TIKTOK"))
                .andExpect(jsonPath("$.interests[0].kind").value("ORDERED"))
                .andExpect(jsonPath("$.interests[0].name").isNotEmpty())
                .andExpect(jsonPath("$.interests[1].sku").value("LRP-SUN-01"));

        mvc.perform(get("/api/internal/customers/{id}/interests", lan).param("limit", "1")
                        .header("X-Internal-Token", INTERNAL).with(customerContext(contextTokens)))
                .andExpect(jsonPath("$.interests.length()").value(1));
    }

    @Test
    void internalNeedsTokenAndContextOfThatCustomer() throws Exception {
        mvc.perform(get("/api/internal/customers/{id}/interests", lan)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/internal/customers/{id}/interests", lan).header("X-Internal-Token", INTERNAL))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/internal/customers/{id}/interests", lan).header("X-Internal-Token", INTERNAL)
                        .header(CustomerContextTokens.HEADER, contextTokens.issue(lan + 1).orElseThrow()))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminSeesInterests() throws Exception {
        interests.record(lan, "CERA-CLE-01", ChannelType.SHOPEE, CustomerProductInterest.Kind.ASKED);
        mvc.perform(get("/api/admin/customers/{id}/interests", lan).with(httpBasic("admin", "admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interests[0].sku").value("CERA-CLE-01"));
        mvc.perform(get("/api/admin/customers/{id}/interests", lan)).andExpect(status().isUnauthorized());
    }
}
