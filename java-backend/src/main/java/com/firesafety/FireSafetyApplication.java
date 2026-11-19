package com.firesafety;

import org.mybatis.spring.annotation.MapperScan;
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

    public static void main(String[] args) {
        WebServerApplicationContext context = (WebServerApplicationContext)
                SpringApplication.run(FireSafetyApplication.class, args);
        int port = context.getWebServer().getPort();
        String baseUrl = "http://localhost:" + port;
        System.out.println("==========================================");
        System.out.println("消防器材全生命周期管理系统启动成功！");
        System.out.println("系统访问地址: " + baseUrl);
        System.out.println("API文档地址: " + baseUrl + "/swagger-ui/index.html");
        System.out.println("==========================================");
    }
}
