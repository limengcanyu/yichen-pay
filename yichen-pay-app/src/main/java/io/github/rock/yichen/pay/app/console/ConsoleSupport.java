package io.github.rock.yichen.pay.app.console;

import java.time.Instant;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 控制台控制器共享的参数校验与租户范围辅助方法，保持无状态、纯函数。 */
final class ConsoleSupport {

    private ConsoleSupport() {}

    /** 平台管理员视为无租户限制；商户用户必须绑定商户，否则拒绝，避免误查全量。 */
    static String tenantScope(ConsoleUser user) {
        if (user.platformAdmin()) {
            return null;
        }
        if (user.merchantId() == null || user.merchantId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "账号未绑定商户");
        }
        return user.merchantId();
    }

    static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value;
    }

    /** 密钥过期时间可空；非空时必须晚于当前时间，避免签发即失效的密钥。 */
    static Instant requireFutureOrNull(Instant expiresAt, Instant now) {
        if (expiresAt != null && !expiresAt.isAfter(now)) {
            throw new IllegalArgumentException("过期时间必须晚于当前时间");
        }
        return expiresAt;
    }

    /**
     * 两端都给时必须 {@code from <= to}；只给一端允许（只限下限或只限上限）。
     *
     * <p>日期区间的语义统一在这里把关，趋势端点与列表端点共用，避免两处文案与行为分叉（ADR 0069）。
     */
    /** 趋势类端点一次最多返回 92 天（一个季度）：再长属于报表导出，不该在页面上画。 */
    static final int MAX_TREND_DAYS = 92;

    /** 趋势类端点不传 from 时的默认窗口：近 7 天。两个趋势页共用，避免默认窗口各说各话。 */
    static final int DEFAULT_TREND_DAYS = 7;

    static void requireOrderedDays(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "from 不能晚于 to");
        }
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    static int page(int page) {
        return Math.max(page, 0);
    }

    static int pageSize(int size) {
        return Math.min(Math.max(size, 1), 100);
    }
}
