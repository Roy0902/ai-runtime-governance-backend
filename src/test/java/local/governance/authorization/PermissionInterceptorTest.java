package local.governance.authorization;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.web.method.HandlerMethod;

class PermissionInterceptorTest {

    private final AuthorizationService authorization = mock(AuthorizationService.class);
    private final PermissionInterceptor interceptor = new PermissionInterceptor(authorization);

    @Test
    void checksAMethodAnnotation() throws NoSuchMethodException {
        HandlerMethod handler = new HandlerMethod(
                new MethodController(),
                MethodController.class.getMethod("traced"));

        assertTrue(interceptor.preHandle(request(), response(), handler));

        verify(authorization).require(Permission.TRACE_READ);
    }

    @Test
    void fallsBackToAClassAnnotation() throws NoSuchMethodException {
        HandlerMethod handler = new HandlerMethod(
                new ClassController(),
                ClassController.class.getMethod("read"));

        assertTrue(interceptor.preHandle(request(), response(), handler));

        verify(authorization).require(Permission.DIAGNOSTIC_READ);
    }

    @Test
    void leavesUnannotatedHandlersAlone() throws NoSuchMethodException {
        HandlerMethod handler = new HandlerMethod(
                new PlainController(),
                PlainController.class.getMethod("read"));

        assertTrue(interceptor.preHandle(request(), response(), handler));

        verifyNoInteractions(authorization);
    }

    private static HttpServletRequest request() {
        return mock(HttpServletRequest.class);
    }

    private static HttpServletResponse response() {
        return mock(HttpServletResponse.class);
    }

    static class MethodController {
        @RequiresPermission(Permission.TRACE_READ)
        public void traced() {
        }
    }

    @RequiresPermission(Permission.DIAGNOSTIC_READ)
    static class ClassController {
        public void read() {
        }
    }

    static class PlainController {
        public void read() {
        }
    }
}
