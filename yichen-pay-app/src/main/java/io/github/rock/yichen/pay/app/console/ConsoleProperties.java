package io.github.rock.yichen.pay.app.console;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 控制台相关配置：默认商户归属与平台管理员引导账号。 */
@Component
@ConfigurationProperties(prefix = "yichen.console")
public class ConsoleProperties {

    /** 通过开放 API 创建的支付单默认归属商户。 */
    private String defaultMerchantId = "MRC-DEFAULT";

    private final Admin admin = new Admin();

    public String getDefaultMerchantId() {
        return defaultMerchantId;
    }

    public void setDefaultMerchantId(String defaultMerchantId) {
        this.defaultMerchantId = defaultMerchantId;
    }

    public Admin getAdmin() {
        return admin;
    }

    /** 平台管理员账号，密码为空时跳过初始化。 */
    public static class Admin {

        private String username = "admin";
        private String password = "";

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }
    }
}
