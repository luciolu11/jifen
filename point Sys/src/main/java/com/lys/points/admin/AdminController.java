package com.lys.points.admin;

import com.lys.points.account.dto.TransactionResponse;
import com.lys.points.activity.dto.ActivityResponse;
import com.lys.points.admin.dto.ActivityUpsertRequest;
import com.lys.points.admin.dto.AdjustPointsRequest;
import com.lys.points.admin.dto.AdminUserResponse;
import com.lys.points.admin.dto.ProductUpsertRequest;
import com.lys.points.common.ApiResponse;
import com.lys.points.shop.dto.ProductResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final AdminService adminService;

    // ---------- 用户与积分 ----------

    @GetMapping("/users")
    public ApiResponse<List<AdminUserResponse>> users() {
        return ApiResponse.ok(adminService.listUsers());
    }

    @PostMapping("/points/adjust")
    public ApiResponse<TransactionResponse> adjustPoints(@Valid @RequestBody AdjustPointsRequest request) {
        return ApiResponse.ok("积分调整成功",
                TransactionResponse.of(adminService.adjustPoints(request)));
    }

    @PutMapping("/users/{id}/enabled")
    public ApiResponse<AdminUserResponse> setEnabled(@PathVariable Long id,
                                                     @RequestParam boolean enabled) {
        return ApiResponse.ok(adminService.setUserEnabled(id, enabled));
    }

    // ---------- 活动管理 ----------

    @GetMapping("/activities")
    public ApiResponse<List<ActivityResponse>> activities() {
        return ApiResponse.ok(adminService.listAllActivities());
    }

    @PostMapping("/activities")
    public ApiResponse<ActivityResponse> createActivity(@Valid @RequestBody ActivityUpsertRequest request) {
        return ApiResponse.ok("创建成功", adminService.createActivity(request));
    }

    @PutMapping("/activities/{id}")
    public ApiResponse<ActivityResponse> updateActivity(@PathVariable Long id,
                                                        @Valid @RequestBody ActivityUpsertRequest request) {
        return ApiResponse.ok("更新成功", adminService.updateActivity(id, request));
    }

    @DeleteMapping("/activities/{id}")
    public ApiResponse<Void> deleteActivity(@PathVariable Long id) {
        adminService.deleteActivity(id);
        return ApiResponse.ok("删除成功", null);
    }

    // ---------- 商品管理 ----------

    @GetMapping("/products")
    public ApiResponse<List<ProductResponse>> products() {
        return ApiResponse.ok(adminService.listAllProducts());
    }

    @PostMapping("/products")
    public ApiResponse<ProductResponse> createProduct(@Valid @RequestBody ProductUpsertRequest request) {
        return ApiResponse.ok("创建成功", adminService.createProduct(request));
    }

    @PutMapping("/products/{id}")
    public ApiResponse<ProductResponse> updateProduct(@PathVariable Long id,
                                                      @Valid @RequestBody ProductUpsertRequest request) {
        return ApiResponse.ok("更新成功", adminService.updateProduct(id, request));
    }

    @DeleteMapping("/products/{id}")
    public ApiResponse<Void> deleteProduct(@PathVariable Long id) {
        adminService.deleteProduct(id);
        return ApiResponse.ok("删除成功", null);
    }
}
