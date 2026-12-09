package com.omniai.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** T-58.17: .env nạp giống _env.bat, biến môi trường thật vẫn thắng, tìm file ở thư mục cha. */
class DotenvEnvironmentPostProcessorTest {

    @TempDir
    Path repo;

    @Test
    void readsLikeEnvBat() throws IOException {
        Path env = Files.writeString(repo.resolve(".env"), """
                # chú thích
                DB_URL=jdbc:postgresql://localhost:5432/omniai?sslmode=disable
                SHOPEE_PARTNER_ID=
                OTP_MAIL_FROM=Lumi Demo Store <demo@example.com>
                   SPRING_PROFILES_ACTIVE=supabase
                không có dấu bằng
                """ + "TIKTOK_APP_SECRET=secret  \n"); // text block tự cắt khoảng trắng cuối dòng nên nối riêng

        Map<String, Object> values = DotenvEnvironmentPostProcessor.read(env);

        assertThat(values).containsEntry("DB_URL", "jdbc:postgresql://localhost:5432/omniai?sslmode=disable")
                .containsEntry("OTP_MAIL_FROM", "Lumi Demo Store <demo@example.com>")
                .containsEntry("SPRING_PROFILES_ACTIVE", "supabase")
                // Giữ nguyên khoảng trắng cuối như _env.bat: simulator chạy bằng .bat ký bằng đúng chuỗi này.
                .containsEntry("TIKTOK_APP_SECRET", "secret  ")
                .doesNotContainKey("SHOPEE_PARTNER_ID"); // rỗng = không đặt, application.yml dùng mặc định
    }

    @Test
    void realEnvironmentWinsAndEnvStyleNamesBind() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        Map.of("DB_URL", "from-real-env")));
        environment.getPropertySources().addLast(new MapPropertySource("applicationYml", Map.of("x", "y")));

        DotenvEnvironmentPostProcessor.apply(environment,
                Map.of("DB_URL", "from-dotenv", "SPRING_PROFILES_ACTIVE", "supabase", "ADMIN_USERNAME", "lan"));

        assertThat(environment.getProperty("DB_URL")).isEqualTo("from-real-env");
        assertThat(environment.getProperty("spring.profiles.active")).isEqualTo("supabase");
        assertThat(environment.getProperty("ADMIN_USERNAME")).isEqualTo("lan");
        // Đứng ngay sau systemEnvironment, trên application.yml.
        assertThat(environment.getPropertySources().precedenceOf(
                environment.getPropertySources().get(DotenvEnvironmentPostProcessor.SOURCE_NAME)))
                .isLessThan(environment.getPropertySources().precedenceOf(
                        environment.getPropertySources().get("applicationYml")));
    }

    @Test
    void findsTheFileInAParentFolderOrAtAnExplicitPath() throws IOException {
        Path env = Files.writeString(repo.resolve(".env"), "A=1\n");
        Path backend = Files.createDirectories(repo.resolve("backend"));

        assertThat(DotenvEnvironmentPostProcessor.locate(backend, null)).isEqualTo(env);
        assertThat(DotenvEnvironmentPostProcessor.locate(backend, env.toString())).isEqualTo(env);
        assertThat(DotenvEnvironmentPostProcessor.locate(backend, repo.resolve("missing.env").toString())).isNull();
    }
}
