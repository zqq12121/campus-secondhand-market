package com.campustrade.module.user;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.campustrade.common.BizException;
import com.campustrade.common.Consts.NotifyType;
import com.campustrade.common.ErrorCode;
import com.campustrade.module.goods.entity.Goods;
import com.campustrade.module.notification.NotificationService;
import com.campustrade.module.user.entity.User;
import com.campustrade.module.user.entity.UserFollow;
import com.campustrade.module.user.mapper.UserFollowMapper;
import com.campustrade.support.MpTestSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 关注卖家：不能关注自己、重复关注幂等、上新对每个粉丝只通知一次、发送失败可重试 */
@ExtendWith(MockitoExtension.class)
class FollowServiceTest {

    @Mock
    private UserFollowMapper followMapper;
    @Mock
    private UserService userService;
    @Mock
    private NotificationService notificationService;
    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> ops;
    @InjectMocks
    private FollowService service;

    @BeforeAll
    static void initTables() {
        MpTestSupport.initTables(UserFollow.class);
    }

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(ops);
    }

    @Test
    void cannotFollowSelf() {
        assertThatThrownBy(() -> service.follow(1L, 1L)).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST);
    }

    @Test
    void duplicateFollowIsIdempotent() {
        doThrow(new DuplicateKeyException("uk_pair")).when(followMapper).insert(any(UserFollow.class));
        assertThatCode(() -> service.follow(1L, 2L)).doesNotThrowAnyException();
    }

    private static Goods goods() {
        Goods g = new Goods();
        g.setId(301L);
        g.setSellerId(2048L);
        g.setTitle("显示器");
        g.setPrice(new BigDecimal("300.00"));
        return g;
    }

    private static UserFollow fan(long userId) {
        UserFollow f = new UserFollow();
        f.setUserId(userId);
        f.setFolloweeId(2048L);
        return f;
    }

    @Test
    void newGoodsNotifiesFans() {
        givenFans(1L, 2L);
        when(ops.setIfAbsent(anyString(), eq("1"), any(Duration.class))).thenReturn(true);
        assertThat(service.notifyFollowers(goods())).isEqualTo(2);
        verify(notificationService).send(eq(2L), eq(NotifyType.FOLLOW), anyString(), anyString(), any(), eq(301L));
    }

    @Test
    void reShelfDoesNotNotifyAgain() {
        givenFans(1L, 2L);
        when(ops.setIfAbsent(anyString(), eq("1"), any(Duration.class))).thenReturn(false);
        assertThat(service.notifyFollowers(goods())).isZero();
        verify(notificationService, never()).send(anyLong(), anyInt(), anyString(), anyString(), any(), any());
    }

    /** 粉丝 1 已收到、粉丝 2 发送失败：只撤掉粉丝 2 的去重键，重试时只补发粉丝 2 */
    @Test
    void sendFailureReleasesOnlyThatFansKey() {
        givenFans(1L, 2L);
        when(ops.setIfAbsent(anyString(), eq("1"), any(Duration.class))).thenReturn(true);
        // lenient：给粉丝 1 的发送走默认的空实现，严格模式下会被误判为参数不匹配
        lenient().doThrow(new IllegalStateException("db down")).when(notificationService)
                .send(eq(2L), anyInt(), anyString(), anyString(), any(), any());

        assertThatThrownBy(() -> service.notifyFollowers(goods())).isInstanceOf(IllegalStateException.class);
        verify(redis).delete("follow:notify:301:2");
        verify(redis, never()).delete("follow:notify:301:1");
    }

    @SuppressWarnings("unchecked")
    private void givenFans(long... ids) {
        when(followMapper.selectList(any(Wrapper.class)))
                .thenReturn(Arrays.stream(ids).mapToObj(FollowServiceTest::fan).toList());
        User seller = new User();
        seller.setNickname("数码小陈");
        when(userService.require(2048L)).thenReturn(seller);
    }
}
