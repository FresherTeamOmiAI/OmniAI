package com.omniai.reminder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Job hằng ngày (T-39.2): tính nhắc cho mọi khách đã bật nhắc, để nhắc đã sẵn khi khách mở /account. Chỉ ghi DB, không
 * gửi gì ra kênh nào (nhắc chỉ hiện trên web, decisions #96). Khách mở trang thì {@link ReminderService#list} cũng
 * tính lại, nên job lỡ 1 ngày không làm mất nhắc.
 */
@Component
public class ReminderJob {

    private static final Logger log = LoggerFactory.getLogger(ReminderJob.class);

    private final ReminderService reminders;
    private final boolean enabled;

    public ReminderJob(ReminderService reminders, @Value("${omniai.reminder.enabled:true}") boolean enabled) {
        this.reminders = reminders;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${omniai.reminder.cron:0 30 6 * * *}", zone = "Asia/Ho_Chi_Minh")
    public void daily() {
        if (enabled) {
            runOnce();
        }
    }

    /** 1 lượt cho mọi khách đã bật; trả tổng số nhắc mới. Test gọi trực tiếp. */
    public int runOnce() {
        int created = 0;
        for (Long id : reminders.enabledCustomers()) {
            try {
                created += reminders.refresh(id);
            } catch (RuntimeException e) {
                log.warn("Không tính được nhắc cho khách {}: {}", id, e.toString());
            }
        }
        log.info("Job nhắc mua lại: {} nhắc mới", created);
        return created;
    }
}
