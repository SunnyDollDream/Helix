package com.sunnydoll.helix.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.agent.TaskOrchestrator;
import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.mapper.ActivityLogMapper;
import com.sunnydoll.helix.mapper.CodeRepositoryMapper;
import com.sunnydoll.helix.mapper.MaintenanceTaskMapper;
import com.sunnydoll.helix.pojo.domain.contract.VerificationReport;
import com.sunnydoll.helix.pojo.domain.po.ActivityLog;
import com.sunnydoll.helix.pojo.domain.po.CodeRepository;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import com.sunnydoll.helix.pojo.model.resultEnum.RepoPlatformEnum;
import com.sunnydoll.helix.sandbox.SandboxExecutor;
import com.sunnydoll.helix.service.GitHubPullRequestClient;
import com.sunnydoll.helix.service.QueryRewriteService;
import com.sunnydoll.helix.storage.GitRepoStorage;
import com.sunnydoll.helix.tool.TaskWorkspaceTools;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Ref;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Git 交付全链路端到端集成测试：
 * 覆盖 {@code pr-markdown}、{@code export-patch} 权限校验、{@code check-merge}（CLEAN / 无冲突自动合并重验 / C0410 冲突检测与回滚）、
 * {@code resolve-conflict}（双边意图注入、冲突标记保留、高风险审批、JavaParser 校验消解与闭环完成）以及真实 JGit 推送本地裸仓并创建 PR。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TaskDeliveryAndConflictResolveIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ModelRouter modelRouter;

    @Autowired
    private TaskOrchestrator taskOrchestrator;

    @Autowired
    private MaintenanceTaskMapper taskMapper;

    @Autowired
    private CodeRepositoryMapper repoMapper;

    @Autowired
    private ActivityLogMapper activityLogMapper;

    @Autowired
    private GitRepoStorage gitRepoStorage;

    @Autowired
    private GitHubPullRequestClient gitHubPullRequestClient;

    @Autowired
    private QueryRewriteService queryRewriteService;

    @Test
    void deliveryMergeReverifyConflictResolveAndCreatePrShouldWorkEndToEnd() throws Exception {
        String adminToken = loginAndGetToken("admin", "admin123");

        // 创建普通成员用于验证“仅发起人或 Admin 可执行导出/预检/建 PR”的权限边界
        mockMvc.perform(post("/api/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "delivery_other",
                                  "nickname": "小李",
                                  "password": "password123",
                                  "role": "MEMBER",
                                  "dailyTokenLimit": 100000
                                }
                                """))
                .andExpect(status().isOk());
        String otherMemberToken = loginAndGetToken("delivery_other", "password123");

        // 导入内置演示靶场仓库
        MvcResult importRes = mockMvc.perform(post("/api/repos/import")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"repoUrl": "LOCAL_DEMO", "name": "delivery-e2e-demo"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        long repoId = objectMapper.readTree(importRes.getResponse().getContentAsString())
                .get("data").get("id").asLong();
        CodeRepository repo = repoMapper.selectById(repoId);
        Path mirrorDir = Path.of(repo.getLocalBasePath());

        Long sourceTaskId = null;
        Long conflictTaskId = null;
        Path bareRemoteDir = null;
        AtomicInteger sandboxCallCount = new AtomicInteger(0);
        AtomicReference<String> capturedPrBody = new AtomicReference<>();
        AtomicReference<String> capturedPrHead = new AtomicReference<>();

        try {
            // 1. 注入仿真 ChatModel（按角色返回结构化 JSON）
            ChatModel stubChatModel = (Prompt prompt) -> {
                String text = prompt.getContents();
                String reply;
                if (text.contains("Code-HyDE Query Rewriter") || text.contains("代码语义查询改写器")) {
                    reply = """
                            ```json
                            {
                              "codeSemanticQuery": "clamp negative order payAmount when coupon discount exceeds total",
                              "candidateIdentifiers": ["OrderServiceImpl", "createOrder", "payAmount"],
                              "defectHypotheses": ["优惠券抵扣后未截断负实付金额"],
                              "hypotheticalCodeSnippet": "BigDecimal payAmount = totalAmount.subtract(discount).max(BigDecimal.ZERO);"
                            }
                            ```
                            """;
                } else if (text.contains("Keyword Glossary Extractor") || text.contains("术语提炼器")) {
                    reply = """
                            ```json
                            {"mappings": []}
                            ```
                            """;
                } else if (text.contains("Coder & Repair Agent") || text.contains("实现与修复 Agent")) {
                    reply = """
                            ```json
                            {
                              "summary": "已修复 OrderServiceImpl 并融合冲突代码",
                              "changedFiles": ["src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java"],
                              "addedOrUpdatedTests": ["OrderServiceTest"],
                              "targetTestPattern": "OrderServiceTest",
                              "needHumanReview": false,
                              "humanReviewReason": ""
                            }
                            ```
                            """;
                } else if (text.contains("Planner Agent") || text.contains("方案规划 Agent")) {
                    reply = """
                            ```json
                            {
                              "summary": "修复 OrderServiceImpl 实付金额下限并保留双边修改逻辑",
                              "steps": [
                                {
                                  "order": 1,
                                  "targetFile": "src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java",
                                  "action": "MODIFY",
                                  "description": "使用 max(BigDecimal.ZERO) 保护实付金额并融合冲突"
                                }
                              ],
                              "plannedTestCases": ["testPayAmountNonNegative"],
                              "targetFiles": ["src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java"],
                              "llmSuggestedRiskLevel": "LOW",
                              "riskReason": "单文件低风险逻辑修改"
                            }
                            ```
                            """;
                } else if (text.contains("Diagnosis Agent") || text.contains("诊断分析 Agent")) {
                    reply = """
                            ```json
                            {
                              "rootCauses": ["OrderServiceImpl.createOrder 未对抵扣后的实付金额截断为 0"],
                              "evidences": [
                                {
                                  "filePath": "src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java",
                                  "startLine": 30,
                                  "endLine": 33,
                                  "snippet": "BigDecimal payAmount = totalAmount.subtract(discount);",
                                  "reason": "直接相减在券额大于总价时产生负数"
                                }
                              ],
                              "suspectCommits": [],
                              "impactedFiles": ["src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java"],
                              "relatedTestFiles": ["src/test/java/com/demo/mall/service/OrderServiceTest.java"],
                              "confidence": 0.96
                            }
                            ```
                            """;
                } else {
                    reply = """
                            ```json
                            {
                              "overallRating": "APPROVE",
                              "recommendMerge": true,
                              "summary": "代码修改与双边冲突融合均准确无误，全量单测通过",
                              "potentialSideEffects": [],
                              "cochangeOmissionWarnings": [],
                              "testCoverageAssessment": "覆盖双边边界场景"
                            }
                            ```
                            """;
                }
                ChatResponseMetadata meta = ChatResponseMetadata.builder()
                        .usage(new DefaultUsage(50, 30, 80))
                        .build();
                return new ChatResponse(List.of(new Generation(new AssistantMessage(reply))), meta);
            };
            modelRouter.setOverrideChatModel(stubChatModel);

            // 2. 注入仿真沙箱：首次任务自动把 OrderServiceImpl 改为安全归零；冲突消解任务中模拟通过 replace_code 融合冲突标记
            SandboxExecutor stubSandbox = new SandboxExecutor() {
                @Override
                public VerificationReport runVerification(Long taskId,
                                                          String workspaceRelPath,
                                                          Path workspaceHostDir,
                                                          String targetTestPattern) {
                    sandboxCallCount.incrementAndGet();
                    try {
                        Path orderSvc = workspaceHostDir.resolve("src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java");
                        String content = Files.readString(orderSvc, StandardCharsets.UTF_8);
                        if (content.contains("<<<<<<< ")) {
                            // 模拟 CoderRepairAgent 使用 replace_code 融合双边修改并消除所有冲突标记，同时通过 JavaParser 校验
                            String fused = content.replaceAll(
                                    "(?s)<<<<<<< .*?>>>>>>> [^\r\n]+",
                                    "        // Fused bilateral fix: non-negative clamp + upstream audit log\n"
                                            + "        BigDecimal payAmount = totalAmount.subtract(discount).max(BigDecimal.ZERO);");
                            assertThat(TaskWorkspaceTools.validateJavaSyntax(fused)).isNull();
                            Files.writeString(orderSvc, fused, StandardCharsets.UTF_8);
                        } else if (content.contains("BigDecimal payAmount = totalAmount.subtract(discount);")) {
                            String fixed = content.replace(
                                    "BigDecimal payAmount = totalAmount.subtract(discount);",
                                    "BigDecimal payAmount = totalAmount.subtract(discount).max(BigDecimal.ZERO);");
                            Files.writeString(orderSvc, fixed, StandardCharsets.UTF_8);
                        }
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                    return new VerificationReport(
                            true, true, true, true,
                            4, 4, 0, 0,
                            List.of(), "BUILD SUCCESS: 4 tests passed", 100L, null);
                }

                @Override
                public void killActiveSandbox(Long taskId) {
                }
            };
            taskOrchestrator.setOverrideSandboxExecutor(stubSandbox);

            // 3. 管理员针对 Issue #1 发起源任务并等待进入 COMPLETED
            MvcResult runRes = mockMvc.perform(post("/api/repos/" + repoId + "/issues/1/run")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"taskType": "AUTO_REPAIR", "requireApproval": false}
                                    """))
                    .andExpect(status().isOk())
                    .andReturn();
            sourceTaskId = objectMapper.readTree(runRes.getResponse().getContentAsString())
                    .get("data").get("id").asLong();
            awaitStatus(sourceTaskId, "COMPLETED", 12_000);

            // 4. 验证兜底交付：GET /pr-markdown & POST /export-patch 及非发起人 MEMBER 权限拦截（403 D0403）
            MvcResult mdRes = mockMvc.perform(get("/api/tasks/" + sourceTaskId + "/pr-markdown")
                            .header("Authorization", "Bearer " + otherMemberToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.markdownBody").isNotEmpty())
                    .andReturn();
            String mdBody = objectMapper.readTree(mdRes.getResponse().getContentAsString())
                    .get("data").get("markdownBody").asString();
            assertThat(mdBody).contains("Fixes #1", "AI 协作溯源", "OrderServiceImpl.java");

            mockMvc.perform(post("/api/tasks/" + sourceTaskId + "/export-patch")
                            .header("Authorization", "Bearer " + otherMemberToken))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("D0403"));

            MvcResult patchRes = mockMvc.perform(post("/api/tasks/" + sourceTaskId + "/export-patch")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Disposition",
                            "attachment; filename=\"helix-task-" + sourceTaskId + ".patch\""))
                    .andReturn();
            String patchText = patchRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(patchText).contains("diff --git a/src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java");
            assertThat(patchText).contains("max(BigDecimal.ZERO)");

            // 5. LOCAL_DEMO 调用 create-pr 应明确返回 400 引导兜底导出
            mockMvc.perform(post("/api/tasks/" + sourceTaskId + "/create-pr")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("C0100"));

            // 6. check-merge 场景 A：远端基线未变化 -> CLEAN
            mockMvc.perform(post("/api/tasks/" + sourceTaskId + "/check-merge")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("CLEAN"))
                    .andExpect(jsonPath("$.data.baseAdvanced").value(false));

            // 7. check-merge 场景 B：队友在基线 main 修改不同文件（无冲突）-> MERGED_AND_VERIFIED + 触发沙箱重验
            int beforeReverify = sandboxCallCount.get();
            commitUpstreamChange(mirrorDir,
                    "src/main/java/com/demo/mall/service/impl/UserServiceImpl.java",
                    "        User user = new User(seq.incrementAndGet(), username.trim(), phone);",
                    "        // teammate upstream commit on unrelated file\n        User user = new User(seq.incrementAndGet(), username.trim(), phone);",
                    "chore(user): add registration audit comment");

            mockMvc.perform(post("/api/tasks/" + sourceTaskId + "/check-merge")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("MERGED_AND_VERIFIED"))
                    .andExpect(jsonPath("$.data.baseAdvanced").value(true))
                    .andExpect(jsonPath("$.data.reverified").value(true))
                    .andExpect(jsonPath("$.data.reverifyPassed").value(true));
            assertThat(sandboxCallCount.get()).isGreaterThan(beforeReverify);

            // 8. check-merge 场景 C：队友在基线 main 修改 OrderServiceImpl 同一行（制造真实合并冲突）-> 409 C0410 + 工作区回滚干净
            commitUpstreamChange(mirrorDir,
                    "src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java",
                    "        BigDecimal payAmount = totalAmount.subtract(discount);",
                    "        // teammate upstream discount cap\n        BigDecimal payAmount = totalAmount.subtract(discount).compareTo(BigDecimal.ONE) < 0 ? BigDecimal.ONE : totalAmount.subtract(discount);",
                    "feat(order): enforce minimum 1 RMB checkout amount");

            MvcResult conflictCheck = mockMvc.perform(post("/api/tasks/" + sourceTaskId + "/check-merge")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("C0410"))
                    .andExpect(jsonPath("$.data.conflictFiles[0]")
                            .value("src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java"))
                    .andReturn();
            assertThat(objectMapper.readTree(conflictCheck.getResponse().getContentAsString())
                    .get("data").get("latestBaseCommit").asString()).isNotBlank();
            // 校验冲突回滚后源任务工作区无残留冲突标记
            Path sourceWs = gitRepoStorage.resolveTaskWorkspaceDir("task-" + sourceTaskId);
            assertThat(gitRepoStorage.findResidualConflictMarkerFiles(sourceWs)).isEmpty();

            // 9. 发起 AI 智能冲突消解子任务 POST /api/tasks/{id}/resolve-conflict
            MvcResult resolveRes = mockMvc.perform(post("/api/tasks/" + sourceTaskId + "/resolve-conflict")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"modelPreset": "PRO"}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.parentTaskId").value(sourceTaskId))
                    .andExpect(jsonPath("$.data.taskType").value("CONFLICT_RESOLVE"))
                    .andReturn();
            JsonNode childData = objectMapper.readTree(resolveRes.getResponse().getContentAsString()).get("data");
            conflictTaskId = childData.get("id").asLong();
            // 确认双边提交意图已注入子任务描述（含队友上游提交信息）
            assertThat(childData.get("description").asString())
                    .contains("enforce minimum 1 RMB checkout amount", "OrderServiceImpl.java");

            // 冲突消解任务受 RiskGateEvaluator 默认高风险规则保护，必须挂起至 WAITING_CONFIRMATION
            awaitStatus(conflictTaskId, "WAITING_CONFIRMATION", 12_000);
            Path conflictWs = gitRepoStorage.resolveTaskWorkspaceDir("task-" + conflictTaskId);
            // 审批前冲突子工作区仍保留冲突标记，而源任务工作区毫发无损
            assertThat(gitRepoStorage.findResidualConflictMarkerFiles(conflictWs))
                    .contains("src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java");
            assertThat(gitRepoStorage.findResidualConflictMarkerFiles(sourceWs)).isEmpty();

            // 10. 管理员批准冲突融合策略 -> Coder 消解冲突并通过沙箱回归 -> COMPLETED
            mockMvc.perform(post("/api/tasks/" + conflictTaskId + "/confirm")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"action": "APPROVE", "comment": "确认双边融合策略"}
                                    """))
                    .andExpect(status().isOk());
            awaitStatus(conflictTaskId, "COMPLETED", 15_000);
            assertThat(gitRepoStorage.findResidualConflictMarkerFiles(conflictWs)).isEmpty();

            // 11. 端到端真实 JGit 推送本地裸仓 + 建 PR 闭环校验
            bareRemoteDir = Files.createTempDirectory("helix-bare-remote-");
            try (Git ignored = Git.init().setBare(true).setDirectory(bareRemoteDir.toFile()).call()) {
                // 初始化本地裸远端仓库，用于验证真实 JGit PushCommand 传包建分支
            }
            // 将仓库记录切为 GITHUB 平台并指向本地裸仓，同时通过 Settings 接口加密保存测试 PAT
            CodeRepository updatedRepo = repoMapper.selectById(repoId);
            updatedRepo.setPlatformType(RepoPlatformEnum.GITHUB.name());
            updatedRepo.setRepoUrl(bareRemoteDir.toAbsolutePath().normalize().toUri().toString());
            updatedRepo.setOwnerName("sunnydoll");
            updatedRepo.setRepoSlug("demo-mall-app");
            repoMapper.updateById(updatedRepo);

            mockMvc.perform(put("/api/settings")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"githubPat": "ghp_test_token_for_delivery_e2e_123456"}
                                    """))
                    .andExpect(status().isOk());

            gitHubPullRequestClient.setOverrideHandlerForTest((r, pat, title, head, base, body, draft) -> {
                assertThat(pat).isEqualTo("ghp_test_token_for_delivery_e2e_123456");
                assertThat(base).isEqualTo("main");
                assertThat(draft).isFalse();
                capturedPrHead.set(head);
                capturedPrBody.set(body);
                return new GitHubPullRequestClient.CreatedPullRequest(108, "https://github.com/sunnydoll/demo-mall-app/pull/108");
            });

            MaintenanceTask conflictTask = taskMapper.selectById(conflictTaskId);
            mockMvc.perform(post("/api/tasks/" + conflictTaskId + "/create-pr")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"draft": false, "title": "fix(order): resolve conflict and prevent negative payAmount (#1)"}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.prNumber").value(108))
                    .andExpect(jsonPath("$.data.prUrl").value("https://github.com/sunnydoll/demo-mall-app/pull/108"))
                    .andExpect(jsonPath("$.data.taskBranch").value(conflictTask.getTaskBranch()));

            // 校验真实裸远端已收到推送分支引用，且 PR 正文包含 Fixes #1、父任务溯源与 AI 溯源信息
            try (Git bareGit = Git.open(bareRemoteDir.toFile())) {
                Ref pushedRef = bareGit.getRepository().findRef("refs/heads/" + conflictTask.getTaskBranch());
                assertThat(pushedRef).isNotNull();
            }
            assertThat(capturedPrHead.get()).isEqualTo(conflictTask.getTaskBranch());
            assertThat(capturedPrBody.get()).contains("Fixes #1", "关联源任务 `#" + sourceTaskId + "`", "AI 协作溯源");

            MaintenanceTask persistedPrTask = taskMapper.selectById(conflictTaskId);
            assertThat(persistedPrTask.getPrNumber()).isEqualTo(108);
            assertThat(persistedPrTask.getPrUrl()).isEqualTo("https://github.com/sunnydoll/demo-mall-app/pull/108");

            long createPrActivities = activityLogMapper.selectCount(new LambdaQueryWrapper<ActivityLog>()
                    .eq(ActivityLog::getTaskId, conflictTaskId)
                    .eq(ActivityLog::getActionType, "CREATE_PR"));
            assertThat(createPrActivities).isEqualTo(1L);
        } finally {
            gitHubPullRequestClient.setOverrideHandlerForTest(null);
            modelRouter.setOverrideChatModel(null);
            taskOrchestrator.setOverrideSandboxExecutor(null);
            queryRewriteService.clearCache(repoId);
            if (sourceTaskId != null) {
                gitRepoStorage.deleteTaskWorkspace(gitRepoStorage.resolveTaskWorkspaceDir("task-" + sourceTaskId));
            }
            if (conflictTaskId != null) {
                gitRepoStorage.deleteTaskWorkspace(gitRepoStorage.resolveTaskWorkspaceDir("task-" + conflictTaskId));
            }
            if (bareRemoteDir != null) {
                gitRepoStorage.deleteTaskWorkspace(bareRemoteDir);
            }
            mockMvc.perform(delete("/api/repos/" + repoId)
                    .header("Authorization", "Bearer " + adminToken));
        }
    }

    /**
     * 在本地镜像仓库的当前基线分支模拟队友新增一次提交，用于测试无冲突合入重验与冲突检测。
     *
     * @param mirrorDir   镜像仓库根目录
     * @param relPath     待修改文件相对路径
     * @param target      待替换原代码段
     * @param replacement 替换后新代码段
     * @param message     模拟队友的提交信息
     * @throws Exception 文件读写或 JGit 提交异常
     */
    private void commitUpstreamChange(Path mirrorDir,
                                      String relPath,
                                      String target,
                                      String replacement,
                                      String message) throws Exception {
        Path file = mirrorDir.resolve(relPath);
        String original = Files.readString(file, StandardCharsets.UTF_8);
        assertThat(original).contains(target);
        Files.writeString(file, original.replace(target, replacement), StandardCharsets.UTF_8);
        try (Git git = Git.open(mirrorDir.toFile())) {
            PersonIdent teammate = new PersonIdent("Teammate", "teammate@helix.local");
            git.add().addFilepattern(relPath).call();
            git.commit().setAuthor(teammate).setCommitter(teammate).setMessage(message).call();
        }
    }

    /**
     * 轮询等待异步维护任务达到目标状态。
     *
     * @param taskId         任务 ID
     * @param expectedStatus 期望目标状态
     * @param timeoutMs      最大等待超时毫秒数
     * @throws InterruptedException 线程休眠中断
     */
    private void awaitStatus(Long taskId, String expectedStatus, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        MaintenanceTask last = null;
        while (System.currentTimeMillis() < deadline) {
            last = taskMapper.selectById(taskId);
            if (last != null && expectedStatus.equals(last.getStatus())) {
                return;
            }
            if (last != null && ("FAILED".equals(last.getStatus()) || "CANCELLED".equals(last.getStatus()))) {
                break;
            }
            Thread.sleep(60L);
        }
        String actual = last != null ? (last.getStatus() + " (err=" + last.getErrorMessage() + ")") : "null";
        assertThat(actual).as("等待任务 #%d 进入状态 %s 超时", taskId, expectedStatus).isEqualTo(expectedStatus);
    }

    /**
     * 登录并提取 JWT 令牌。
     *
     * @param username 用户名
     * @param password 密码
     * @return JWT 字符串
     * @throws Exception 请求异常
     */
    private String loginAndGetToken(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .get("data").get("token").asString();
    }
}
