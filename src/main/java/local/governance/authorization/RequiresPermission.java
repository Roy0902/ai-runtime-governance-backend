package local.governance.authorization;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares the capability required to invoke a controller method or every
 * method of a controller. The check is performed by
 * {@link PermissionInterceptor}; resource ownership is still enforced by the
 * service that reads or writes the row.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequiresPermission {
    Permission value();
}
