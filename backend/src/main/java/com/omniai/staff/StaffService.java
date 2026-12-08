package com.omniai.staff;

import com.omniai.common.TtlCache;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Quản lý tài khoản nhân viên (T-58.6): tạo, khoá / mở, đổi vai trò, đặt lại mật khẩu; kiểm đăng nhập. */
@Service
public class StaffService {

    private static final Pattern USERNAME = Pattern.compile("[a-z0-9._-]{3,50}");
    static final int MIN_PASSWORD = 8;

    /** Lỗi dữ liệu nhân viên → 400 / 409 kèm câu tiếng Việt (StaffController). */
    public static class StaffError extends RuntimeException {
        private final boolean conflict;

        StaffError(String message, boolean conflict) {
            super(message);
            this.conflict = conflict;
        }

        public boolean conflict() {
            return conflict;
        }
    }

    public record StaffView(Long id, String username, StaffAccount.Role role, boolean active, java.time.Instant createdAt) {
        static StaffView of(StaffAccount a) {
            return new StaffView(a.getId(), a.getUsername(), a.getRole(), a.isActive(), a.getCreatedAt());
        }
    }

    private final StaffAccountRepository accounts;
    private final PasswordEncoder encoder;
    private final Clock clock;
    /** Vai trò của tài khoản còn hoạt động, đọc mỗi request bằng cookie: nhớ 30 s, khoá / đổi vai trò thì xoá ngay. */
    private final TtlCache<String, Optional<StaffAccount.Role>> activeRoles = new TtlCache<>(Duration.ofSeconds(30));

    public StaffService(StaffAccountRepository accounts, PasswordEncoder encoder, Clock clock) {
        this.accounts = accounts;
        this.encoder = encoder;
        this.clock = clock;
    }

    public static String normalize(String username) {
        return username == null ? "" : username.strip().toLowerCase(Locale.ROOT);
    }

    @Transactional(readOnly = true)
    public List<StaffView> list() {
        return accounts.findAllByOrderByUsernameAsc().stream().map(StaffView::of).toList();
    }

    @Transactional
    public StaffView create(String username, String password, StaffAccount.Role role) {
        String name = normalize(username);
        if (!USERNAME.matcher(name).matches()) {
            throw new StaffError("Tên đăng nhập 3–50 ký tự, chỉ gồm chữ thường không dấu, số, dấu chấm, gạch dưới, gạch ngang", false);
        }
        checkPassword(password);
        if (role == null) {
            throw new StaffError("Chọn vai trò ADMIN hoặc AGENT", false);
        }
        if (accounts.findByUsername(name).isPresent()) {
            throw new StaffError("Tên đăng nhập " + name + " đã có", true);
        }
        return StaffView.of(accounts.save(new StaffAccount(name, encoder.encode(password), role, clock.instant())));
    }

    @Transactional
    public StaffView update(long id, Boolean active, StaffAccount.Role role, String actor) {
        StaffAccount a = accounts.findById(id).orElseThrow(() -> new StaffError("Không có nhân viên #" + id, true));
        boolean demotesAdmin = a.getRole() == StaffAccount.Role.ADMIN && a.isActive()
                && (Boolean.FALSE.equals(active) || role == StaffAccount.Role.AGENT);
        if (demotesAdmin && a.getUsername().equals(actor)) {
            throw new StaffError("Không tự khoá hoặc tự hạ vai trò của chính mình", true);
        }
        if (demotesAdmin && accounts.countByRoleAndActiveTrue(StaffAccount.Role.ADMIN) <= 1) {
            throw new StaffError("Phải còn ít nhất 1 ADMIN đang hoạt động", true);
        }
        if (active != null) {
            a.setActive(active);
        }
        if (role != null) {
            a.setRole(role);
        }
        a.setUpdatedAt(clock.instant());
        activeRoles.remove(a.getUsername());
        return StaffView.of(a);
    }

    @Transactional
    public void resetPassword(long id, String password) {
        checkPassword(password);
        StaffAccount a = accounts.findById(id).orElseThrow(() -> new StaffError("Không có nhân viên #" + id, true));
        a.setPasswordHash(encoder.encode(password));
        a.setUpdatedAt(clock.instant());
    }

    /** Đăng nhập màn admin: đúng mật khẩu và còn hoạt động thì trả tài khoản. */
    @Transactional(readOnly = true)
    public Optional<StaffAccount> authenticate(String username, String password) {
        return accounts.findByUsername(normalize(username))
                .filter(StaffAccount::isActive)
                .filter(a -> password != null && encoder.matches(password, a.getPasswordHash()));
    }

    /** Vai trò hiện tại nếu tài khoản còn hoạt động (khoá thì phiên cookie hết hiệu lực trong ≤ 30 s, cùng instance thì ngay). */
    public Optional<StaffAccount.Role> activeRole(String username) {
        return activeRoles.get(username).orElseGet(() -> {
            Optional<StaffAccount.Role> role = accounts.findByUsername(username).filter(StaffAccount::isActive).map(StaffAccount::getRole);
            activeRoles.put(username, role);
            return role;
        });
    }

    private static void checkPassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD) {
            throw new StaffError("Mật khẩu tối thiểu " + MIN_PASSWORD + " ký tự", false);
        }
    }
}
