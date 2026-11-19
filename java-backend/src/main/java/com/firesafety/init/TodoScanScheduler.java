package com.firesafety.init;

import com.firesafety.service.TodoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 到期巡检定时任务。
 *
 * <p>每天凌晨 01:30 扫描一次。选择这个时间点是因为它早于上班时间：
 * 安全员上班打开系统时，待办已经在等他了。
 *
 * <p>任务本身幂等，重复执行不会产生重复待办，因此失败重试是安全的。
 */
@Component
public class TodoScanScheduler {

    private static final Logger log = LoggerFactory.getLogger(TodoScanScheduler.class);

    private final TodoService todoService;

    public TodoScanScheduler(TodoService todoService) {
        this.todoService = todoService;
    }

    /**
     * {@code cron = "0 30 1 * * ?"}：每天 01:30:00。
     */
    @Scheduled(cron = "0 30 1 * * ?")
    public void scan() {
        try {
            int created = todoService.scanAndGenerate();
            log.info("定时巡检完成，新增待办 {} 条", created);
        } catch (Exception e) {
            // 定时任务异常不能吞掉，否则"系统不再预警"会毫无征兆
            log.error("定时巡检失败", e);
        }
    }
}
