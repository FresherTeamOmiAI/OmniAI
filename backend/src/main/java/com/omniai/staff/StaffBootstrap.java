package com.omniai.staff;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

/**
 * Bảng nhân viên rỗng (lần đầu chạy V44) thì tạo ADMIN từ ADMIN_USERNAME / ADMIN_PASSWORD, để hệ thống cũ đăng nhập
 * được như trước. Sau đó quản lý nhân viên ở /admin/staff; đổi biến môi trường không đổi tài khoản đã có (T-58.6).
 */
@Component
public class StaffBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StaffBootstrap.class);

    private final StaffAccountRepository accounts;
    private final PasswordEncoder encoder;
    private final Clock clock;
    private final String username;
    private final String password;

    public StaffBootstrap(StaffAccountRepository accounts, PasswordEncoder encoder, Clock clock,
                          @Value("${omniai.admin.username}") String username, @Value("${omniai.admin.password}") String password) {
        this.accounts = accounts;
        this.encoder = encoder;
        this.clock = clock;
        this.username = username;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (accounts.count() > 0) {
            return;
        }
        if (password == null || password.isBlank()) {
            throw new IllegalStateException("ADMIN_PASSWORD không được để trống khi chưa có tài khoản nhân viên nào");
        }
        String name = StaffService.normalize(username);
        accounts.save(new StaffAccount(name, encoder.encode(password), StaffAccount.Role.ADMIN, clock.instant()));
        log.info("Chưa có nhân viên nào: đã tạo ADMIN '{}' từ ADMIN_USERNAME / ADMIN_PASSWORD", name);
    }
}
