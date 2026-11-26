package local.governance.authorization;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Central capability check for annotated controller methods and classes.
 *
 * <p>Running at the MVC boundary keeps the check visible next to the endpoint
 * and applies the same behavior to every route without an AOP dependency.
 */
@Component
public class PermissionInterceptor implements HandlerInterceptor {

    private final AuthorizationService authorization;

    public PermissionInterceptor(AuthorizationService authorization) {
        this.authorization = authorization;
    }

    @Override
    public boolean preHandle(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        RequiresPermission required = AnnotatedElementUtils.findMergedAnnotation(
                method.getMethod(), RequiresPermission.class);
        if (required == null) {
            required = AnnotatedElementUtils.findMergedAnnotation(
                    method.getBeanType(), RequiresPermission.class);
        }
        if (required != null) {
            authorization.require(required.value());
        }
        return true;
    }
}
