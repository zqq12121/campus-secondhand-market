package com.campustrade.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 生产启动自检：非 Secure Cookie、示例密码、模拟支付、关闭邮件、localhost 地址都要拦下 */
class ProductionGuardTest {

    private static AppProperties props(boolean cookieSecure, String adminPwd, String payMode,
                                       String gateway, boolean mail, String uploadBase) {
        return new AppProperties(new AppProperties.Session(1, 1, cookieSecure),
                new AppProperties.Mail(mail, "noreply@example.com"),
                new AppProperties.Upload("/app/uploads", uploadBase),
                new AppProperties.AdminInit("admin", adminPwd), null,
                new AppProperties.Pay(payMode, null, null, null, gateway, null, null));
    }

    @Test
    void validProductionConfigPasses() {
        List<String> p = ProductionGuard.check(props(true, "", "disabled", null, true,
                "https://trade.example.edu.cn/uploads"));
        assertThat(p).isEmpty();
    }

    @Test
    void unsafeConfigReportsEveryProblem() {
        List<String> p = ProductionGuard.check(props(false,
                "change-me", "mock", null, false, "http://localhost:8088/uploads"));
        assertThat(p).hasSize(5);
    }

    @Test
    void insecureCookieAndSandboxGatewayRejected() {
        List<String> p = ProductionGuard.check(props(false, "", "alipay",
                "https://openapi-sandbox.dl.alipaydev.com/gateway.do", true, "https://trade.example.edu.cn/uploads"));
        assertThat(p).hasSize(2);
    }
}
