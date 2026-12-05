package com.omniai.channel;

import com.omniai.channel.simulator.SimulatorAdapter;
import com.omniai.channel.simulator.SimulatorRequest;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** T-24.3: tin từ API simulator không được coi là người mua sàn (không gắn khách, không nhận mã OMNI). */
class LinkCodeChatSourceTest {

    @Test
    void simulatorMessagesAreNotMarketplaceBuyers() {
        CanonicalMessage fromSimulator = new SimulatorAdapter(ChannelType.SHOPEE)
                .toCanonical(new SimulatorRequest("m1", "buyer-123", "OMNI-ABCD"));
        assertThat(LinkCodeChat.isMarketplace(fromSimulator)).isFalse();
    }

    @Test
    void realMarketplaceMessagesStillAre() {
        CanonicalMessage real = new CanonicalMessage("m2", ChannelType.SHOPEE, "buyer-123", null, "shopee:buyer-123",
                "hi", Instant.now(), Map.of("shopId", 10001));
        assertThat(LinkCodeChat.isMarketplace(real)).isTrue();
    }
}
