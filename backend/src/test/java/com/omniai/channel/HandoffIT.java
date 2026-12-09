package com.omniai.channel;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.brain.BrainResponse;
import com.omniai.channel.shopee.ShopeeChatClient;
import com.omniai.channel.tiktok.TiktokShopClient;
import com.omniai.common.BotReply;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import com.omniai.conversation.Conversation;
import com.omniai.conversation.ConversationRepository;
import com.omniai.conversation.HandoffService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * US-35 (T-35.1, T-35.2): bot lỗi hoặc khách xin gặp người → hội thoại vào hàng chờ, bot im; admin nhận, trả lời thay
 * bot trên đúng kênh (qua luật kênh), trả lại cho bot.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class HandoffIT {

    private static final RequestPostProcessor ADMIN = httpBasic("admin", "admin");

    @Autowired
    MockMvc mvc;
    @Autowired
    MessageRouter router;
    @Autowired
    ConversationRepository conversations;
    @Autowired
    HandoffService handoff;

    @MockitoBean
    BrainClient brain;
    @MockitoBean
    ShopeeChatClient shopeeChat;
    @MockitoBean
    TiktokShopClient tiktok;

    @BeforeEach
    void setUp() {
        reset(brain, shopeeChat, tiktok);
        when(brain.ask(any(), any())).thenReturn(new BrainResponse("Dạ shop tư vấn ạ", "test", List.of(), false));
    }

    private static long buyer() {
        return ThreadLocalRandom.current().nextLong(1_000_000, 9_000_000_000L);
    }

    private static CanonicalMessage shopee(long buyerId, String text) {
        return new CanonicalMessage("m-" + System.nanoTime(), ChannelType.SHOPEE, Long.toString(buyerId), null,
                "shopee:" + buyerId, text, Instant.now(), Map.of());
    }

    private Conversation conversation(ChannelType channel, String externalId) {
        return conversations.findByChannelAndExternalId(channel, externalId).orElseThrow();
    }

    @Test
    void customerAskingForHumanIsQueuedAndBotStaysSilentUntilReleased() throws Exception {
        long buyerId = buyer();
        BotReply first = router.handle(shopee(buyerId, "Cho mình gặp nhân viên tư vấn với"));
        assertThat(first.handoff()).isTrue();
        assertThat(first.finalText()).contains("chuyển cuộc trò chuyện cho nhân viên");
        verify(brain, never()).ask(any(), any());

        Conversation c = conversation(ChannelType.SHOPEE, "shopee:" + buyerId);
        assertThat(c.getHandoffStatus()).isEqualTo(Conversation.HandoffStatus.WAITING);
        assertThat(c.getHandoffReason()).isEqualTo(Conversation.HandoffReason.CUSTOMER_REQUEST);
        mvc.perform(get("/api/conversations/queue?size=100").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", hasItem(c.getId().intValue())));

        // Đang chờ nhân viên: bot không hỏi Brain, câu rỗng; tin khách vẫn được lưu.
        BotReply second = router.handle(shopee(buyerId, "Alo shop ơi"));
        assertThat(second.isSilent()).isTrue();
        verify(brain, never()).ask(any(), any());
        mvc.perform(get("/api/conversations/" + c.getId() + "/messages").with(ADMIN))
                .andExpect(jsonPath("$.items[*].text", hasItem("Alo shop ơi")));

        // Admin nhận, trả lời; câu đi qua luật SHOPEE (link bị ẩn) rồi gửi send_message đúng buyer.
        mvc.perform(post("/api/conversations/" + c.getId() + "/claim").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handoffStatus").value("ASSIGNED"))
                .andExpect(jsonPath("$.assignedTo").value("admin"));
        mvc.perform(post("/api/conversations/" + c.getId() + "/reply").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"Dạ em là Lan, xem thêm https://omni-demo.local nhé\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.author").value("AGENT"))
                .andExpect(jsonPath("$.agentName").value("admin"))
                .andExpect(jsonPath("$.rawText").value("Dạ em là Lan, xem thêm https://omni-demo.local nhé"));
        verify(shopeeChat).sendText(org.mockito.ArgumentMatchers.eq(buyerId),
                org.mockito.ArgumentMatchers.argThat(t -> t.startsWith("Dạ em là Lan") && !t.contains("https://")));

        // Trả cho bot: tin sau lại đi AI Brain.
        mvc.perform(post("/api/conversations/" + c.getId() + "/release").with(ADMIN))
                .andExpect(jsonPath("$.handoffStatus").value("NONE"));
        BotReply after = router.handle(shopee(buyerId, "Kem chống nắng nào hợp da dầu?"));
        assertThat(after.finalText()).isEqualTo("Dạ shop tư vấn ạ");
        verify(brain, times(1)).ask(any(), any());
    }

    @Test
    void brainFailureQueuesTheConversation() {
        when(brain.ask(any(), any())).thenReturn(BrainResponse.unavailable());
        long buyerId = buyer();
        BotReply reply = router.handle(shopee(buyerId, "Serum này dùng sao?"));

        assertThat(reply.handoff()).isTrue();
        Conversation c = conversation(ChannelType.SHOPEE, "shopee:" + buyerId);
        assertThat(c.getHandoffStatus()).isEqualTo(Conversation.HandoffStatus.WAITING);
        assertThat(c.getHandoffReason()).isEqualTo(Conversation.HandoffReason.BRAIN_ERROR);
        assertThat(c.getHandoffAt()).isNotNull();
    }

    @Test
    void brainBackAfterFailureAnswersAgainAndLeavesTheQueue() {
        when(brain.ask(any(), any())).thenReturn(BrainResponse.unavailable());
        long buyerId = buyer();
        router.handle(shopee(buyerId, "Serum này dùng sao?"));
        assertThat(conversation(ChannelType.SHOPEE, "shopee:" + buyerId).getHandoffStatus())
                .isEqualTo(Conversation.HandoffStatus.WAITING);

        // Brain chạy lại: không ai nhận hội thoại thì bot vẫn hỏi Brain, trả lời được thì tự rời hàng chờ.
        when(brain.ask(any(), any())).thenReturn(new BrainResponse("Dạ shop tư vấn ạ", "test", List.of(), false));
        BotReply again = router.handle(shopee(buyerId, "Alo shop ơi"));
        assertThat(again.finalText()).isEqualTo("Dạ shop tư vấn ạ");
        assertThat(again.handoff()).isFalse();
        assertThat(conversation(ChannelType.SHOPEE, "shopee:" + buyerId).getHandoffStatus())
                .isEqualTo(Conversation.HandoffStatus.NONE);
    }

    @Test
    void brainFailureClaimedByAdminKeepsBotSilent() throws Exception {
        when(brain.ask(any(), any())).thenReturn(BrainResponse.unavailable());
        long buyerId = buyer();
        router.handle(shopee(buyerId, "Serum này dùng sao?"));
        Conversation c = conversation(ChannelType.SHOPEE, "shopee:" + buyerId);
        mvc.perform(post("/api/conversations/" + c.getId() + "/claim").with(ADMIN)).andExpect(status().isOk());

        reset(brain);
        BotReply reply = router.handle(shopee(buyerId, "Alo shop ơi"));
        assertThat(reply.isSilent()).isTrue();
        verify(brain, never()).ask(any(), any());
        assertThat(conversation(ChannelType.SHOPEE, "shopee:" + buyerId).getHandoffStatus())
                .isEqualTo(Conversation.HandoffStatus.ASSIGNED);
    }

    @Test
    void replyBlockedByChannelPolicyIsNotSent() throws Exception {
        long buyerId = buyer();
        router.handle(shopee(buyerId, "cho tôi nói chuyện với người thật"));
        Conversation c = conversation(ChannelType.SHOPEE, "shopee:" + buyerId);

        mvc.perform(post("/api/conversations/" + c.getId() + "/reply").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"Bạn qua Lazada mua rẻ hơn nha\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("policy_blocked"))
                .andExpect(jsonPath("$.violations[0].ruleId").exists());
        verify(shopeeChat, never()).sendText(anyLong(), anyString());
        mvc.perform(post("/api/conversations/" + c.getId() + "/reply").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"  \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void anotherAdminCannotTakeAnAssignedConversation() throws Exception {
        long buyerId = buyer();
        router.handle(shopee(buyerId, "gặp nhân viên"));
        Conversation c = conversation(ChannelType.SHOPEE, "shopee:" + buyerId);
        handoff.claim(c.getId(), "lan");

        assertThatThrownBy(() -> handoff.claim(c.getId(), "minh")).isInstanceOf(HandoffService.AssignedToOther.class);
        mvc.perform(post("/api/conversations/" + c.getId() + "/claim").with(ADMIN))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("assigned_to_other"))
                .andExpect(jsonPath("$.assignedTo").value("lan"));
        mvc.perform(post("/api/conversations/999999999/claim").with(ADMIN)).andExpect(status().isNotFound());
    }

    @Test
    void tiktokReplyGoesToTheStoredShopAndConversation() throws Exception {
        String tiktokConversation = "tc-" + System.nanoTime();
        CanonicalMessage m = new CanonicalMessage("m-" + System.nanoTime(), ChannelType.TIKTOK, "buyer-im",
                null, "tiktok:" + tiktokConversation, "nhân viên ơi", Instant.now(),
                Map.of("shopId", "7494049642642441621", "tiktokConversationId", tiktokConversation));
        router.handle(m);
        Conversation c = conversation(ChannelType.TIKTOK, "tiktok:" + tiktokConversation);
        assertThat(c.getHandoffStatus()).isEqualTo(Conversation.HandoffStatus.WAITING);

        // Chưa nhận mà trả lời thì tự nhận.
        mvc.perform(post("/api/conversations/" + c.getId() + "/reply").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"Dạ em nghe ạ\"}"))
                .andExpect(status().isOk());
        verify(tiktok).sendAgentText("7494049642642441621", tiktokConversation, "Dạ em nghe ạ"); // vai CUSTOMER_SERVICE (T-58.4)
        verify(tiktok, never()).sendText(anyString(), anyString(), eq("Dạ em nghe ạ"));
        assertThat(conversation(ChannelType.TIKTOK, "tiktok:" + tiktokConversation).getAssignedTo()).isEqualTo("admin");
    }

    @Test
    void webCustomerWithoutOpenChatIsNotDelivered() throws Exception {
        String session = "s-" + System.nanoTime();
        router.handle(new CanonicalMessage("m-" + System.nanoTime(), ChannelType.WEB, session, null, "web:" + session,
                "gặp tư vấn viên", Instant.now(), Map.of()));
        Conversation c = conversation(ChannelType.WEB, "web:" + session);

        mvc.perform(post("/api/conversations/" + c.getId() + "/reply").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"Chào bạn\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("not_delivered"));
    }

    @Test
    void ordinaryQuestionsAreNotTreatedAsHumanRequests() {
        assertThat(HumanRequest.matches("Nhân viên giao hàng khi nào tới?")).isFalse();
        assertThat(HumanRequest.matches("chuyển cho người nhận giúp mình")).isFalse();
        assertThat(HumanRequest.matches("Kem này có hợp da dầu không")).isFalse();
        assertThat(HumanRequest.matches("cho minh gap nhan vien")).isTrue();
        assertThat(HumanRequest.matches("Mình muốn nói chuyện với tư vấn viên")).isTrue();
        assertThat(HumanRequest.matches("không muốn chat với bot")).isTrue();
    }
}
