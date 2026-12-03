package com.ffis.arb.security;

import com.ffis.arb.common.ArbProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Seeds demo users (synthetic) on first start. */
@Component
@Order(1)
public class UserSeeder implements ApplicationRunner {
    private final JdbcClient db;
    private final PasswordEncoder encoder;
    private final ArbProperties props;

    public UserSeeder(JdbcClient db, PasswordEncoder encoder, ArbProperties props) {
        this.db = db; this.encoder = encoder; this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) {
        seed("sa.alice", "Alice Morgan (Solution Architect)", "SA");
        seed("sa.raj", "Raj Patel (Solution Architect)", "SA");
        seed("ea.emma", "Emma Clarke (Enterprise Architect)", "EA");
        seed("ea.lead", "Daniel Okafor (EA Lead)", "EA");
        seed("admin", "System Administrator", "ADMIN");
    }

    private void seed(String username, String name, String role) {
        Integer n = db.sql("SELECT count(*) FROM app_user WHERE username = ?").param(username).query(Integer.class).single();
        if (n == 0) {
            db.sql("INSERT INTO app_user(username, password_hash, full_name, role) VALUES (?,?,?,?)")
                    .params(username, encoder.encode(props.demoPassword()), name, role).update();
        }
    }
}
