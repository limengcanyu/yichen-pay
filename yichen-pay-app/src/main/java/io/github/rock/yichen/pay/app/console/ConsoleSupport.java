package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.support.QueryRanges;
import java.time.Instant;
import java.time.LocalDate;
import java.util.NoSuchElementException;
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

    /**
     * 密钥归属：管理员放行；商户只能动自己商户的密钥，越权与不存在同样 404（ADR 0193）。
     *
     * <p>范围只经 {@link #tenantScope} 取，不另写一份「管理员放行 + 商户比对」——那是同一语义的第二份实现，
     * 而且会让「账号未绑定商户」在两处得到 404 与 403 两种答案（ADR 0205）。</p>
     */
    static void requireOwnedApiKey(ConsoleUser user, String ownerMerchantId, String keyId) {
        String scope = tenantScope(user);
        if (scope != null && !scope.equals(ownerMerchantId)) {
            throw new NoSuchElementException("API Key 不存在: " + keyId);
        }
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
            // 与 QueryRanges 同一形态（ADR 0189）：IllegalArgumentException → 400 + message，
            // 而不是 ResponseStatusException 落到 /error 只回一句 "Bad Request"
            throw new IllegalArgumentException("from 不能晚于 to");
        }
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** 页码下限 0，无上界（契约 `page` 只有 `minimum: 0`）。 */
    static int page(int page) {
        return QueryRanges.requireRange("page", page, 0, QueryRanges.NO_UPPER_BOUND);
    }

    /** 每页条数 1..100，12 个分页端点共用这一个入口。 */
    static int pageSize(int size) {
        return QueryRanges.requireRange("size", size, 1, 100);
    }

    /**
     * 按商户写的控制台入口唯一的「商户存在性」判定（ADR 0193）。
     *
     * <p>
     * 之前同一条件有五种写法、三种结果：私有 helper 两份手抄、内联 {@code merchantExists} 五处、
     * {@code UPDATE} 影响 0 行两处，外加建套餐一处完全不判——分别是 404、400、404、500。
     * 这里收敛成一个出口：{@code NoSuchElementException} 已由 {@code ApiExceptionHandler}
     * 映射为 404 + message，不再各写各的。
     * <p>
     * 返回归一化（{@code trim}）后的 id，<b>调用方必须使用返回值</b>：判存在用 trim 后的、
     * 写库用没 trim 的，仍会外键违约落成 500。
     */
    static String requireMerchant(ConsoleAdminRepository admin, String merchantId) {
        String id = merchantId == null ? null : merchantId.trim();
        if (id == null || id.isEmpty() || !admin.merchantExists(id)) {
            throw new NoSuchElementException("商户不存在: " + (id == null ? merchantId : id));
        }
        return id;
    }
}
