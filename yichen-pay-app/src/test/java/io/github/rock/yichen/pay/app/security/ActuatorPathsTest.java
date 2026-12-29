package io.github.rock.yichen.pay.app.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Actuator 路径派生（ADR 0199）：规范化、路径段匹配、SPA 前缀。
 */
class ActuatorPathsTest {

    @Test
    @DisplayName("默认值与各种写法都规范化成同一形态")
    void normalizesBasePath() {
        assertEquals("/actuator", new ActuatorPaths("/actuator").base());
        assertEquals("/actuator", new ActuatorPaths(null).base());
        assertEquals("/actuator", new ActuatorPaths("  ").base());
        assertEquals("/actuator", new ActuatorPaths("/").base());
        assertEquals("/manage", new ActuatorPaths("manage").base());
        assertEquals("/manage", new ActuatorPaths(" manage/ ").base());
        assertEquals("/ops/manage", new ActuatorPaths("/ops/manage/").base());
    }

    @Test
    @DisplayName("health 路径由 base 派生，不写死 /actuator")
    void derivesHealthPath() {
        assertEquals("/actuator/health", new ActuatorPaths("/actuator").health());
        assertEquals("/manage/health", new ActuatorPaths("/manage").health());
        assertEquals("/ops/manage/health", new ActuatorPaths("/ops/manage").health());
    }

    @Test
    @DisplayName("isHealth 按路径段匹配：healthcheck 不算健康检查")
    void matchesHealthBySegment() {
        ActuatorPaths paths = new ActuatorPaths("/manage");

        assertTrue(paths.isHealth("/manage/health"));
        assertTrue(paths.isHealth("/manage/health/liveness"));
        assertFalse(paths.isHealth("/manage/healthcheck"));
        assertFalse(paths.isHealth("/actuator/health"));
        assertFalse(paths.isHealth(null));
    }

    @Test
    @DisplayName("matches 只认 base 本身与其之下")
    void matchesOnlyUnderBase() {
        ActuatorPaths paths = new ActuatorPaths("/manage");

        assertTrue(paths.matches("/manage"));
        assertTrue(paths.matches("/manage/prometheus"));
        assertFalse(paths.matches("/manage-archive"));
        assertFalse(paths.matches("/actuator/prometheus"));
        assertFalse(paths.matches("/managex"));
    }

    @Test
    @DisplayName("SPA 前缀去掉前导斜杠并补尾斜杠")
    void derivesSpaPrefix() {
        assertEquals("actuator/", new ActuatorPaths("/actuator").spaPrefix());
        assertEquals("manage/", new ActuatorPaths("/manage").spaPrefix());
        assertEquals("ops/manage/", new ActuatorPaths("/ops/manage").spaPrefix());
    }
}
