package com.firesafety;

import org.mybatis.spring.annotation.MapperScan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * 消防器材全生命周期管理系统 - 主启动类
 *
 * @author System
 * @version 1.0.0
 */
@SpringBootApplication
@MapperScan("com.firesafety.mapper")
@ComponentScan(basePackages = "com.firesafety")
@EnableTransactionManagement
public class FireSafetyApplication {

    private static final Logger log = LoggerFactory.getLogger(FireSafetyApplication.class);

    public static void main(String[] args) {
        WebServerApplicationContext context = (WebServerApplicationContext)
                SpringApplication.run(FireSafetyApplication.class, args);
        int port = context.getWebServer().getPort();
        String baseUrl = "http://localhost:" + port;
        log.info("==========================================");
        log.info("消防器材全生命周期管理系统启动成功");
        log.info("系统访问地址: {}", baseUrl);
        log.info("API 文档地址: {}/swagger-ui/index.html", baseUrl);
        log.info("==========================================");
    }
}
