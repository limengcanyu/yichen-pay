package io.github.rock.yichen.pay.app.billing;

/**
 * 存量订阅迁移到新价目（ADR 0047）。
 * <p>
 * 只改订阅的金额快照与来源价目，不动账期、不动已出账单、不按天折算；
 * 分批执行，重复调用幂等。
 */
public interface PlanPriceMigrationService {

    /**
     * 迁移请求。
     *
     * @param fromPriceId 来源价目，必须属于该套餐且已退役
     * @param toPriceId   目标价目，必须是该套餐当前在售价
     * @param limit       单批上限，null 取默认 200，最大 1000
     */
    record MigrateCommand(String fromPriceId, String toPriceId, Integer limit) {}

    /**
     * 迁移结果。
     *
     * @param migrated  本批成功迁移的订阅数
     * @param skipped   本批因并发冲突跳过的订阅数
     * @param remaining 迁移后仍满足条件的订阅数，为 0 表示该套餐已迁完
     */
    record MigrationResult(
            String migrationId,
            String planId,
            int fromVersion,
            int toVersion,
            int migrated,
            int skipped,
            long remaining) {}

    MigrationResult migrate(String planId, MigrateCommand command, String scopeMerchantId);
}
