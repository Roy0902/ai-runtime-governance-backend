package local.governance.diagnostic.api;

import jakarta.servlet.http.HttpServletRequest;
import local.governance.authorization.Permission;
import local.governance.authorization.RequiresPermission;
import local.governance.diagnostic.DiagnosticLogService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Private warning/error console for the signed-in account.
 */
@RestController
@RequestMapping("/api/v1/diagnostics")
@RequiresPermission(Permission.DIAGNOSTIC_READ)
public class DiagnosticLogController {

    private final DiagnosticLogService diagnostics;

    public DiagnosticLogController(DiagnosticLogService diagnostics) {
        this.diagnostics = diagnostics;
    }

    @GetMapping
    public DiagnosticLogPageResponse logs(
            HttpServletRequest request,
            @RequestParam(required = false) String level,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit) {
        return diagnostics.logs(request, level, cursor, limit);
    }
}
