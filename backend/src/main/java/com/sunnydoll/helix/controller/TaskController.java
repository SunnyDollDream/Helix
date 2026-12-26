package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.pojo.model.TokenModel;
import com.sunnydoll.helix.pojo.model.request.task.ConfirmTaskRequest;
import com.sunnydoll.helix.pojo.model.request.task.CreatePrRequest;
import com.sunnydoll.helix.pojo.model.request.task.CreateTaskCommentRequest;
import com.sunnydoll.helix.pojo.model.request.task.CreateTaskRequest;
import com.sunnydoll.helix.pojo.model.request.task.ResolveConflictRequest;
import com.sunnydoll.helix.pojo.model.request.task.RunIssueTaskRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.task.*;
import com.sunnydoll.helix.service.TaskService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class TaskController {

    private final TaskService taskService;

    @PostMapping("/api/tasks")
    public CommonResult<TaskDetailResult> createTask(@AuthenticationPrincipal TokenModel principal,
                                                     @Valid @RequestBody CreateTaskRequest request) {
        return taskService.createTask(principal.getId(), request);
    }

    @PostMapping("/api/repos/{repoId}/issues/{issueNumber}/run")
    public CommonResult<TaskDetailResult> runIssueTask(@AuthenticationPrincipal TokenModel principal,
                                                       @PathVariable Long repoId,
                                                       @PathVariable Integer issueNumber,
                                                       @RequestBody(required = false) RunIssueTaskRequest request) {
        return taskService.runIssueTask(principal.getId(), repoId, issueNumber, request);
    }

    @GetMapping("/api/tasks")
    public CommonResult<List<TaskSummaryResult>> listTasks(@RequestParam(required = false) Long repoId,
                                                           @RequestParam(required = false) Long createdBy,
                                                           @RequestParam(required = false) String status) {
        return taskService.listTasks(repoId, createdBy, status);
    }

    @GetMapping("/api/tasks/{id}")
    public CommonResult<TaskDetailResult> getTaskDetail(@PathVariable Long id) {
        return taskService.getTaskDetail(id);
    }

    @PostMapping("/api/tasks/{id}/cancel")
    public CommonResult<TaskDetailResult> cancelTask(@AuthenticationPrincipal TokenModel principal,
                                                     @PathVariable Long id) {
        return taskService.cancelTask(principal.getId(), id);
    }

    @PostMapping("/api/tasks/{id}/confirm")
    public CommonResult<TaskDetailResult> confirmTask(@AuthenticationPrincipal TokenModel principal,
                                                      @PathVariable Long id,
                                                      @Valid @RequestBody ConfirmTaskRequest request) {
        return taskService.confirmTask(principal.getId(), id, request);
    }

    @GetMapping("/api/tasks/{id}/diff")
    public CommonResult<TaskDiffResult> getTaskDiff(@PathVariable Long id) {
        return taskService.getTaskDiff(id);
    }

    @GetMapping("/api/tasks/{id}/traces")
    public CommonResult<List<TaskTraceResult>> listTaskTraces(@PathVariable Long id) {
        return taskService.listTaskTraces(id);
    }

    @GetMapping("/api/tasks/{id}/tools")
    public CommonResult<List<TaskToolLogResult>> listTaskToolLogs(@PathVariable Long id) {
        return taskService.listTaskToolLogs(id);
    }

    @GetMapping("/api/tasks/{id}/snapshots")
    public CommonResult<List<TaskPatchSnapshotResult>> listTaskSnapshots(@PathVariable Long id) {
        return taskService.listTaskSnapshots(id);
    }

    @GetMapping("/api/tasks/{id}/comments")
    public CommonResult<List<TaskCommentResult>> listComments(@PathVariable Long id) {
        return taskService.listComments(id);
    }

    @PostMapping("/api/tasks/{id}/comments")
    public CommonResult<TaskCommentResult> addComment(@AuthenticationPrincipal TokenModel principal,
                                                      @PathVariable Long id,
                                                      @Valid @RequestBody CreateTaskCommentRequest request) {
        return taskService.addComment(principal.getId(), id, request);
    }

    @GetMapping(value = "/api/tasks/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter subscribeEvents(@PathVariable Long id,
                                      @RequestParam(defaultValue = "0") long afterEventId) {
        return taskService.subscribeEvents(id, afterEventId);
    }

    @PostMapping("/api/tasks/{id}/check-merge")
    public CommonResult<MergeCheckResult> checkMerge(@AuthenticationPrincipal TokenModel principal,
                                                     @PathVariable Long id) {
        return taskService.checkMerge(principal.getId(), id);
    }

    @PostMapping("/api/tasks/{id}/resolve-conflict")
    public CommonResult<TaskDetailResult> resolveConflict(@AuthenticationPrincipal TokenModel principal,
                                                          @PathVariable Long id,
                                                          @RequestBody(required = false) ResolveConflictRequest request) {
        return taskService.resolveConflict(principal.getId(), id, request);
    }

    @PostMapping("/api/tasks/{id}/create-pr")
    public CommonResult<CreatePrResult> createPullRequest(@AuthenticationPrincipal TokenModel principal,
                                                          @PathVariable Long id,
                                                          @RequestBody(required = false) CreatePrRequest request) {
        return taskService.createPullRequest(principal.getId(), id, request);
    }

    @PostMapping("/api/tasks/{id}/export-patch")
    public ResponseEntity<byte[]> exportPatch(@AuthenticationPrincipal TokenModel principal,
                                              @PathVariable Long id) {
        return taskService.exportPatch(principal.getId(), id);
    }

    @GetMapping("/api/tasks/{id}/pr-markdown")
    public CommonResult<PrMarkdownResult> getPrMarkdown(@PathVariable Long id) {
        return taskService.getPrMarkdown(id);
    }
}
