package io.github.rock.yichen.pay.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class YichenPayApplication {

    public static void main(String[] args) {
        SpringApplication.run(YichenPayApplication.class, args);
    }
}
