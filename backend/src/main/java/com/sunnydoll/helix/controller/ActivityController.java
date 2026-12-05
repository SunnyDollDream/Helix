package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.activity.ActivityItemResult;
import com.sunnydoll.helix.service.ActivityService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/activities")
@RequiredArgsConstructor
public class ActivityController {

    private final ActivityService activityService;

    @GetMapping
    public CommonResult<List<ActivityItemResult>> list(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) Long repoId,
            @RequestParam(required = false) String actionType,
            @RequestParam(defaultValue = "50") int limit) {
        return activityService.listRecent(userId, repoId, actionType, limit);
    }
}
