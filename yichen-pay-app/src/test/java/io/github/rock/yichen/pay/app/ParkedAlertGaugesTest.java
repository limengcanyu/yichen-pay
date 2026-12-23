package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.rock.yichen.pay.app.billing.ChargeUnknownResolveJob;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 悬置告警的前置开关指标（ADR 0114）。
 *
 * <p>两个 parked Gauge 注册在常驻 job bean 上，关掉开关只停调度、Gauge 会停在上一轮的值；
 * 告警规则因此必须同时看到「现在还在不在跑」。这两个指标就是那个开关，值必须严格跟着配置走——
 * 报错了会让告警在该响的时候沉默、在该沉默的时候常亮。
 *
 * <p>依赖用 {@code null} 传入：构造只赋值与注册指标，不触碰仓储与用例，所以这是纯单元测试。
 */
class ParkedAlertGaugesTest {

    private static double value(SimpleMeterRegistry registry, String name) {
        return registry.get(name).gauge().value();
    }

    @Test
    @DisplayName("普通支付回查开关为 true 时 enabled 指标为 1")
    void paymentRecoverEnabledReportsOn() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new PaymentRecoverJob(null, null, registry, Clock.systemUTC(), 24, 7, 20, true);

        assertEquals(1.0, value(registry, "yichen.payments.recover.enabled"));
        // 初始状态下没有悬置单，parked 为 0：告警条件不成立
        assertEquals(0.0, value(registry, "yichen.payments.recover.parked"));
    }

    @Test
    @DisplayName("普通支付回查开关为 false 时 enabled 指标为 0，悬置告警会沉默")
    void paymentRecoverEnabledReportsOff() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new PaymentRecoverJob(null, null, registry, Clock.systemUTC(), 24, 7, 20, false);

        assertEquals(0.0, value(registry, "yichen.payments.recover.enabled"));
    }

    @Test
    @DisplayName("扣款收口按计费调度开关报，为 true 时 enabled 指标为 1")
    void chargeUnknownEnabledReportsOn() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new ChargeUnknownResolveJob(null, null, registry, Clock.systemUTC(), 600, 86400, 20, true);

        assertEquals(1.0, value(registry, "yichen.billing.charge.unknown.enabled"));
        assertEquals(0.0, value(registry, "yichen.billing.charge.unknown.parked"));
    }

    @Test
    @DisplayName("扣款收口开关为 false 时 enabled 指标为 0")
    void chargeUnknownEnabledReportsOff() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new ChargeUnknownResolveJob(null, null, registry, Clock.systemUTC(), 600, 86400, 20, false);

        assertEquals(0.0, value(registry, "yichen.billing.charge.unknown.enabled"));
    }
}
