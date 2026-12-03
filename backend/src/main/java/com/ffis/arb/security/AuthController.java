package com.ffis.arb.security;

import com.ffis.arb.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final JdbcClient db;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    public AuthController(JdbcClient db, PasswordEncoder encoder, JwtService jwt) {
        this.db = db; this.encoder = encoder; this.jwt = jwt;
    }

    public record LoginRequest(String username, String password) {}

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody LoginRequest req) {
        var row = db.sql("SELECT id, username, full_name, role, password_hash FROM app_user WHERE username = ?")
                .param(req.username() == null ? "" : req.username().trim().toLowerCase())
                .query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Invalid username or password"));
        if (req.password() == null || !encoder.matches(req.password(), (String) row.get("password_hash"))) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
        }
        var u = new CurrentUser(((Number) row.get("id")).longValue(), (String) row.get("username"),
                (String) row.get("full_name"), (String) row.get("role"));
        return Map.of("token", jwt.issue(u), "user", u);
    }

    @GetMapping("/me")
    public CurrentUser me() { return CurrentUser.get(); }
}
