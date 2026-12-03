package com.omniai.rating;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Đọc đánh giá từ các sàn mỗi {@code omniai.rating.poll-interval-ms} (mặc định 5 phút, US-55). */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(RatingProperties.class)
public class ProductRatingJob {

    private static final Logger log = LoggerFactory.getLogger(ProductRatingJob.class);

    private final ProductRatingService service;
    private final RatingProperties props;

    public ProductRatingJob(ProductRatingService service, RatingProperties props) {
        this.service = service;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${omniai.rating.poll-interval-ms:300000}",
            initialDelayString = "${omniai.rating.initial-delay-ms:30000}")
    public void tick() {
        if (!props.enabled()) {
            return;
        }
        try {
            service.syncAll();
        } catch (RuntimeException e) {
            // DB tạm lỗi: lượt sau đọc lại, không để scheduler dừng.
            log.error("Lượt đọc đánh giá từ sàn lỗi: {}", e.toString());
        }
    }
}
