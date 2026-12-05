package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.pojo.model.result.CommonResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/health")
public class HealthController {

    @GetMapping
    public CommonResult<Map<String, Object>> health() {
        return CommonResult.success(Map.of(
                "service", "helix-backend",
                "status", "UP",
                "timestamp", Instant.now().toString()
        ));
    }
}
