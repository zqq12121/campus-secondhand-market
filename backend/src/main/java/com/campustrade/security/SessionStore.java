package com.campustrade.security;

import com.campustrade.config.AppProperties;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;

/**
 * 登录会话（Redis）+ HttpOnly Cookie。
 * <p>
 * Redis 键约定（ai-service 也按这个读，改动要同步 ai-service/app/session.py）：
 * <ul>
 *   <li>{@code session:user:{sid}} / {@code session:admin:{sid}} → 用户 / 管理员 ID，TTL = 会话有效期</li>
 *   <li>{@code session:index:user:{id}} / {@code session:index:admin:{id}} → 该账号的所有 sid（Set），用于改密码、封禁时全部踢下线</li>
 * </ul>
 * Cookie 里只放随机 sid，不含任何用户信息；HttpOnly 让页面脚本读不到，SameSite=Lax 让跨站请求不带上它（防 CSRF）。
 */
@Component
@RequiredArgsConstructor
public class SessionStore {

    public static final String USER_COOKIE = "CT_SESSION";
    public static final String ADMIN_COOKIE = "CT_ADMIN_SESSION";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final StringRedisTemplate redis;
    private final AppProperties props;

    /** 新建会话并把 Cookie 写到当前响应，返回有效期（秒） */
    public long login(TokenType type, long id) {
        String sid = newSessionId();
        Duration ttl = ttl(type);
        redis.opsForValue().set(key(type, sid), String.valueOf(id), ttl);
        String index = indexKey(type, id);
        redis.opsForSet().add(index, sid);
        // 索引跟着最新一次登录续期，保证不早于其中任何一个会话过期
        redis.expire(index, ttl);
        writeCookie(type, sid, ttl);
        return ttl.toSeconds();
    }

    /** 按 sid 查登录主体 ID；不存在或已过期返回 null */
    public Long resolve(TokenType type, String sid) {
        if (sid == null || sid.isBlank()) {
            return null;
        }
        String v = redis.opsForValue().get(key(type, sid));
        return v == null ? null : Long.parseLong(v);
    }

    /** 退出登录：删除当前会话并清掉浏览器里的 Cookie */
    public void logout(LoginUser user) {
        redis.delete(key(user.type(), user.sessionId()));
        redis.opsForSet().remove(indexKey(user.type(), user.id()), user.sessionId());
        writeCookie(user.type(), "", Duration.ZERO);
    }

    /** 改密码 / 封禁 / 停用：该账号所有设备上的会话全部失效 */
    public void invalidateAll(TokenType type, long id) {
        String index = indexKey(type, id);
        Set<String> sids = redis.opsForSet().members(index);
        List<String> keys = new ArrayList<>();
        keys.add(index);
        if (sids != null) {
            sids.forEach(sid -> keys.add(key(type, sid)));
        }
        redis.delete(keys);
    }

    public static String cookieName(TokenType type) {
        return type == TokenType.USER ? USER_COOKIE : ADMIN_COOKIE;
    }

    private void writeCookie(TokenType type, String value, Duration maxAge) {
        HttpServletResponse resp = ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes())
                .getResponse();
        if (resp == null) {
            return;
        }
        ResponseCookie cookie = ResponseCookie.from(cookieName(type), value)
                .httpOnly(true)
                .secure(props.session().cookieSecure())
                .sameSite("Lax")
                // 后台 Cookie 只发给后台接口，用户端 Cookie 还要发给 /ws 和 /api/v1/ai
                .path(type == TokenType.ADMIN ? "/api/admin" : "/")
                .maxAge(maxAge)
                .build();
        resp.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private Duration ttl(TokenType type) {
        AppProperties.Session s = props.session();
        return Duration.ofSeconds(type == TokenType.USER ? s.userTtlSeconds() : s.adminTtlSeconds());
    }

    /** 32 字节随机数，Base64URL 编码后 43 位 */
    private static String newSessionId() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String key(TokenType type, String sid) {
        return "session:" + type.name().toLowerCase() + ":" + sid;
    }

    private static String indexKey(TokenType type, long id) {
        return "session:index:" + type.name().toLowerCase() + ":" + id;
    }
}
