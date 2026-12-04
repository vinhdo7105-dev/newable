package vn.cinemaclub.identity;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;

    public AuthController(JdbcTemplate jdbc, PasswordEncoder passwordEncoder, JwtEncoder jwtEncoder) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        List<Map<String, Object>> users = jdbc.queryForList(
                "SELECT email, full_name, password_hash, status FROM users WHERE email = ?",
                request.email().trim().toLowerCase());
        if (users.isEmpty() || !"ACTIVE".equals(users.get(0).get("status"))
                || !passwordEncoder.matches(request.password(), (String) users.get(0).get("password_hash"))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Email hoặc mật khẩu không đúng.");
        }

        String email = (String) users.get(0).get("email");
        String fullName = (String) users.get(0).get("full_name");
        List<Map<String, Object>> assignments = jdbc.queryForList(
                "SELECT role_code, cinema_id FROM user_roles WHERE user_email = ?", email);
        List<String> roles = assignments.stream().map(row -> (String) row.get("role_code")).distinct().toList();
        List<Integer> cinemaIds = assignments.stream()
                .map(row -> row.get("cinema_id"))
                .filter(id -> id != null)
                .map(id -> ((Number) id).intValue())
                .distinct()
                .toList();
        return new LoginResponse(createToken(email, roles, cinemaIds), 3600, new UserView(email, fullName, roles, cinemaIds));
    }

    @PostMapping("/register")
    @Transactional
    public Map<String, String> register(@Valid @RequestBody RegisterRequest request) {
        String email = request.email().trim().toLowerCase();
        try {
            jdbc.update("INSERT INTO users (email, full_name, password_hash, status) VALUES (?, ?, ?, 'ACTIVE')",
                    email, request.fullName().trim(), passwordEncoder.encode(request.password()));
            jdbc.update("INSERT INTO user_roles (user_email, role_code, cinema_id) VALUES (?, 'CUSTOMER', NULL)", email);
        } catch (org.springframework.dao.DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email đã được đăng ký.");
        }
        return Map.of("message", "Tạo tài khoản thành công. Vui lòng đăng nhập.");
    }

    @GetMapping("/me")
    public UserView me(@AuthenticationPrincipal Jwt token) {
        List<String> roles = token.getClaimAsStringList("roles");
        List<Integer> cinemaIds = token.getClaimAsStringList("cinemaIds").stream()
                .map(Integer::valueOf)
                .toList();
        String email = token.getSubject();
        List<Map<String, Object>> users = jdbc.queryForList("SELECT full_name FROM users WHERE email = ?", email);
        return new UserView(email, users.isEmpty() ? email : (String) users.get(0).get("full_name"), roles, cinemaIds);
    }

    private String createToken(String email, List<String> roles, List<Integer> cinemaIds) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("cinema-club-identity")
                .issuedAt(now)
                .expiresAt(now.plus(1, ChronoUnit.HOURS))
                .subject(email)
                .claim("roles", roles)
                .claim("cinemaIds", cinemaIds.stream().map(String::valueOf).toList())
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    public record LoginRequest(@Email @NotBlank String email, @NotBlank String password) {}

    public record RegisterRequest(
            @Email @NotBlank String email,
            @NotBlank @Size(min = 2, max = 120) String fullName,
            @NotBlank @Size(min = 8, max = 72) String password) {}

    public record LoginResponse(String accessToken, int expiresIn, UserView user) {}

    public record UserView(String email, String fullName, List<String> roles, List<Integer> cinemaIds) {}
}
