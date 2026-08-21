package com.lys.points.trade;

import com.lys.points.common.ApiResponse;
import com.lys.points.security.SecurityUtils;
import com.lys.points.trade.dto.TransferRequest;
import com.lys.points.trade.dto.TransferResult;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/transfers")
@RequiredArgsConstructor
public class TransferController {

    private final TransferService transferService;

    @PostMapping
    public ApiResponse<TransferResult> transfer(@Valid @RequestBody TransferRequest request) {
        return ApiResponse.ok("转账成功", transferService.transfer(SecurityUtils.currentUserId(), request));
    }
}
