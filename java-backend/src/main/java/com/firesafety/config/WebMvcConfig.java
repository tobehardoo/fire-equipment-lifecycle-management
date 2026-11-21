package com.firesafety.config;

import com.firesafety.auth.BusinessAccess;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC 配置类
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {
    private final BusinessAccess businessAccess;

    public WebMvcConfig(BusinessAccess businessAccess) {
        this.businessAccess = businessAccess;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(businessAccess).addPathPatterns("/api/**");
    }
}
