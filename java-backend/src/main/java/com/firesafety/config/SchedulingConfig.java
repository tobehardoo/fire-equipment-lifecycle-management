package com.firesafety.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 定时任务开关。
 *
 * <p>目前只有一个任务：每日扫描到期与超龄器材并生成待办。放在独立配置类里，
 * 是为了让"系统有主动行为"这件事在配置层可见——否则它只藏在某个方法注解上。
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
