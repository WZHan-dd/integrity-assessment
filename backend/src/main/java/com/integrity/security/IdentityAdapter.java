package com.integrity.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.Set;

/** Implementations must verify credentials before deriving the tenant and permissions. */
public interface IdentityAdapter {
    Optional<Identity> resolve(HttpServletRequest request);

    record Identity(String subject, String tenant, Set<String> permissions) {}
}
