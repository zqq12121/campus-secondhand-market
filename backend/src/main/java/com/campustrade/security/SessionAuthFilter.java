package com.campustrade.security;

import com.campustrade.module.admin.system.mapper.AdminUserMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 从 Cookie 取会话 ID 并到 Redis 查登录主体：/api/admin/** 读后台 Cookie，其余读用户端 Cookie。
 * 会话无效时不报错，交给 Security 规则决定是否需要登录（支持"可选登录"接口）。
 */
@Component
@RequiredArgsConstructor
public class SessionAuthFilter extends OncePerRequestFilter {

    private final SessionStore sessionStore;
    private final AdminUserMapper adminUserMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        TokenType type = request.getRequestURI().startsWith("/api/admin/") ? TokenType.ADMIN : TokenType.USER;
        Cookie cookie = WebUtils.getCookie(request, SessionStore.cookieName(type));
        if (cookie != null) {
            authenticate(cookie.getValue(), type);
        }
        chain.doFilter(request, response);
    }

    private void authenticate(String sessionId, TokenType type) {
        Long id = sessionStore.resolve(type, sessionId);
        if (id == null) {
            return;
        }
        Set<String> permissions = new HashSet<>();
        List<SimpleGrantedAuthority> authorities = new ArrayList<>();
        if (type == TokenType.ADMIN) {
            permissions.addAll(adminUserMapper.selectPermissionCodes(id));
            permissions.forEach(p -> authorities.add(new SimpleGrantedAuthority(p)));
            authorities.add(new SimpleGrantedAuthority("ROLE_ADMIN"));
        } else {
            authorities.add(new SimpleGrantedAuthority("ROLE_USER"));
        }
        LoginUser user = new LoginUser(id, type, sessionId, permissions);
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(user, null, authorities));
    }
}
