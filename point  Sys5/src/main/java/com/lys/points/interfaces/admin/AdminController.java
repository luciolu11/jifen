package com.lys.points.interfaces.admin;

import com.lys.points.application.AdminAppService;
import com.lys.points.application.ReconService;
import com.lys.points.application.dto.Requests;
import com.lys.points.application.dto.Responses;
import com.lys.points.common.ApiResponse;
import com.lys.points.infrastructure.persistence.mapper.AdminMapper;
import com.lys.points.infrastructure.persistence.po.AdminRows;
import com.lys.points.infrastructure.persistence.po.ReconRows;
import com.lys.points.interfaces.security.JwtService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/admin/v1")
@Tag(name = "运营后台")
public class AdminController {

    private final AdminAppService adminAppService;
    private final ReconService reconService;
    private final AdminMapper adminMapper;
    private final JwtService jwtService;

    public AdminController(AdminAppService adminAppService, ReconService reconService,
                           AdminMapper adminMapper, JwtService jwtService) {
        this.adminAppService = adminAppService;
        this.reconService = reconService;
        this.adminMapper = adminMapper;
        this.jwtService = jwtService;
    }

    @PostMapping("/auth/login")
    @Operation(summary = "后台登录")
    public ApiResponse<Map<String, Object>> login(@Valid @RequestBody Requests.AdminLogin request) {
        AdminRows.User user = adminAppService.authenticate(request.username(), request.password());
        return ApiResponse.ok(Map.of(
                "token", jwtService.issue(user.getUsername(), user.getRole()),
                "expiresIn", jwtService.ttlSeconds(),
                "role", user.getRole()));
    }

    @GetMapping("/accounts")
    @Operation(summary = "查询账户")
    @PreAuthorize("hasAnyRole('VIEWER','OPERATOR','AUDITOR','SUPER_ADMIN')")
    public ApiResponse<Responses.Balance> account(@RequestParam String appId,
                                                  @RequestParam String userId,
                                                  @RequestParam(required = false) String pointType) {
        return ApiResponse.ok(adminAppService.accountDetail(appId, userId, pointType));
    }

    @PostMapping("/adjustments")
    @Operation(summary = "提交人工调整")
    @PreAuthorize("hasAnyRole('OPERATOR','SUPER_ADMIN')")
    public ApiResponse<Map<String, Object>> adjust(@Valid @RequestBody Requests.AdminAdjust request,
                                                   Authentication authentication) {
        return ApiResponse.ok(adminAppService.submitAdjust(request, authentication.getName()));
    }

    @GetMapping("/adjustments")
    @Operation(summary = "查询人工调整单")
    @PreAuthorize("hasAnyRole('OPERATOR','AUDITOR','SUPER_ADMIN')")
    public ApiResponse<List<AdminRows.Adjust>> adjustments(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.ok(adminAppService.listAdjusts(status, size));
    }

    @PostMapping("/adjustments/{id}/approve")
    @Operation(summary = "审批通过人工调整")
    @PreAuthorize("hasAnyRole('AUDITOR','SUPER_ADMIN')")
    public ApiResponse<Map<String, Object>> approve(@PathVariable Long id,
                                                    Authentication authentication) {
        return ApiResponse.ok(adminAppService.approveAdjust(id, authentication.getName()));
    }

    @PostMapping("/adjustments/{id}/reject")
    @Operation(summary = "驳回人工调整")
    @PreAuthorize("hasAnyRole('AUDITOR','SUPER_ADMIN')")
    public ApiResponse<Void> reject(@PathVariable Long id,
                                    @RequestParam(required = false) String remark,
                                    Authentication authentication) {
        adminAppService.rejectAdjust(id, authentication.getName(), remark);
        return ApiResponse.ok(null);
    }

    @PostMapping("/recon/run")
    @Operation(summary = "手工触发对账")
    @PreAuthorize("hasAnyRole('AUDITOR','SUPER_ADMIN')")
    public ApiResponse<Responses.ReconTask> runRecon(@RequestParam LocalDate reconDate) {
        return ApiResponse.ok(reconService.run(reconDate, "MANUAL"));
    }

    @GetMapping("/recon/tasks")
    @Operation(summary = "查询对账任务")
    @PreAuthorize("hasAnyRole('VIEWER','OPERATOR','AUDITOR','SUPER_ADMIN')")
    public ApiResponse<List<Responses.ReconTask>> reconTasks(@RequestParam(defaultValue = "30") int size) {
        return ApiResponse.ok(reconService.recentTasks(size).stream()
                .map(ReconService::toResponse).toList());
    }

    @GetMapping("/recon/diffs")
    @Operation(summary = "查询对账差异")
    @PreAuthorize("hasAnyRole('VIEWER','OPERATOR','AUDITOR','SUPER_ADMIN')")
    public ApiResponse<List<ReconRows.Diff>> reconDiffs(
            @RequestParam(required = false) Long taskId,
            @RequestParam(required = false) Long accountId,
            @RequestParam(required = false) String handleStatus,
            @RequestParam(defaultValue = "100") int size) {
        return ApiResponse.ok(reconService.diffs(taskId, accountId, handleStatus, size));
    }

    @PostMapping("/recon/diffs/{id}/handle")
    @Operation(summary = "标记差异处理结果")
    @PreAuthorize("hasAnyRole('AUDITOR','SUPER_ADMIN')")
    public ApiResponse<Void> handleDiff(@PathVariable Long id,
                                        @Valid @RequestBody Requests.HandleDiff request,
                                        Authentication authentication) {
        reconService.handleDiff(id, request.handleStatus(), authentication.getName(), request.remark());
        return ApiResponse.ok(null);
    }

    /** 修数据能力只给超管，且必须先 dryRun 看清影响范围。 */
    @PostMapping("/repair/account/{accountId}")
    @Operation(summary = "按积分桶合计修复账户余额")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ApiResponse<Map<String, Object>> repair(@PathVariable Long accountId,
                                                   @RequestParam(defaultValue = "true") boolean dryRun,
                                                   Authentication authentication) {
        return ApiResponse.ok(adminAppService.repairAccountBalance(
                accountId, dryRun, authentication.getName()));
    }

    @GetMapping("/audit-logs")
    @Operation(summary = "查询审计日志")
    @PreAuthorize("hasAnyRole('AUDITOR','SUPER_ADMIN')")
    public ApiResponse<List<AdminRows.AuditLog>> auditLogs(
            @RequestParam(required = false) String operatorId,
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) String targetId,
            @RequestParam(defaultValue = "100") int size) {
        return ApiResponse.ok(adminMapper.selectAuditLogs(operatorId, targetType, targetId,
                Math.min(size, 500)));
    }
}
