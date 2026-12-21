package io.github.rock.yichen.pay.app.console;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 控制台运营统计（ADR 0068）：只读聚合，不写审计。
 *
 * <p>日界与日终对账共用 {@code yichen.reconciliation.zone}——口径不一致会让两个页面对同一笔支付
 * 给出不同日期，排查时先得解释差异。
 */
@RestController
@RequestMapping("/api/console/stats")
public class ConsoleStatsController {

    /** 一次最多 92 天（一个季度）：再长属于报表导出，不该在页面上画。 */
    static final int MAX_DAYS = 92;

    /** 不传 from 时的默认窗口长度：近 7 天。 */
    static final int DEFAULT_DAYS = 7;

    private final ConsoleQueryRepository queryRepository;
    private final ZoneId statsZone;

    public ConsoleStatsController(
            ConsoleQueryRepository queryRepository,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String reconciliationZone) {
        this.queryRepository = queryRepository;
        this.statsZone = ZoneId.of(reconciliationZone);
    }

    /**
     * 按业务日的支付与退款统计；空日补 0、区间连续。
     *
     * @param from 起始业务日，省略为 {@code to - 6}
     * @param to 结束业务日（含），省略为服务器时区的今天
     * @param merchantId 仅平台管理员可用，商户用户强制本商户（与其它控制台查询一致）
     */
    @GetMapping("/daily")
    public ConsoleViews.DailyStatsView dailyStats(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String merchantId) {
        LocalDate end = to != null ? to : LocalDate.now(statsZone);
        LocalDate start = from != null ? from : end.minusDays(DEFAULT_DAYS - 1L);
        if (start.isAfter(end)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "from 不能晚于 to");
        }
        if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_DAYS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "区间最多 " + MAX_DAYS + " 天");
        }

        String scope = ConsoleSupport.tenantScope(user);
        String merchantFilter = scope != null ? scope : ConsoleSupport.blankToNull(merchantId);

        // 空日补 0：连续两天零支付和完全没有这两天是两件事，横轴不能被有数据的天压扁
        Map<LocalDate, ConsoleViews.DailyStatRow> byDate = new LinkedHashMap<>();
        for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
            byDate.put(day, new ConsoleViews.DailyStatRow(day, 0, 0, 0, 0, 0));
        }
        for (ConsoleViews.DailyStatRow row : queryRepository.dailyStats(start, end, merchantFilter, statsZone)) {
            byDate.put(row.date(), row);
        }

        return new ConsoleViews.DailyStatsView(start, end, new ArrayList<>(byDate.values()));
    }
}
