package io.github.rock.yichen.pay.app.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 路径剥离的边界（ADR 0202）：context-path 空、带尾斜杠、多段、请求本身异常时都要给出确定结果。
 * 这些分支在真实容器里很难逐个构造，但每一个错了都会让四个过滤器判错方向。
 */
class RequestPathsTest {

    @Test
    @DisplayName("context-path 为空时原样返回（今天所有部署都是这个形态）")
    void emptyContextPath() {
        assertEquals("/api/payments/PO-1", RequestPaths.relative("/api/payments/PO-1", ""));
        assertEquals("/api/payments/PO-1", RequestPaths.relative("/api/payments/PO-1", null));
        assertEquals("/", RequestPaths.relative("/", ""));
    }

    @Test
    @DisplayName("挂前缀后剥掉 context-path，前缀本身不残留")
    void stripsContextPath() {
        assertEquals("/api/payments/PO-1", RequestPaths.relative("/pay/api/payments/PO-1", "/pay"));
        assertEquals("/actuator/prometheus", RequestPaths.relative("/pay/actuator/prometheus", "/pay"));
    }

    @Test
    @DisplayName("context-path 带尾斜杠、或写成根 `/` 都不影响结果")
    void toleratesOddContextPath() {
        assertEquals("/api/payments", RequestPaths.relative("/pay/api/payments", "/pay/"));
        assertEquals("/api/payments", RequestPaths.relative("/api/payments", "/"));
        assertEquals("/", RequestPaths.relative("/pay", "/pay"));
        assertEquals("/", RequestPaths.relative("/pay/", "/pay"));
    }

    @Test
    @DisplayName("重复斜杠与尾斜杠被规范化：前缀匹配按路径段，不能靠字面相等")
    void normalizesSlashes() {
        assertEquals("/api/payments", RequestPaths.relative("/pay//api/payments/", "/pay"));
        assertEquals("/api/payments", RequestPaths.relative("/api//payments/", ""));
    }

    @Test
    @DisplayName("请求不带该前缀时不猜：原样规范化返回，让判据自然判不中")
    void keepsForeignPath() {
        assertEquals("/other/api/payments", RequestPaths.relative("/other/api/payments", "/pay"));
        // 前缀是「路径段」而不是「字符串前缀」：/payment 不能被当成 /pay 的前缀剥掉
        assertEquals("/payment/api", RequestPaths.relative("/payment/api", "/pay"));
    }

    @Test
    @DisplayName("null 与空串兜底成根路径，不抛异常")
    void neverNull() {
        assertEquals("/", RequestPaths.relative(null, null));
        assertEquals("/", RequestPaths.relative("", "/pay"));
    }
}
