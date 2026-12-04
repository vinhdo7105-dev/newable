package vn.cinemaclub.identity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class DemoAccountSeeder implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final String adminPassword;
    private final String cashierPassword;
    private final String checkerPassword;
    private final String customerPassword;

    public DemoAccountSeeder(
            JdbcTemplate jdbc,
            PasswordEncoder passwordEncoder,
            @Value("${app.demo.admin-password}") String adminPassword,
            @Value("${app.demo.cashier-password}") String cashierPassword,
            @Value("${app.demo.checker-password}") String checkerPassword,
            @Value("${app.demo.customer-password}") String customerPassword) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.adminPassword = adminPassword;
        this.cashierPassword = cashierPassword;
        this.checkerPassword = checkerPassword;
        this.customerPassword = customerPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        seed("admin@cinema.demo", "Admin Demo", adminPassword, "ADMIN", null);
        seed("cashier@cinema.demo", "Nhân viên Thu ngân", cashierPassword, "STAFF_CASHIER", 1);
        seed("checker@cinema.demo", "Nhân viên Soát vé", checkerPassword, "STAFF_CHECKER", 1);
        seed("customer@cinema.demo", "Khách hàng Demo", customerPassword, "CUSTOMER", null);
    }

    private void seed(String email, String fullName, String password, String role, Integer cinemaId) {
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
        if (exists != null && exists == 0) {
            jdbc.update("INSERT INTO users (email, full_name, password_hash, status) VALUES (?, ?, ?, 'ACTIVE')",
                    email, fullName, passwordEncoder.encode(password));
        }
        Integer assignmentExists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_roles WHERE user_email = ? AND role_code = ?",
                Integer.class, email, role);
        if (assignmentExists != null && assignmentExists == 0) {
            jdbc.update("INSERT INTO user_roles (user_email, role_code, cinema_id) VALUES (?, ?, ?)",
                    email, role, cinemaId);
        }
    }
}
