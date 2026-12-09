package com.omniai.channel.web;

import com.omniai.common.ChannelType;
import com.omniai.conversation.ConversationMessage;
import com.omniai.conversation.ConversationMessageRepository;
import com.omniai.conversation.ConversationRepository;
import com.omniai.identity.SessionCookies;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Widget tải lại tin cũ khi mở trang (T-58.9, decisions #108): {@code GET /api/chat/history}. Chỉ trả hội thoại WEB của
 * chính người gọi: khách đã đăng nhập theo cookie phiên, khách vãng lai theo cookie {@code omniai_guest} (chưa có thì cấp
 * mới, trả rỗng). Chỉ câu khách nhận (finalText), không có câu gốc của AI hay luật đã chặn. 50 tin gần nhất.
 */
@RestController
public class ChatHistoryController {

    static final int LIMIT = 50;

    public record HistoryLine(String from, String text, boolean agent, boolean handoff, Instant at) {
    }

    private final ConversationRepository conversations;
    private final ConversationMessageRepository messages;
    private final JwtDecoder customerJwt;
    private final GuestCookies guests;

    public ChatHistoryController(ConversationRepository conversations, ConversationMessageRepository messages,
                                 JwtDecoder customerJwt, GuestCookies guests) {
        this.conversations = conversations;
        this.messages = messages;
        this.customerJwt = customerJwt;
        this.guests = guests;
    }

    @GetMapping("/api/chat/history")
    @Transactional(readOnly = true)
    public ResponseEntity<List<HistoryLine>> history(HttpServletRequest request) {
        String customer = customerOf(request);
        if (customer != null) {
            return ResponseEntity.ok(lines("web:c" + customer));
        }
        String guest = GuestCookies.read(request);
        if (guest == null) {
            return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, guests.issue(GuestCookies.newId()).toString()).body(List.of());
        }
        return ResponseEntity.ok(lines("web:g" + guest));
    }

    private String customerOf(HttpServletRequest request) {
        String token = SessionCookies.read(request);
        if (token == null) {
            return null;
        }
        try {
            return customerJwt.decode(token).getSubject();
        } catch (JwtException e) {
            return null; // hết hạn / bị thu hồi: xem như chưa đăng nhập
        }
    }

    private List<HistoryLine> lines(String conversationKey) {
        return conversations.findByChannelAndExternalId(ChannelType.WEB, conversationKey)
                .map(c -> {
                    List<ConversationMessage> recent = messages.findTop50ByConversationIdOrderByCreatedAtDescIdDesc(c.getId());
                    List<HistoryLine> out = new ArrayList<>(recent.size());
                    for (int i = recent.size() - 1; i >= 0; i--) {
                        ConversationMessage m = recent.get(i);
                        boolean in = m.getDirection() == ConversationMessage.Direction.IN;
                        out.add(new HistoryLine(in ? "user" : "bot", m.getText(),
                                !in && m.getAuthor() == ConversationMessage.Author.AGENT, !in && m.isHandoff(), m.getCreatedAt()));
                    }
                    return out;
                })
                .orElse(List.of());
    }
}
