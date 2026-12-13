package com.firesafety.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Action required by the route. The action's own location scope is installed for its service. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface BusinessPermission {
    String value();

    /** Optional alternative permissions; any match satisfies the route check. */
    String[] anyOf() default {};
}
