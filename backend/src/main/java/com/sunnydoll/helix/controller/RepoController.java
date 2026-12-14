package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.pojo.model.TokenModel;
import com.sunnydoll.helix.pojo.model.request.repo.ImportRepoRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.repo.FileContentResult;
import com.sunnydoll.helix.pojo.model.result.repo.FileTreeNodeResult;
import com.sunnydoll.helix.pojo.model.result.repo.RepoSummaryResult;
import com.sunnydoll.helix.service.RepoService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/repos")
@RequiredArgsConstructor
public class RepoController {

    private final RepoService repoService;

    @GetMapping
    public CommonResult<List<RepoSummaryResult>> listRepos() {
        return repoService.listRepos();
    }

    @GetMapping("/{id}")
    public CommonResult<RepoSummaryResult> getRepo(@PathVariable Long id) {
        return repoService.getRepo(id);
    }

    @PostMapping("/import")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<RepoSummaryResult> importRepo(@AuthenticationPrincipal TokenModel principal,
                                                      @Valid @RequestBody ImportRepoRequest request) {
        return repoService.importRepo(principal.getId(), request);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> deleteRepo(@AuthenticationPrincipal TokenModel principal,
                                         @PathVariable Long id) {
        return repoService.deleteRepo(principal.getId(), id);
    }

    @GetMapping("/{id}/tree")
    public CommonResult<List<FileTreeNodeResult>> getFileTree(@PathVariable Long id) {
        return repoService.getFileTree(id);
    }

    @GetMapping("/{id}/file")
    public CommonResult<FileContentResult> readFile(@PathVariable Long id,
                                                    @RequestParam String path) {
        return repoService.readFile(id, path);
    }
}
