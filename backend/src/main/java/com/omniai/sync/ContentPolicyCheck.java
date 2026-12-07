package com.omniai.sync;

import com.omniai.common.ChannelType;
import com.omniai.policy.PolicyEngine;
import com.omniai.policy.PolicyViolation;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Kiểm nội dung sẽ đẩy ra sàn bằng chính luật kênh (T-54.4, US-54, decisions #89): tên / mô tả sản phẩm, tên khuyến mãi,
 * mã voucher. Vi phạm thì KHÔNG gửi, dòng đồng bộ thành FAILED (không thử lại) kèm luật và đoạn vi phạm để admin sửa
 * rồi bấm thử lại. Vì sao: sàn tự duyệt bằng cùng bộ luật (simulator T-54.1, T-54.2) và khoá sản phẩm vi phạm; hub chặn
 * trước thì shop không bị tính điểm phạt. Dùng {@link PolicyEngine#contentViolations}: gồm cả luật {@code scope: content}
 * (cam kết tuyệt đối "tốt nhất", "số 1"...), mọi hành động (kể cả redact) đều tính là vi phạm.
 */
@Component
public class ContentPolicyCheck {

    private final PolicyEngine policy;

    public ContentPolicyCheck(PolicyEngine policy) {
        this.policy = policy;
    }

    /** Vi phạm của các đoạn nội dung trên kênh; kênh không có trong enum (lạ) thì không kiểm. */
    public List<PolicyViolation> violations(String channel, String... texts) {
        ChannelType type;
        try {
            type = ChannelType.valueOf(channel);
        } catch (IllegalArgumentException | NullPointerException e) {
            return List.of();
        }
        String text = Arrays.stream(texts).filter(Objects::nonNull).collect(Collectors.joining("\n"));
        return policy.contentViolations(type, text);
    }

    /** Ném {@link SyncException} không thử lại khi nội dung vi phạm luật của kênh. */
    public void require(String channel, String... texts) {
        List<PolicyViolation> found = violations(channel, texts);
        if (!found.isEmpty()) {
            throw new SyncException("Nội dung vi phạm luật kênh " + channel + ": " + found.stream()
                    .map(v -> v.ruleId() + " («" + v.matched() + "»)")
                    .collect(Collectors.joining(", ")) + ". Sửa nội dung rồi bấm thử lại.", false);
        }
    }
}
