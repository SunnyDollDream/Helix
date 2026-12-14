package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.pojo.model.TokenModel;
import com.sunnydoll.helix.pojo.model.request.settings.UpdateSettingsRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.settings.SettingsResult;
import com.sunnydoll.helix.service.SettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/settings")
@RequiredArgsConstructor
public class SettingsController {

    private final SettingsService settingsService;

    @GetMapping
    public CommonResult<SettingsResult> getSettings() {
        return settingsService.getSettings();
    }

    @PutMapping
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<SettingsResult> updateSettings(@AuthenticationPrincipal TokenModel principal,
                                                       @RequestBody UpdateSettingsRequest request) {
        return settingsService.updateSettings(principal.getId(), request);
    }
}
