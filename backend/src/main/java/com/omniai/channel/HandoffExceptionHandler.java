package com.omniai.channel;

import com.omniai.common.Problems;
import com.omniai.conversation.ConversationController;
import com.omniai.conversation.HandoffService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Lỗi của hàng chờ nhân viên và trả lời thay bot (US-35) theo ProblemDetail chung ({@link Problems}, T-57.1): có
 * {@code code} để FE phân biệt. Giữ thêm {@code error} (cùng giá trị) cho client cũ đọc theo tên trước T-57.1.
 */
@RestControllerAdvice(assignableTypes = {ConversationController.class, AgentReplyController.class})
class HandoffExceptionHandler {

    @ExceptionHandler(HandoffService.NotFound.class)
    ProblemDetail notFound(HandoffService.NotFound e) {
        return problem(HttpStatus.NOT_FOUND, "Không tìm thấy", e.getMessage(), "not_found");
    }

    @ExceptionHandler(HandoffService.AssignedToOther.class)
    ProblemDetail assignedToOther(HandoffService.AssignedToOther e) {
        ProblemDetail pd = problem(HttpStatus.CONFLICT, "Nhân viên khác đang xử lý", e.getMessage(), "assigned_to_other");
        pd.setProperty("assignedTo", e.assignedTo());
        return pd;
    }

    @ExceptionHandler(AgentReplyService.Blocked.class)
    ProblemDetail blocked(AgentReplyService.Blocked e) {
        ProblemDetail pd = problem(HttpStatus.UNPROCESSABLE_CONTENT, "Câu trả lời vi phạm luật kênh", e.getMessage(),
                "policy_blocked");
        pd.setProperty("violations", e.violations());
        return pd;
    }

    @ExceptionHandler(AgentReplyService.NotDelivered.class)
    ProblemDetail notDelivered(AgentReplyService.NotDelivered e) {
        return problem(HttpStatus.BAD_GATEWAY, "Chưa gửi được tới khách", e.getMessage(), "not_delivered");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, "Yêu cầu không hợp lệ", e.getMessage(), "invalid_request");
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail, String code) {
        ProblemDetail pd = Problems.of(status, title, detail, code);
        pd.setProperty("error", code);
        return pd;
    }
}
