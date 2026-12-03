package com.firesafety.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 写入入口标记。动作权限由 BusinessPermission 授权，旧角色映射用于核对迁移。 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface BusinessWrite {
    String[] value() default {};
}
