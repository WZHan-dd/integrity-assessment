package com.integrity.security;

import com.integrity.web.ApiResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableMethodSecurity
class ApiSecurity {
    @Bean
    SecurityFilterChain api(HttpSecurity http, List<IdentityAdapter> adapters, ObjectMapper json) {
        return http.csrf(csrf -> csrf.disable())
                .formLogin(form -> form.disable()).httpBasic(basic -> basic.disable())
                // The password login creates a fresh session; API authentication must not rotate it per request.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                        .sessionFixation(fixation -> fixation.none()))
                .authorizeHttpRequests(rules -> rules.requestMatchers(org.springframework.http.HttpMethod.GET, "/internal/health/live", "/internal/health/ready", "/internal/health/delivery", "/public-api/integrity/activities/*", "/public-api/integrity/activities/*/ballot", "/public-api/integrity/activities/*/synthetic/status", "/public-api/integrity/activities/*/synthetic/otp-state")
                        .permitAll().requestMatchers(org.springframework.http.HttpMethod.POST, "/admin-api/integrity/auth/login", "/public-api/integrity/activities/*/otp/request", "/public-api/integrity/activities/*/otp/verify",
                                "/public-api/integrity/activities/*/ballot", "/public-api/integrity/activities/*/synthetic/qualify", "/public-api/integrity/activities/*/synthetic/submit")
                        .permitAll().requestMatchers("/admin-api/integrity/**")
                        .authenticated().anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) -> error(response, json, 401, "请通过获准入口认证"))
                        .accessDeniedHandler((request, response, failure) -> error(response, json, 403, "没有此操作的权限")))
                .addFilterBefore(new OncePerRequestFilter() {
                    @Override
                    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                            throws ServletException, IOException {
                        for (IdentityAdapter adapter : adapters) {
                            var resolved = adapter.resolve(request);
                            if (resolved.isEmpty()) continue;
                            var identity = resolved.get();
                            var authorities = identity.permissions().stream().map(SimpleGrantedAuthority::new).toList();
                            var context = SecurityContextHolder.createEmptyContext();
                            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(identity, null, authorities));
                            SecurityContextHolder.setContext(context);
                            break;
                        }
                        chain.doFilter(request, response);
                    }
                }, AnonymousAuthenticationFilter.class).build();
    }

    private static void error(HttpServletResponse response, ObjectMapper json, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        json.writeValue(response.getOutputStream(), new ApiResponse<>(status, message, null));
    }
}
