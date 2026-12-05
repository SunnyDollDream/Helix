package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.pojo.model.TokenModel;
import com.sunnydoll.helix.pojo.model.request.auth.ChangePasswordRequest;
import com.sunnydoll.helix.pojo.model.request.auth.LoginRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.auth.CurrentUserResult;
import com.sunnydoll.helix.pojo.model.result.auth.LoginResult;
import com.sunnydoll.helix.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/login")
    public CommonResult<LoginResult> login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    @GetMapping("/me")
    public CommonResult<CurrentUserResult> me(@AuthenticationPrincipal TokenModel principal) {
        return authService.getCurrentUser(principal.getId());
    }

    @PutMapping("/password")
    public CommonResult<Void> changePassword(@AuthenticationPrincipal TokenModel principal,
                                             @Valid @RequestBody ChangePasswordRequest request) {
        return authService.changePassword(principal.getId(), request);
    }
}
