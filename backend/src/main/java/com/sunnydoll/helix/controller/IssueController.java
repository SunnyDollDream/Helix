package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.pojo.model.TokenModel;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.issue.IssueItemResult;
import com.sunnydoll.helix.service.IssueService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/repos/{repoId}/issues")
@RequiredArgsConstructor
public class IssueController {

    private final IssueService issueService;

    @GetMapping
    public CommonResult<List<IssueItemResult>> listIssues(@PathVariable Long repoId,
                                                          @RequestParam(defaultValue = "open") String state) {
        return issueService.listIssues(repoId, state);
    }

    @PostMapping("/sync")
    public CommonResult<List<IssueItemResult>> syncIssues(@AuthenticationPrincipal TokenModel principal,
                                                          @PathVariable Long repoId) {
        return issueService.syncIssues(principal.getId(), repoId);
    }
}
