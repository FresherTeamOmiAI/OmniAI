package com.omniai.common;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Nạp file {@code .env} của repo khi backend chạy thẳng từ IDE (T-58.17). Trước đây chỉ script trong
 * {@code tools/systembat} nạp hộ ({@code _env.bat}), chạy từ IDE phải tự khai từng biến.
 *
 * <p>Quy tắc giống {@code _env.bat}: dòng {@code KEY=VALUE}, bỏ dòng bắt đầu bằng {@code #}, giá trị rỗng coi như
 * không đặt (để {@code application.yml} dùng giá trị mặc định), giá trị giữ nguyên từng ký tự kể cả khoảng trắng cuối
 * dòng (simulator chạy bằng script .bat nhận đúng chuỗi đó; cắt bớt thì chữ ký TikTok lệch, đã gặp 08/12). Biến môi trường thật và {@code -D} vẫn được ưu tiên:
 * nguồn {@code .env} đứng ngay sau systemEnvironment. Tìm {@code .env} ở thư mục chạy rồi lên tối đa 2 cấp cha
 * (chạy trong {@code backend/} thấy file ở gốc repo), hoặc đường dẫn trong {@code omniai.dotenv.file} /
 * {@code OMNIAI_DOTENV_FILE}. Tắt bằng {@code -Domniai.dotenv=false} hoặc {@code OMNIAI_DOTENV=false}; pom.xml tắt cho
 * test để test không phụ thuộc file {@code .env} của máy dev.
 */
public class DotenvEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String SOURCE_NAME = "omniaiDotenv";

    /** Chạy trước khi đọc application.yml để {@code SPRING_PROFILES_ACTIVE} trong .env bật được profile. */
    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER - 1;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String enabled = System.getProperty("omniai.dotenv", System.getenv().getOrDefault("OMNIAI_DOTENV", "true"));
        if ("false".equalsIgnoreCase(enabled.strip())) {
            return;
        }
        Path file = locate(Path.of("").toAbsolutePath(),
                System.getProperty("omniai.dotenv.file", System.getenv("OMNIAI_DOTENV_FILE")));
        if (file != null) {
            apply(environment, read(file));
        }
    }

    /** File .env được chỉ định, hoặc file đầu tiên thấy ở {@code start} và tối đa 2 cấp cha; null nếu không có. */
    static Path locate(Path start, String explicit) {
        if (explicit != null && !explicit.isBlank()) {
            Path path = Path.of(explicit.strip());
            return Files.isRegularFile(path) ? path : null;
        }
        Path dir = start;
        for (int level = 0; dir != null && level < 3; level++, dir = dir.getParent()) {
            Path candidate = dir.resolve(".env");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    static Map<String, Object> read(Path file) {
        Map<String, Object> values = new LinkedHashMap<>();
        try {
            for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String line = raw.stripLeading();
                int eq = line.indexOf('=');
                if (line.isEmpty() || line.startsWith("#") || eq <= 0) {
                    continue;
                }
                String key = line.substring(0, eq).strip();
                String value = line.substring(eq + 1);
                if (!key.isEmpty() && !value.isEmpty()) {
                    values.put(key, value);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Không đọc được " + file, e);
        }
        return values;
    }

    /** SystemEnvironmentPropertySource để tên kiểu biến môi trường (SPRING_PROFILES_ACTIVE) khớp spring.profiles.active. */
    static void apply(ConfigurableEnvironment environment, Map<String, Object> values) {
        if (values.isEmpty()) {
            return;
        }
        MutablePropertySources sources = environment.getPropertySources();
        SystemEnvironmentPropertySource source = new SystemEnvironmentPropertySource(SOURCE_NAME, values);
        if (sources.contains(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)) {
            sources.addAfter(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, source);
        } else {
            sources.addLast(source);
        }
    }
}
