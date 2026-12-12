package com.integrity.security;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@Profile("local")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="integrity.standalone.enabled",havingValue="false",matchIfMissing=true)
final class LocalDevelopmentIdentity implements IdentityAdapter {
    private final String writer;
    private final String reader;

    LocalDevelopmentIdentity(Environment environment) {
        if (!Arrays.equals(environment.getActiveProfiles(), new String[]{"local"})
                || !"127.0.0.1".equals(environment.getRequiredProperty("server.address"))) {
            throw new IllegalStateException("Development authentication requires the single local profile and IPv4 loopback");
        }
        writer = secret(environment, "INTEGRITY_LOCAL_WRITER");
        reader = secret(environment, "INTEGRITY_LOCAL_READER");
        if (writer.equals(reader)) {
            throw new IllegalStateException("Development identities must have distinct credentials");
        }
    }

    private static String secret(Environment environment, String key) {
        String value = environment.getRequiredProperty(key);
        if (!value.matches("[a-f0-9]{64}")) throw new IllegalStateException("Invalid credential configuration for " + key);
        return value;
    }

    @Override
    public Optional<Identity> resolve(HttpServletRequest request) {
        try {
            if (!InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress()) return Optional.empty();
        } catch (UnknownHostException invalidAddress) {
            return Optional.empty();
        }
        String header = request.getHeader("Authorization");
        if (header == null || !header.matches("Bearer [a-f0-9]{64}")) return Optional.empty();
        String token = header.substring(7);
        if (matches(writer, token)) {
            return Optional.of(new Identity("local-questionnaire-editor", "local", Set.of(
                    "integrity:questionnaire:read", "integrity:questionnaire:write", "integrity:questionnaire:delete",
                    "integrity:activity:read", "integrity:activity:write", "integrity:roster:read",
                    "integrity:roster:write", "integrity:roster:export", "integrity:template:read",
                    "integrity:template:write", "integrity:message:read", "integrity:message:send",
                    "integrity:results:summary", "integrity:results:detail", "integrity:results:export")));
        }
        if (matches(reader, token)) {
            return Optional.of(new Identity("local-questionnaire-reader", "local", Set.of("integrity:questionnaire:read", "integrity:activity:read", "integrity:template:read")));
        }
        return Optional.empty();
    }

    private static boolean matches(String expected, String supplied) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8));
    }
}
