package com.campustrade.config;

import com.campustrade.common.ErrorCode;
import com.campustrade.common.R;
import com.campustrade.security.SessionAuthFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.io.IOException;

@Configuration
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private static final String U = "/api/v1";

    private final SessionAuthFilter sessionAuthFilter;
    private final ObjectMapper objectMapper;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        // 登录态在 Redis 会话里，不用 Servlet 的 HttpSession；Cookie 设了 SameSite=Lax，跨站请求不会带上，所以不再另做 CSRF token
        http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.POST, U + "/auth/email-codes", U + "/auth/register",
                                U + "/auth/login", U + "/auth/password/reset", "/api/admin/v1/auth/login").permitAll()
                        .requestMatchers(U + "/users/me", U + "/users/me/**").authenticated()
                        .requestMatchers(HttpMethod.GET, U + "/auth/captcha", U + "/common/**", U + "/home", U + "/announcements/**",
                                U + "/search/hot-words", U + "/goods", U + "/goods/*", U + "/users/*",
                                U + "/users/*/goods", U + "/users/*/reviews", U + "/wants", U + "/wants/*",
                                U + "/review-tags").permitAll()
                        .requestMatchers("/ws", "/ws/**", "/ws-sockjs/**", "/api/pay/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/uploads/**", "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**")
                        .permitAll()
                        .requestMatchers("/api/admin/v1/**").hasRole("ADMIN")
                        .requestMatchers(U + "/**").hasRole("USER")
                        .anyRequest().denyAll())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, resp, ex) ->
                                write(resp, HttpServletResponse.SC_UNAUTHORIZED, ErrorCode.UNAUTHORIZED))
                        .accessDeniedHandler((req, resp, ex) ->
                                write(resp, HttpServletResponse.SC_FORBIDDEN, ErrorCode.FORBIDDEN)))
                .addFilterBefore(sessionAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private void write(HttpServletResponse resp, int status, ErrorCode ec) throws IOException {
        resp.setStatus(status);
        resp.setContentType(MediaType.APPLICATION_JSON_VALUE);
        resp.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(resp.getWriter(), R.fail(ec.getCode(), ec.getMessage(), null));
    }
}
