package com.omniai.channel.tiktok;

import com.omniai.channel.tiktok.TiktokModels.Conversation;
import com.omniai.channel.tiktok.TiktokModels.NewMessageEvent;
import com.omniai.channel.tiktok.TiktokModels.Participant;
import com.omniai.common.CanonicalMessage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** E2E 07/12: chat dùng im_user_id, đơn dùng user_id; hub phải quy về user_id để liên kết bằng mã đơn có tác dụng. */
class TiktokBuyerIdsTest {

    private static Conversation conversation(String id, String imUserId, String userId) {
        return new Conversation(id, 2, true, 0, 0L, List.of(
                new Participant(imUserId, userId, "BUYER", "Lan", null),
                new Participant("im_shop", "shop-1", "SHOP", "Shop", null)), null);
    }

    @Test
    void imUserIdMapsToBuyerUserIdAndIsCached() {
        TiktokShopClient client = mock(TiktokShopClient.class);
        when(client.listConversations("shop-1")).thenReturn(List.of(
                conversation("c1", "im-111", "buyer-lan"), conversation("c2", "im-222", "buyer-mai")));
        TiktokBuyerIds ids = new TiktokBuyerIds(client);

        assertThat(ids.buyerId("shop-1", "im-111")).isEqualTo("buyer-lan");
        assertThat(ids.buyerId("shop-1", "im-222")).isEqualTo("buyer-mai");
        assertThat(ids.buyerId("shop-1", "im-111")).isEqualTo("buyer-lan");
        verify(client, times(1)).listConversations("shop-1");
    }

    @Test
    void unknownBuyerOrApiErrorFallsBackToImUserId() {
        TiktokShopClient client = mock(TiktokShopClient.class);
        when(client.listConversations("shop-1")).thenReturn(List.of(conversation("c1", "im-111", "buyer-lan")));
        assertThat(new TiktokBuyerIds(client).buyerId("shop-1", "im-999")).isEqualTo("im-999");

        TiktokShopClient broken = mock(TiktokShopClient.class);
        when(broken.listConversations("shop-1")).thenThrow(new IllegalStateException("token hết hạn"));
        assertThat(new TiktokBuyerIds(broken).buyerId("shop-1", "im-111")).isEqualTo("im-111");
    }

    @Test
    void canonicalMessageUsesBuyerUserIdWhenKnown() {
        NewMessageEvent event = new NewMessageEvent("m1", "c1", "TEXT", "{\"content\":\"chào shop\"}", 0L, true,
                "1", new TiktokModels.Sender("im-111", "BUYER", "Lan", null));
        TiktokChatAdapter adapter = new TiktokChatAdapter();

        CanonicalMessage linked = adapter.toCanonical(new TiktokChatAdapter.Inbound("shop-1", "n1", event, "buyer-lan"));
        CanonicalMessage unknown = adapter.toCanonical(new TiktokChatAdapter.Inbound("shop-1", "n1", event));

        assertThat(linked.channelUserId()).isEqualTo("buyer-lan");
        assertThat(linked.metadata()).containsEntry("tiktokImUserId", "im-111");
        assertThat(unknown.channelUserId()).isEqualTo("im-111");
    }
}
