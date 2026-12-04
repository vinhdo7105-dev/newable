package vn.cinemaclub.identity;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin/staff")
@PreAuthorize("hasRole('ADMIN')")
public class AdminStaffController {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;

    public AdminStaffController(JdbcTemplate jdbc, PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
    }

    @GetMapping
    public List<Map<String, Object>> listStaff() {
        return jdbc.queryForList(
                "SELECT u.email, u.full_name, u.status, r.role_code, r.cinema_id "
                        + "FROM users u JOIN user_roles r ON r.user_email = u.email "
                        + "WHERE r.role_code IN ('STAFF_CASHIER', 'STAFF_CHECKER') ORDER BY u.full_name");
    }

    @PostMapping
    @Transactional
    public Map<String, String> createStaff(@Valid @RequestBody CreateStaffRequest request) {
        if (!List.of("STAFF_CASHIER", "STAFF_CHECKER").contains(request.roleCode())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Vai trò nhân viên không hợp lệ.");
        }
        String email = request.email().trim().toLowerCase();
        try {
            jdbc.update("INSERT INTO users (email, full_name, password_hash, status) VALUES (?, ?, ?, 'ACTIVE')",
                    email, request.fullName().trim(), passwordEncoder.encode(request.password()));
            jdbc.update("INSERT INTO user_roles (user_email, role_code, cinema_id) VALUES (?, ?, ?)",
                    email, request.roleCode(), request.cinemaId());
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email nhân viên đã tồn tại.");
        }
        return Map.of("email", email, "role", request.roleCode(), "message", "Đã tạo tài khoản nhân viên.");
    }

    @PutMapping("/{email}/disable")
    @Transactional
    public Map<String, String> disableStaff(@PathVariable String email) {
        String normalizedEmail = email.trim().toLowerCase();
        int changed = jdbc.update("UPDATE users SET status = 'DISABLED' WHERE email = ? "
                + "AND email IN (SELECT user_email FROM user_roles WHERE role_code LIKE 'STAFF_%')", normalizedEmail);
        if (changed == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy tài khoản nhân viên.");
        }
        return Map.of("email", normalizedEmail, "status", "DISABLED");
    }

    public record CreateStaffRequest(
            @Email @NotBlank String email,
            @NotBlank @Size(min = 2, max = 120) String fullName,
            @NotBlank @Size(min = 10, max = 72) String password,
            @NotBlank String roleCode,
            @NotNull @Positive Integer cinemaId) {}
}
