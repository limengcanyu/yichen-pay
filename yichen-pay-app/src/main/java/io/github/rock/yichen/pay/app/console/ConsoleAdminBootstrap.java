package io.github.rock.yichen.pay.app.console;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** 启动时按环境变量初始化平台管理员，避免把口令写进迁移脚本。 */
@Component
public class ConsoleAdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ConsoleAdminBootstrap.class);

    private final ConsoleProperties properties;
    private final ConsoleUserRepository repository;
    private final PasswordEncoder passwordEncoder;

    public ConsoleAdminBootstrap(ConsoleProperties properties,
                                 ConsoleUserRepository repository,
                                 PasswordEncoder passwordEncoder) {
        this.properties = properties;
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        String username = properties.getAdmin().getUsername();
        String password = properties.getAdmin().getPassword();
        if (!StringUtils.hasText(password)) {
            log.info("未配置控制台管理员密码（YICHEN_ADMIN_PASSWORD），跳过管理员初始化");
            return;
        }
        boolean created = repository.insertIfAbsent(new ConsoleUser(
                "USR-ADMIN", username, passwordEncoder.encode(password),
                ConsoleUser.PLATFORM_ADMIN, null, true));
        if (created) {
            log.info("已初始化控制台平台管理员: {}", username);
        } else {
            log.info("控制台平台管理员已存在，跳过初始化: {}", username);
        }
    }
}
