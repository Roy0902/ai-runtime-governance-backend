package local.governance.diagnostic.api;

import java.util.List;

public record DiagnosticLogPageResponse(
        List<DiagnosticLogResponse> items,
        String nextCursor,
        DiagnosticCountsResponse counts) {}
