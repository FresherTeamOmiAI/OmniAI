package com.omniai.channel;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.brain.BrainResponse;
import com.omniai.channel.shopee.ShopeeChatClient;
import com.omniai.channel.tiktok.TiktokShopClient;
import com.omniai.common.BotReply;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import com.omniai.customer.Customer;
import com.omniai.customer.CustomerRepository;
import com.omniai.identity.LinkCodeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Mã OMNI trong chat sàn (T-22.3, US-22, UC-08): gõ mã → bot báo nhận mã, không hỏi AI Brain, mã bị che trong log
 * hội thoại; xác nhận trên web → bot báo đã liên kết; tin sau mang {@code customerId}. Không dùng @Transactional
 * vì câu báo đã liên kết chỉ gửi sau commit; mỗi test dùng khách và buyer mới.
 */
@SpringBootTest
@Import(TestcontainersConfig.class)
class LinkCodeChatIT {

    @Autowired
    MessageRouter router;

    @Autowired
    LinkCodeService links;

    @Autowired
    CustomerRepository customers;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    BrainClient brain;

    @MockitoBean
    ShopeeChatClient shopeeChat;

    @MockitoBean
    TiktokShopClient tiktok;

    private Customer lan;
    private String buyer;

    @BeforeEach
    void setUp() {
        reset(brain, shopeeChat, tiktok);
        when(brain.ask(any(), any())).thenReturn(new BrainResponse("Dạ shop tư vấn bạn ạ.", "stub", List.of(), false));
        Customer c = new Customer();
        c.setEmail("link-chat-" + UUID.randomUUID() + "@example.com");
        lan = customers.saveAndFlush(c);
        buyer = Long.toString(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_000_000_000L));
    }

    private BotReply say(ChannelType channel, String user, String text) {
        String prefix = channel.name().toLowerCase();
        Map<String, Object> meta = channel == ChannelType.TIKTOK
                ? Map.of("shopId", "shop-1", "tiktokConversationId", "cv-" + user)
                : Map.of("shopId", "1");
        return router.handle(new CanonicalMessage(UUID.randomUUID().toString(), channel, user, null,
                prefix + ":cv-" + user, text, Instant.now(), meta));
    }

    @Test
    void codeInShopeeChatIsClaimedWithoutBrainAndMaskedInHistory() {
        String code = links.issue(lan.getId()).code();

        BotReply reply = say(ChannelType.SHOPEE, buyer, "mã của mình nè " + code.toLowerCase());

        assertThat(reply.finalText()).isEqualTo(LinkCodeChat.CLAIMED);
        assertThat(reply.blocked()).isFalse();
        verify(brain, never()).ask(any(), any());
        assertThat(links.pending(lan.getId())).singleElement()
                .satisfies(r -> assertThat(r.channel()).isEqualTo(ChannelType.SHOPEE));

        List<String> stored = jdbc.queryForList("""
                SELECT m.text FROM conversation_message m JOIN conversation c ON c.id = m.conversation_id
                WHERE c.external_id = ? ORDER BY m.id""", String.class, "shopee:cv-" + buyer);
        assertThat(stored).hasSize(2);
        assertThat(stored.get(0)).contains(LinkCodeChat.MASKED).doesNotContain(code);
    }

    @Test
    void confirmOnWebSendsLinkedMessageAndLaterMessagesCarryCustomer() {
        String code = links.issue(lan.getId()).code();
        say(ChannelType.SHOPEE, buyer, code);
        long requestId = links.pending(lan.getId()).getFirst().id();

        links.confirm(lan.getId(), requestId);

        verify(shopeeChat).sendText(Long.parseLong(buyer), LinkCodeChat.CONFIRMED);

        say(ChannelType.SHOPEE, buyer, "da mình dầu, dùng gì ạ?");
        ArgumentCaptor<CanonicalMessage> asked = ArgumentCaptor.forClass(CanonicalMessage.class);
        verify(brain).ask(asked.capture(), any());
        assertThat(asked.getValue().customerId()).isEqualTo(lan.getId());
        Long convCustomer = jdbc.queryForObject("SELECT customer_id FROM conversation WHERE external_id = ?",
                Long.class, "shopee:cv-" + buyer);
        assertThat(convCustomer).isEqualTo(lan.getId());
    }

    @Test
    void tiktokConfirmRepliesInSameConversation() {
        String user = "tt-" + buyer;
        String code = links.issue(lan.getId()).code();
        assertThat(say(ChannelType.TIKTOK, user, code).finalText()).isEqualTo(LinkCodeChat.CLAIMED);

        links.confirm(lan.getId(), links.pending(lan.getId()).getFirst().id());

        verify(tiktok).sendText("shop-1", "cv-" + user, LinkCodeChat.CONFIRMED);
    }

    @Test
    void wrongCodesCountDownThenLock() {
        for (int left = 4; left >= 1; left--) {
            assertThat(say(ChannelType.SHOPEE, buyer, "OMNI-ZZZZZZ").finalText())
                    .isEqualTo(LinkCodeChat.INVALID.formatted(left));
        }
        assertThat(say(ChannelType.SHOPEE, buyer, "OMNI-ZZZZZZ").finalText()).startsWith("Bạn đã nhập sai mã quá nhiều lần");

        String code = links.issue(lan.getId()).code();
        assertThat(say(ChannelType.SHOPEE, buyer, code).finalText()).startsWith("Bạn đã nhập sai mã quá nhiều lần");
        verify(brain, never()).ask(any(), any());
    }

    @Test
    void usedCodeIsReportedExpired() {
        String code = links.issue(lan.getId()).code();
        say(ChannelType.SHOPEE, buyer, code);

        String other = Long.toString(Long.parseLong(buyer) + 1);
        assertThat(say(ChannelType.SHOPEE, other, code).finalText()).isEqualTo(LinkCodeChat.EXPIRED.formatted(4));
    }

    @Test
    void codeOnWebChannelGoesToBrainAsUsual() {
        String code = links.issue(lan.getId()).code();

        BotReply reply = say(ChannelType.WEB, "session-" + buyer, code);

        assertThat(reply.finalText()).isEqualTo("Dạ shop tư vấn bạn ạ.");
        verify(brain).ask(any(), any());
        verify(shopeeChat, never()).sendText(anyLong(), anyString());
        verify(tiktok, never()).sendText(anyString(), anyString(), eq(LinkCodeChat.CONFIRMED));
        assertThat(links.pending(lan.getId())).isEmpty();
    }
}
