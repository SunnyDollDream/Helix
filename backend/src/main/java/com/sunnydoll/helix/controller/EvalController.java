package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.pojo.model.TokenModel;
import com.sunnydoll.helix.pojo.model.request.eval.CreateEvalRunRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.eval.EvalDatasetInfoResult;
import com.sunnydoll.helix.pojo.model.result.eval.EvalRunDetailResult;
import com.sunnydoll.helix.pojo.model.result.eval.EvalRunResult;
import com.sunnydoll.helix.service.EvalService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/eval")
@RequiredArgsConstructor
public class EvalController {

    private final EvalService evalService;

    @GetMapping("/datasets")
    public CommonResult<List<EvalDatasetInfoResult>> listDatasets() {
        return evalService.listDatasets();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/runs")
    public CommonResult<EvalRunResult> startEvalRun(@AuthenticationPrincipal TokenModel principal,
                                                    @Valid @RequestBody CreateEvalRunRequest request) {
        return evalService.startEvalRun(principal.getId(), request);
    }

    @GetMapping("/runs")
    public CommonResult<List<EvalRunResult>> listEvalRuns(@RequestParam(required = false) String experimentMode) {
        return evalService.listEvalRuns(experimentMode);
    }

    @GetMapping("/runs/{runId}/summary")
    public CommonResult<EvalRunDetailResult> getEvalRunSummary(@PathVariable Long runId) {
        return evalService.getEvalRunSummary(runId);
    }

    @GetMapping("/runs/{runId}/export")
    public ResponseEntity<byte[]> exportEvalRun(@PathVariable Long runId,
                                                @RequestParam(defaultValue = "csv") String format,
                                                @RequestParam(required = false) List<Long> compareRunIds) {
        return evalService.exportEvalRun(runId, format, compareRunIds);
    }
}
