package com.ffis.arb.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

public record CurrentUser(long id, String username, String fullName, String role) {

    public static CurrentUser get() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null || !(a.getPrincipal() instanceof CurrentUser u)) {
            throw new IllegalStateException("No authenticated user");
        }
        return u;
    }

    public String actor() { return role + ":" + username; }
}
