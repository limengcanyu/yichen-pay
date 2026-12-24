package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.billing.ChargeNotRetryableException;
import io.github.rock.yichen.pay.app.billing.InvoiceNotPayableException;
import io.github.rock.yichen.pay.app.billing.InvoiceVoidRejectedException;
import io.github.rock.yichen.pay.app.billing.PlanChangeRejectedException;
import io.github.rock.yichen.pay.app.billing.PlanDuplicateException;
import io.github.rock.yichen.pay.app.billing.PlanNotUsableException;
import io.github.rock.yichen.pay.app.billing.PlanPriceMigrationRejectedException;
import io.github.rock.yichen.pay.app.billing.PlanRepriceRejectedException;
import io.github.rock.yichen.pay.app.console.LedgerLockTimeoutException;
import io.github.rock.yichen.pay.app.payment.PaymentCloseRejectedException;
import io.github.rock.yichen.pay.app.security.LoginAttemptsExceededException;
import io.github.rock.yichen.pay.app.security.RequestBodyLimitFilter;
import io.github.rock.yichen.pay.app.settlement.SettlementRejectedException;
import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.ChannelException;
import java.util.Map;
import java.util.NoSuchElementException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<Map<String, String>> notFound(NoSuchElementException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler(OptimisticLockConflictException.class)
    public ResponseEntity<Map<String, String>> conflict(OptimisticLockConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler(InvoiceNotPayableException.class)
    public ResponseEntity<Map<String, String>> invoiceNotPayable(InvoiceNotPayableException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler(InvoiceVoidRejectedException.class)
    public ResponseEntity<Map<String, String>> invoiceVoidRejected(InvoiceVoidRejectedException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler({
        PlanDuplicateException.class,
        PlanNotUsableException.class,
        PlanRepriceRejectedException.class,
        PlanPriceMigrationRejectedException.class,
        PlanChangeRejectedException.class
    })
    public ResponseEntity<Map<String, String>> planConflict(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler(SettlementRejectedException.class)
    public ResponseEntity<Map<String, String>> settlementRejected(SettlementRejectedException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler(PaymentCloseRejectedException.class)
    public ResponseEntity<Map<String, String>> paymentCloseRejected(PaymentCloseRejectedException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler(ChargeNotRetryableException.class)
    public ResponseEntity<Map<String, String>> chargeNotRetryable(ChargeNotRetryableException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateTransitionException.class})
    public ResponseEntity<Map<String, String>> badRequest(RuntimeException ex) {
        return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
    }

    /**
     * 渠道异常只对外返回通用提示，避免把渠道响应原文（可能包含内部错误结构、请求标识
     * 或持卡人信息）回显给调用方；细节保留在服务端日志中便于排查。
     */
    @ExceptionHandler(ChannelException.class)
    public ResponseEntity<Map<String, String>> channelError(ChannelException ex) {
        log.warn("支付渠道调用失败: retryable={}, reason={}", ex.retryable(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("message", "支付渠道暂时不可用，请稍后重试"));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Map<String, String>> authenticationFailed(AuthenticationException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "用户名或密码错误"));
    }

    @ExceptionHandler(LoginAttemptsExceededException.class)
    public ResponseEntity<Map<String, String>> loginAttemptsExceeded(LoginAttemptsExceededException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(ex.retryAfterSeconds()))
                .body(Map.of("message", ex.getMessage()));
    }

    /**
     * 等锁超时（ADR 0134）：409 而不是 503——只有这一张单被占着，控制台其余功能都正常，
     * 「与另一个操作冲突」才是事实。不自动重试：重试会把「人点了一次」变成人看不见的补偿动作。
     */
    @ExceptionHandler(LedgerLockTimeoutException.class)
    public ResponseEntity<Map<String, String>> ledgerLockTimeout(LedgerLockTimeoutException ex) {
        log.warn("人工账本动作等锁超时: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> unreadableBody(HttpMessageNotReadableException ex) {
        if (RequestBodyLimitFilter.causedByPayloadTooLarge(ex)) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(Map.of("message", "请求体超过允许大小"));
        }
        return ResponseEntity.badRequest().body(Map.of("message", "请求体格式错误"));
    }
}
