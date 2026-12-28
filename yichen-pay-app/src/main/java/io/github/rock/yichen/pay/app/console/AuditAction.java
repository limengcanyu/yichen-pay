package io.github.rock.yichen.pay.app.console;

/**
 * 控制台审计动作（ADR 0171）。
 *
 * <p>这里是动作名的唯一来源：控制器调用 {@link ConsoleAuditRecorder#record} 时传枚举，写库时取
 * {@link #name()}。拼错在编译期红，不再只靠 {@code check_audit_actions.py} 事后比对。
 *
 * <p>动作名同时出现在三处，均由脚本核对：本枚举（后端）、{@code format.ts} 的动作标签表（前端）、
 * {@code docs/openapi.yaml} 的 {@code action} 字段（契约）。
 */
public enum AuditAction {

    /** 平台管理员为某商户签发新的 API Key。 */
    API_KEY_ISSUE,
    /** 吊销某个 API Key，吊销后该密钥立即失效。 */
    API_KEY_REVOKE,
    /** 轮换某个 API Key：旧密钥失效、新密钥返回一次。 */
    API_KEY_ROTATE,
    /** 手动回查一张悬置的扣款支付单，确认渠道侧最终结果。 */
    CHARGE_RECOVER,
    /** 对失败的扣款尝试手动重扣。 */
    CHARGE_RETRY,
    /** 控制台登录成功（ADR 0195）：账号被借用时这是唯一的线索。 */
    CONSOLE_LOGIN,
    /** 控制台主动登出（ADR 0195）：与自然过期区分开。 */
    CONSOLE_LOGOUT,
    /** 新建一个控制台用户（ADR 0195）：账号生命周期最敏感的入口。 */
    CONSOLE_USER_CREATE,
    /** 手动为订阅出账。 */
    INVOICE_ISSUE,
    /** 作废一张账单，需填写原因。 */
    INVOICE_VOID,
    /** 补记一笔线下已了结的人工凭证。 */
    MANUAL_ENTRY_POST,
    /** 红冲一笔人工补账凭证。 */
    MANUAL_ENTRY_REVERSE,
    /** 对支付单或退款单打人工结论标记（按单据类型分叉资源）。 */
    MANUAL_REVIEW_MARK,
    /** 撤销此前打的人工结论标记（资源运行期取自被撤销的记录）。 */
    MANUAL_REVIEW_REVOKE,
    /** 新建一个商户（ADR 0195）：此后该商户的一切流水都挂在它名下。 */
    MERCHANT_CREATE,
    /** 修改某商户的每分钟请求配额。 */
    MERCHANT_QUOTA_UPDATE,
    /** 停用或恢复某商户，停用后开放 API 立即拒绝。 */
    MERCHANT_STATUS_UPDATE,
    /** 手动关闭一张未支付的支付单。 */
    PAYMENT_CLOSE,
    /** 为订阅绑定支付方式，绑定即替换旧方式。 */
    PAYMENT_METHOD_BIND,
    /** 手动重放一张结果未知的支付单以确认结果。 */
    PAYMENT_RECOVER,
    /** 归档一个套餐，归档后不能再建新订阅。 */
    PLAN_ARCHIVE,
    /** 新建一个套餐，同时写入 v1 价目。 */
    PLAN_CREATE,
    /** 把存量订阅迁移到新价目。 */
    PLAN_PRICE_MIGRATE,
    /** 为套餐新增价目版本，退役旧版并同步套餐投影。 */
    PLAN_REPRICE,
    /** 对某个业务日重跑对账批次，旧批次被替换。 */
    RECON_BATCH_RERUN,
    /** 手动触发某业务日的对账批次。 */
    RECON_BATCH_TRIGGER,
    /** 导入渠道流水账单，重复导入幂等跳过。 */
    RECON_STATEMENT_IMPORT,
    /** 处置一张对账差异工单，工单转为已解决。 */
    RECON_TICKET_RESOLVE,
    /** 手动重放一张卡住的退款单。 */
    REFUND_REPLAY,
    /** 确认结算批次，进入可出账状态。 */
    SETTLEMENT_CONFIRM,
    /** 为某商户生成结算批次。 */
    SETTLEMENT_GENERATE,
    /** 生成某商户某月的月度对账单。 */
    SETTLEMENT_MONTH_STATEMENT,
    /** 批量生成月度对账单并打包下载。 */
    SETTLEMENT_MONTH_STATEMENT_BATCH,
    /** 导出月度对账单。 */
    SETTLEMENT_MONTH_STATEMENT_EXPORT,
    /** 红冲一张已出账的结算单。 */
    SETTLEMENT_REVERSE,
    /** 结算批次出账，资金正式结转。 */
    SETTLEMENT_SETTLE,
    /** 导出结算对账快照。 */
    SETTLEMENT_STATEMENT,
    /** 作废一张结算单。 */
    SETTLEMENT_VOID,
    /** 结束订阅试用，转为正常计费。 */
    SUBSCRIPTION_ACTIVATE,
    /** 取消订阅：正常订阅登记到期取消，试用与逾期立即取消。 */
    SUBSCRIPTION_CANCEL,
    /** 暂停订阅，暂停期间不出账不扣款。 */
    SUBSCRIPTION_PAUSE,
    /** 套餐变更。 */
    SUBSCRIPTION_PLAN_CHANGE,
    /** 撤销尚未生效的套餐变更。 */
    SUBSCRIPTION_PLAN_CHANGE_CANCEL,
    /** 恢复被暂停的订阅。 */
    SUBSCRIPTION_RESUME,
    /** 更新商户的 Webhook 端点与开关。 */
    WEBHOOK_CONFIG_UPDATE,
    /** 重投一条进入死信的 Webhook 事件。 */
    WEBHOOK_DELIVERY_RETRY
}
