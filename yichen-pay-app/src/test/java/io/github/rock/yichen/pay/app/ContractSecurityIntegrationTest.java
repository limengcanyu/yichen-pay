package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * ADR 0190：契约里每个非控制台操作声明的鉴权，必须与不带任何凭据时的真实行为一致。
 *
 * <p>脚本 {@code scripts/check_contract_security.py} 比的是「契约 ↔ 代码里的保护前缀清单」，
 * 这一层比的是「清单 ↔ 真实请求」：某个前缀被从 {@code ApiKeyFilter.PROTECTED_PREFIXES} 删掉而契约
 * 也跟着改错，脚本会绿、这里会红。
 *
 * <p>判定不看具体状态码，只看「是不是被 {@code ApiKeyFilter} 拦下的」——公开端点
 * （{@code /api/notifications/**}）在缺凭据时会进入适配器，验签失败同样可能是 401，
 * 用状态码判定会把两种 401 混成一种。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.security.api-key=test-secret",
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000"
        })
class ContractSecurityIntegrationTest extends AbstractPostgresIntegrationTest {

    /** 被 ApiKeyFilter 拦下时的响应体；公开端点的任何响应都不该是这一句。 */
    private static final String FILTER_BODY = "API Key 缺失或无效";

    /** 契约里声明 ApiKeyAuth 的全部非控制台操作（31 个）。 */
    private static final List<Operation> PROTECTED = List.of(
            new Operation(HttpMethod.POST, "/api/payments"),
            new Operation(HttpMethod.GET, "/api/payments/PO-1"),
            new Operation(HttpMethod.POST, "/api/payments/PO-1/refunds"),
            new Operation(HttpMethod.POST, "/api/payments/PO-1/close"),
            new Operation(HttpMethod.POST, "/api/reconciliation/batches"),
            new Operation(HttpMethod.GET, "/api/reconciliation/batches/B-1"),
            new Operation(HttpMethod.POST, "/api/reconciliation/batches/B-1/rerun"),
            new Operation(HttpMethod.POST, "/api/reconciliation/tickets/T-1/resolve"),
            new Operation(HttpMethod.POST, "/api/reconciliation/statements"),
            new Operation(HttpMethod.POST, "/api/dev/payments/PO-1/pay"),
            new Operation(HttpMethod.POST, "/api/invoices/INV-1/payments"),
            new Operation(HttpMethod.POST, "/api/subscriptions/SUB-1/payment-methods"),
            new Operation(HttpMethod.GET, "/api/subscriptions/SUB-1/payment-methods"),
            new Operation(HttpMethod.DELETE, "/api/payment-methods/PM-1"),
            new Operation(HttpMethod.POST, "/api/plans"),
            new Operation(HttpMethod.GET, "/api/plans"),
            new Operation(HttpMethod.GET, "/api/plans/PLAN-1"),
            new Operation(HttpMethod.POST, "/api/plans/PLAN-1/prices"),
            new Operation(HttpMethod.GET, "/api/plans/PLAN-1/prices"),
            new Operation(HttpMethod.POST, "/api/subscriptions/from-plan"),
            new Operation(HttpMethod.POST, "/api/subscriptions"),
            new Operation(HttpMethod.GET, "/api/subscriptions"),
            new Operation(HttpMethod.GET, "/api/subscriptions/SUB-1"),
            new Operation(HttpMethod.POST, "/api/subscriptions/SUB-1/plan"),
            new Operation(HttpMethod.GET, "/api/subscriptions/SUB-1/plan-quote"),
            new Operation(HttpMethod.DELETE, "/api/subscriptions/SUB-1/plan-change"),
            new Operation(HttpMethod.POST, "/api/subscriptions/SUB-1/activate"),
            new Operation(HttpMethod.POST, "/api/subscriptions/SUB-1/cancel"),
            new Operation(HttpMethod.POST, "/api/subscriptions/SUB-1/invoices"),
            new Operation(HttpMethod.GET, "/api/subscriptions/SUB-1/invoices"),
            new Operation(HttpMethod.GET, "/api/invoices/INV-1"));

    /** 契约里显式空声明的非控制台操作。 */
    private static final List<Operation> PUBLIC = List.of(new Operation(HttpMethod.POST, "/api/notifications/fake"));

    @Autowired
    private TestRestTemplate rest;

    @Test
    @DisplayName("契约声明 ApiKeyAuth 的 31 个操作，不带凭据一律被过滤器拦下")
    void protectedOperationsRejectMissingKey() {
        for (Operation op : PROTECTED) {
            ResponseEntity<String> response = call(op);
            assertTrue(isFiltered(response), () -> "契约声明 %s %s 需要 ApiKeyAuth，不带凭据却被放行（status=%d, body=%s）"
                    .formatted(op.method, op.path, response.getStatusCode().value(), response.getBody()));
        }
    }

    @Test
    @DisplayName("契约显式空声明的公开操作，不带凭据不会被 API Key 过滤器拦下")
    void publicOperationsBypassApiKeyFilter() {
        for (Operation op : PUBLIC) {
            ResponseEntity<String> response = call(op);
            assertFalse(
                    isFiltered(response), () -> "契约声明 %s %s 是公开端点，不带凭据却被 API Key 过滤器拦下".formatted(op.method, op.path));
        }
    }

    private ResponseEntity<String> call(Operation op) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<String> entity = new HttpEntity<>("{}", headers);
        return rest.exchange(op.path, op.method, entity, String.class);
    }

    private static boolean isFiltered(ResponseEntity<String> response) {
        return response.getStatusCode().value() == 401
                && response.getBody() != null
                && response.getBody().contains(FILTER_BODY);
    }

    private record Operation(HttpMethod method, String path) {}
}
