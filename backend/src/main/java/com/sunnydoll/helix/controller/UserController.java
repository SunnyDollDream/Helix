package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.pojo.model.TokenModel;
import com.sunnydoll.helix.pojo.model.request.user.CreateUserRequest;
import com.sunnydoll.helix.pojo.model.request.user.ResetPasswordRequest;
import com.sunnydoll.helix.pojo.model.request.user.UpdateQuotaRequest;
import com.sunnydoll.helix.pojo.model.request.user.UpdateUserStatusRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.user.UserSummaryResult;
import com.sunnydoll.helix.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/users")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @GetMapping
    public CommonResult<List<UserSummaryResult>> listAll() {
        return userService.listAll();
    }

    @PostMapping
    public CommonResult<UserSummaryResult> create(@AuthenticationPrincipal TokenModel principal,
                                                  @Valid @RequestBody CreateUserRequest request) {
        return userService.createUser(principal.getId(), request);
    }

    @PutMapping("/{id}/status")
    public CommonResult<UserSummaryResult> updateStatus(@AuthenticationPrincipal TokenModel principal,
                                                        @PathVariable Long id,
                                                        @Valid @RequestBody UpdateUserStatusRequest request) {
        return userService.updateStatus(principal.getId(), id, request.enabled());
    }

    @PutMapping("/{id}/reset-password")
    public CommonResult<Void> resetPassword(@AuthenticationPrincipal TokenModel principal,
                                            @PathVariable Long id,
                                            @Valid @RequestBody ResetPasswordRequest request) {
        return userService.resetPassword(principal.getId(), id, request.newPassword());
    }

    @PutMapping("/{id}/quota")
    public CommonResult<UserSummaryResult> updateQuota(@AuthenticationPrincipal TokenModel principal,
                                                       @PathVariable Long id,
                                                       @Valid @RequestBody UpdateQuotaRequest request) {
        return userService.updateQuota(principal.getId(), id, request.dailyTokenLimit());
    }

    @PostMapping("/{id}/reset-quota")
    public CommonResult<UserSummaryResult> resetQuota(@AuthenticationPrincipal TokenModel principal,
                                                      @PathVariable Long id) {
        return userService.resetTodayQuota(principal.getId(), id);
    }
}
