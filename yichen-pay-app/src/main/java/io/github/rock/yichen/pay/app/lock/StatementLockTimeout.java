package io.github.rock.yichen.pay.app.lock;

import io.github.rock.yichen.pay.app.metrics.LockMetrics;
import java.sql.SQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 给当前事务的加锁语句设一个等待上限（ADR 0134 / 0135）。
 *
 * <p>PostgreSQL 的 {@code lock_timeout} 默认是 0，也就是无限等。占着这一行的可能是另一个请求、一个慢的
 * 定时任务，或同一个操作被重复点击——每一个都占着一个线程和一个数据库连接，攒起来能把连接池吃光。
 * 这里把「等多久」变成一个明确的数，超了就报冲突，而不是让调用方一直挂着。</p>
 *
 * <p>用 {@code SET LOCAL} 而不是 {@code SET}：连接池会复用连接，会话级参数会跟着连接回到池子里，
 * 让后面毫不相干的查询也莫名其妙多出一个上限。{@code SET LOCAL} 随事务提交或回滚一起回退。</p>
 *
 * <p>调用点必须已经处在事务里——没有事务时 PostgreSQL 只告警不生效，行为退回「无限等」，不会更糟。
 * 上限 {@code <=0} 表示不加，留给排障对照。</p>
 */
@Component
public class StatementLockTimeout {

    /** {@code lock_not_available}：等锁超过 {@code lock_timeout}。 */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    /** {@code deadlock_detected}：PostgreSQL 自己挑了一个牺牲者。 */
    private static final String DEADLOCK_DETECTED = "40P01";

    private final JdbcClient jdbc;
    private final LockMetrics metrics;

    public StatementLockTimeout(JdbcClient jdbc, LockMetrics metrics) {
        this.jdbc = jdbc;
        this.metrics = metrics;
    }

    /** 给本事务设上限；{@code <=0} 表示不加。 */
    public void apply(long timeoutMs) {
        if (timeoutMs <= 0) {
            return;
        }
        // 不能用占位符：SET 语句不接受绑定参数；值来自配置的 long，不存在注入面
        jdbc.sql("SET LOCAL lock_timeout = " + timeoutMs).update();
    }

    /**
     * 只把「等锁等超了 / 撞死锁」翻译成人能看懂的话并计数，其他数据访问异常原样返回（由调用方抛出）。
     *
     * <p>不能靠 {@code CannotAcquireLockException} 判断：Spring 的错误码表按 JDBC 的 {@code errorCode}
     * 匹配，而 PostgreSQL 行锁超时的 {@code errorCode} 是 0，实际抛出来的是
     * {@code UncategorizedSQLException}，只有 SQLState 说得清。死锁与超时归成同一句提示：
     * 对操作的人来说都是「这会儿有人在这张单上，稍后再试」。</p>
     */
    public RuntimeException translate(String targetNo, long timeoutMs, LockScope scope, DataAccessException ex) {
        if (!isLockConflict(ex)) {
            return ex;
        }
        // 只有真的等锁超了才计数：把「连接断了」也算进来，这个数就没法用来判断趋势（ADR 0136）
        metrics.timeout(scope);
        return new LockTimeoutException(targetNo, timeoutMs, ex);
    }

    private static boolean isLockConflict(Throwable ex) {
        for (Throwable cause = ex; cause != null && cause != cause.getCause(); cause = cause.getCause()) {
            if (cause instanceof SQLException sql
                    && (LOCK_NOT_AVAILABLE.equals(sql.getSQLState()) || DEADLOCK_DETECTED.equals(sql.getSQLState()))) {
                return true;
            }
        }
        return false;
    }
}
