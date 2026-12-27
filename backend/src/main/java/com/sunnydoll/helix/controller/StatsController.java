package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.activity.MemberUsageStatResult;
import com.sunnydoll.helix.service.ActivityService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/stats")
@RequiredArgsConstructor
public class StatsController {

    private final ActivityService activityService;

    @GetMapping("/usage")
    public CommonResult<List<MemberUsageStatResult>> listMemberUsageStats() {
        return activityService.listMemberUsageStats();
    }
}
