package com.ffis.arb.security;

import com.ffis.arb.common.ArbProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

@Service
public class JwtService {
    private final SecretKey key;
    private final int ttlMinutes;

    public JwtService(ArbProperties props) {
        this.key = Keys.hmacShaKeyFor(props.jwtSecret().getBytes(StandardCharsets.UTF_8));
        this.ttlMinutes = props.jwtTtlMinutes();
    }

    public String issue(CurrentUser u) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(u.username())
                .claim("uid", u.id())
                .claim("name", u.fullName())
                .claim("role", u.role())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttlMinutes, ChronoUnit.MINUTES)))
                .signWith(key)
                .compact();
    }

    public CurrentUser parse(String token) {
        Claims c = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        return new CurrentUser(((Number) c.get("uid")).longValue(), c.getSubject(),
                (String) c.get("name"), (String) c.get("role"));
    }
}
