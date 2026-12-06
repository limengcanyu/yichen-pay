package io.github.rock.yichen.pay.app.console;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 控制台前端使用 History 路由，刷新或直接访问深层链接时回退到 index.html。
 * 仅覆盖控制台页面路径，不影响 /api 与 Actuator。
 */
@Controller
public class ConsoleSpaController {

    @GetMapping({
            "/",
            "/login",
            "/payments",
            "/payments/{id}",
            "/refunds",
            "/merchants",
            "/users",
            "/reconciliation",
            "/reconciliation/{batchId}"
    })
    public String index() {
        return "forward:/index.html";
    }
}
