package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.pojo.domain.contract.RepoProfile;
import com.sunnydoll.helix.pojo.model.TokenModel;
import com.sunnydoll.helix.pojo.model.request.glossary.SaveGlossaryMappingRequest;
import com.sunnydoll.helix.pojo.model.request.repo.ImportRepoRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.glossary.KeywordMappingResult;
import com.sunnydoll.helix.pojo.model.result.index.GitBlameLineResult;
import com.sunnydoll.helix.pojo.model.result.index.GitCochangeItemResult;
import com.sunnydoll.helix.pojo.model.result.index.HybridSearchHitResult;
import com.sunnydoll.helix.pojo.model.result.index.SymbolCallContextResult;
import com.sunnydoll.helix.pojo.model.result.repo.FileContentResult;
import com.sunnydoll.helix.pojo.model.result.repo.FileTreeNodeResult;
import com.sunnydoll.helix.pojo.model.result.repo.RepoIndexSummaryResult;
import com.sunnydoll.helix.pojo.model.result.repo.RepoSummaryResult;
import com.sunnydoll.helix.service.CodeRetrievalService;
import com.sunnydoll.helix.service.KeywordGlossaryService;
import com.sunnydoll.helix.service.RepoIndexService;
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
    private final RepoIndexService repoIndexService;
    private final CodeRetrievalService codeRetrievalService;
    private final KeywordGlossaryService keywordGlossaryService;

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

    @PostMapping("/{id}/reindex")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<RepoIndexSummaryResult> reindexRepo(@AuthenticationPrincipal TokenModel principal,
                                                            @PathVariable Long id) {
        return repoIndexService.reindexRepo(principal.getId(), id);
    }

    @GetMapping("/{id}/profile")
    public CommonResult<RepoProfile> getRepoProfile(@PathVariable Long id) {
        return repoIndexService.getRepoProfile(id);
    }

    @GetMapping("/{id}/search/hybrid")
    public CommonResult<List<HybridSearchHitResult>> hybridSearch(@PathVariable Long id,
                                                                  @RequestParam String query,
                                                                  @RequestParam(defaultValue = "8") int topK) {
        return codeRetrievalService.hybridSearchApi(id, query, topK);
    }

    @GetMapping("/{id}/symbols")
    public CommonResult<List<SymbolCallContextResult>> findSymbols(@PathVariable Long id,
                                                                   @RequestParam String query,
                                                                   @RequestParam(defaultValue = "10") int limit) {
        return codeRetrievalService.findSymbolAndCallsApi(id, query, limit);
    }

    @GetMapping("/{id}/evolution/cochange")
    public CommonResult<List<GitCochangeItemResult>> getGitCochange(@PathVariable Long id,
                                                                    @RequestParam String path,
                                                                    @RequestParam(defaultValue = "10") int topK) {
        return codeRetrievalService.getGitCochangeApi(id, path, topK);
    }

    @GetMapping("/{id}/evolution/blame")
    public CommonResult<List<GitBlameLineResult>> getGitBlame(@PathVariable Long id,
                                                              @RequestParam String path,
                                                              @RequestParam(defaultValue = "1") int startLine,
                                                              @RequestParam(defaultValue = "50") int endLine) {
        return codeRetrievalService.getGitBlameContextApi(id, path, startLine, endLine);
    }

    @GetMapping("/{id}/glossary")
    public CommonResult<List<KeywordMappingResult>> listGlossary(@PathVariable Long id) {
        return keywordGlossaryService.listMappings(id);
    }

    @PostMapping("/{id}/glossary")
    public CommonResult<KeywordMappingResult> createGlossary(@AuthenticationPrincipal TokenModel principal,
                                                             @PathVariable Long id,
                                                             @Valid @RequestBody SaveGlossaryMappingRequest request) {
        return keywordGlossaryService.createMapping(principal.getId(), id, request);
    }

    @PutMapping("/{id}/glossary/{mappingId}")
    public CommonResult<KeywordMappingResult> updateGlossary(@AuthenticationPrincipal TokenModel principal,
                                                             @PathVariable Long id,
                                                             @PathVariable Long mappingId,
                                                             @Valid @RequestBody SaveGlossaryMappingRequest request) {
        return keywordGlossaryService.updateMapping(principal.getId(), id, mappingId, request);
    }

    @DeleteMapping("/{id}/glossary/{mappingId}")
    public CommonResult<Void> deleteGlossary(@AuthenticationPrincipal TokenModel principal,
                                             @PathVariable Long id,
                                             @PathVariable Long mappingId) {
        return keywordGlossaryService.deleteMapping(principal.getId(), id, mappingId);
    }
}
