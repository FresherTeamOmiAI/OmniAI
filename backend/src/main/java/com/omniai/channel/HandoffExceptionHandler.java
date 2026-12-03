package com.omniai.channel;

import com.omniai.conversation.ConversationController;
import com.omniai.conversation.HandoffService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Lỗi của hàng chờ nhân viên và trả lời thay bot (US-35) theo ProblemDetail, có {@code error} để FE phân biệt. */
@RestControllerAdvice(assignableTypes = {ConversationController.class, AgentReplyController.class})
class HandoffExceptionHandler {

    @ExceptionHandler(HandoffService.NotFound.class)
    ProblemDetail notFound(HandoffService.NotFound e) {
        return problem(HttpStatus.NOT_FOUND, "not_found", e.getMessage());
    }

    @ExceptionHandler(HandoffService.AssignedToOther.class)
    ProblemDetail assignedToOther(HandoffService.AssignedToOther e) {
        ProblemDetail pd = problem(HttpStatus.CONFLICT, "assigned_to_other", e.getMessage());
        pd.setProperty("assignedTo", e.assignedTo());
        return pd;
    }

    @ExceptionHandler(AgentReplyService.Blocked.class)
    ProblemDetail blocked(AgentReplyService.Blocked e) {
        ProblemDetail pd = problem(HttpStatus.UNPROCESSABLE_CONTENT, "policy_blocked", e.getMessage());
        pd.setProperty("violations", e.violations());
        return pd;
    }

    @ExceptionHandler(AgentReplyService.NotDelivered.class)
    ProblemDetail notDelivered(AgentReplyService.NotDelivered e) {
        return problem(HttpStatus.BAD_GATEWAY, "not_delivered", e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, "invalid_request", e.getMessage());
    }

    private static ProblemDetail problem(HttpStatus status, String error, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setProperty("error", error);
        return pd;
    }
}
