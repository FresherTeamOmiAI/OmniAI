package com.omniai.channel;

import com.omniai.conversation.MessageView;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /api/conversations/{id}/reply {text}: admin trả lời thay bot trên đúng kênh (US-35, T-35.2). Cần ADMIN như
 * mọi /api/conversations/**. Chưa nhận hội thoại thì tự nhận. Owner: TuTM.
 */
@RestController
@RequestMapping("/api/conversations")
public class AgentReplyController {

    public record ReplyRequest(String text) {
    }

    private final AgentReplyService service;

    public AgentReplyController(AgentReplyService service) {
        this.service = service;
    }

    @PostMapping("/{id}/reply")
    public MessageView reply(@PathVariable Long id, @RequestBody(required = false) ReplyRequest body,
                             Authentication auth) {
        return service.reply(id, auth.getName(), body == null ? null : body.text());
    }
}
