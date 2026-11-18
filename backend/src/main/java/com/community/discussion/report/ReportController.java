package com.community.discussion.report;

import com.community.discussion.auth.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ReportController {

    public record ReportRequest(@NotNull ReportService.Reason reason, @Size(max = 500) String details) {
    }

    public record ResolveRequest(@NotNull ReportService.Action action) {
    }

    private final ReportService reports;

    public ReportController(ReportService reports) {
        this.reports = reports;
    }

    @PostMapping("/api/posts/{id}/report")
    public ReportService.ReportView reportPost(@PathVariable long id, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ReportRequest request) {
        return reports.report(ReportService.TargetKind.POST, id, CurrentUser.id(jwt), request.reason(), request.details());
    }

    @PostMapping("/api/comments/{id}/report")
    public ReportService.ReportView reportComment(@PathVariable long id, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ReportRequest request) {
        return reports.report(ReportService.TargetKind.COMMENT, id, CurrentUser.id(jwt), request.reason(), request.details());
    }

    /** Owner or admin. {@code status} defaults to OPEN; 20 per page, newest first. */
    @GetMapping("/api/communities/{slug}/reports")
    public ReportService.ReportPage list(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt,
                                         @RequestParam(defaultValue = "OPEN") ReportService.Status status,
                                         @RequestParam(defaultValue = "0") @jakarta.validation.constraints.Min(0) int page) {
        return reports.list(slug, CurrentUser.id(jwt), status, page, 20);
    }

    @PostMapping("/api/reports/{id}/resolve")
    public ReportService.ReportView resolve(@PathVariable long id, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ResolveRequest request) {
        return reports.resolve(id, CurrentUser.id(jwt), request.action());
    }
}
