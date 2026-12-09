package com.omniai.conversation;

import com.omniai.common.ChannelType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * Khách xem và tự xoá từng hội thoại của mình ở mọi kênh đã liên kết (T-58.9, decisions #108, US-30). Trước đây chỉ xoá
 * được cả tài khoản. Xoá hội thoại xoá luôn mọi tin (ON DELETE CASCADE, V11); số đo độ trễ / chi phí giữ ở dạng ẩn danh.
 */
@RestController
public class MeConversationController {

    public record MyConversation(Long id, ChannelType channel, Instant startedAt, Instant lastMessageAt, int messageCount) {
    }

    private final ConversationRepository conversations;

    public MeConversationController(ConversationRepository conversations) {
        this.conversations = conversations;
    }

    @GetMapping("/api/me/conversations")
    @Transactional(readOnly = true)
    public List<MyConversation> list(@AuthenticationPrincipal Jwt jwt) {
        return conversations.findByCustomerIdOrderByLastMessageAtDesc(Long.parseLong(jwt.getSubject())).stream()
                .map(c -> new MyConversation(c.getId(), c.getChannel(), c.getStartedAt(), c.getLastMessageAt(), c.getMessageCount()))
                .toList();
    }

    /** Chỉ xoá hội thoại của chính khách; của người khác hay không có thì 404 như nhau (không lộ id). */
    @DeleteMapping("/api/me/conversations/{id}")
    @Transactional
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        long me = Long.parseLong(jwt.getSubject());
        return conversations.findById(id)
                .filter(c -> c.getCustomerId() != null && c.getCustomerId() == me)
                .map(c -> {
                    conversations.deleteMessagesOf(c.getId());
                    conversations.delete(c);
                    return ResponseEntity.noContent().<Void>build();
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
