package com.campustrade.security;

import jakarta.servlet.http.Cookie;
import lombok.RequiredArgsConstructor;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.WebUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * WebSocket 鉴权，分两步：
 * 1. 握手（普通 HTTP 请求，浏览器会自动带 Cookie）：把用户端会话 ID 存进 WebSocket 会话属性；
 * 2. STOMP CONNECT 帧：用这个会话 ID 到 Redis 校验，Principal 名为用户 ID。
 */
@Component
@RequiredArgsConstructor
public class StompAuthInterceptor implements ChannelInterceptor, HandshakeInterceptor {

    private static final String SESSION_ATTR = "sessionId";

    private final SessionStore sessionStore;

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                                   Map<String, Object> attributes) {
        if (request instanceof ServletServerHttpRequest servlet) {
            Cookie cookie = WebUtils.getCookie(servlet.getServletRequest(), SessionStore.USER_COOKIE);
            if (cookie != null) {
                attributes.put(SESSION_ATTR, cookie.getValue());
            }
        }
        // 没带 Cookie 也放行握手，由 CONNECT 帧统一拒绝，前端能拿到明确的错误信息
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                               Exception exception) {
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor acc = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (acc == null) {
            return message;
        }
        if (StompCommand.CONNECT.equals(acc.getCommand())) {
            Map<String, Object> attrs = acc.getSessionAttributes();
            String sessionId = attrs == null ? null : (String) attrs.get(SESSION_ATTR);
            Long id = sessionStore.resolve(TokenType.USER, sessionId);
            if (id == null) {
                throw new IllegalArgumentException("未登录或登录已失效");
            }
            LoginUser user = new LoginUser(id, TokenType.USER, sessionId, Set.of());
            acc.setUser(new UsernamePasswordAuthenticationToken(user, null,
                    List.of(new SimpleGrantedAuthority("ROLE_USER"))) {
                @Override
                public String getName() {
                    return String.valueOf(user.id());
                }
            });
        } else if (acc.getUser() == null && acc.getCommand() != null
                && acc.getCommand() != StompCommand.DISCONNECT) {
            throw new IllegalArgumentException("未登录");
        }
        return message;
    }
}
