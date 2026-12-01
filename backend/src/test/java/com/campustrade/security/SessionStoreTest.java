package com.campustrade.security;

import com.campustrade.config.AppProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 会话的 Redis 键格式与 Cookie 属性（ai-service 依赖这里的键格式） */
@ExtendWith(MockitoExtension.class)
class SessionStoreTest {

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> ops;
    @Mock
    private SetOperations<String, String> sets;

    private SessionStore store;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties(new AppProperties.Session(604800, 43200, true),
                null, null, null, null, null);
        store = new SessionStore(redis, props);
        lenient().when(redis.opsForValue()).thenReturn(ops);
        lenient().when(redis.opsForSet()).thenReturn(sets);
        response = new MockHttpServletResponse();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest(), response));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void loginStoresSessionAndWritesHttpOnlyCookie() {
        long expiresIn = store.login(TokenType.USER, 42L);

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(ops).set(key.capture(), eq("42"), eq(Duration.ofDays(7)));
        String sid = key.getValue().substring("session:user:".length());
        assertThat(key.getValue()).startsWith("session:user:");
        assertThat(sid).hasSize(43);
        verify(sets).add("session:index:user:42", sid);
        assertThat(expiresIn).isEqualTo(604800);

        String cookie = response.getHeader("Set-Cookie");
        assertThat(cookie).startsWith("CT_SESSION=" + sid)
                .contains("Path=/;", "HttpOnly", "Secure", "SameSite=Lax", "Max-Age=604800");
    }

    @Test
    void adminCookieOnlyGoesToAdminApi() {
        store.login(TokenType.ADMIN, 1L);
        assertThat(response.getHeader("Set-Cookie")).startsWith("CT_ADMIN_SESSION=").contains("Path=/api/admin");
    }

    @Test
    void resolveReturnsIdOrNull() {
        when(ops.get("session:user:abc")).thenReturn("42");
        assertThat(store.resolve(TokenType.USER, "abc")).isEqualTo(42L);
        assertThat(store.resolve(TokenType.USER, "missing")).isNull();
        assertThat(store.resolve(TokenType.USER, null)).isNull();
    }

    @Test
    void logoutDeletesSessionAndClearsCookie() {
        store.logout(new LoginUser(42L, TokenType.USER, "abc", Set.of()));
        verify(redis).delete("session:user:abc");
        verify(sets).remove("session:index:user:42", "abc");
        assertThat(response.getHeader("Set-Cookie")).startsWith("CT_SESSION=;").contains("Max-Age=0");
    }

    @Test
    void invalidateAllDeletesEverySessionOfAccount() {
        when(sets.members("session:index:user:42")).thenReturn(Set.of("a"));
        store.invalidateAll(TokenType.USER, 42L);
        verify(redis).delete(List.of("session:index:user:42", "session:user:a"));
    }

    @Test
    void invalidateAllWithoutSessionsOnlyDeletesIndex() {
        when(sets.members(anyString())).thenReturn(null);
        store.invalidateAll(TokenType.ADMIN, 7L);
        verify(redis).delete(List.of("session:index:admin:7"));
    }
}
