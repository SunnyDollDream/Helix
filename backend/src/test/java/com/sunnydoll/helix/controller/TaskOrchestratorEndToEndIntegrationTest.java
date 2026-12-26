package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.agent.TaskOrchestrator;
import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.mapper.MaintenanceTaskMapper;
import com.sunnydoll.helix.mapper.RepoKeywordMappingMapper;
import com.sunnydoll.helix.mapper.TaskEventLogMapper;
import com.sunnydoll.helix.pojo.domain.contract.VerificationReport;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import com.sunnydoll.helix.pojo.domain.po.RepoKeywordMapping;
import com.sunnydoll.helix.pojo.domain.po.TaskEventLog;
import com.sunnydoll.helix.sandbox.SandboxExecutor;
import com.sunnydoll.helix.service.QueryRewriteService;
import com.sunnydoll.helix.storage.GitRepoStorage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 多 Agent 确定性状态机、高风险人工审批、两轮沙箱自修复、同 Issue 防撞车（C0409）、每日额度拦截（C0429）、
 * SSE 事件日志、Token 终态结算与完工自动学习关键词词表端到端集成测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TaskOrchestratorEndToEndIntegrationTest {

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
    private TaskEventLogMapper eventLogMapper;

    @Autowired
    private RepoKeywordMappingMapper keywordMappingMapper;

    @Autowired
    private GitRepoStorage gitRepoStorage;

    @Autowired
    private QueryRewriteService queryRewriteService;

    @Test
    void fullMultiAgentRepairLifecycleShouldPauseApproveRepairReviewSettleAndLearnGlossary() throws Exception {
        String adminToken = loginAndGetToken("admin", "admin123");

        // 1. 创建一个每日配额仅 100 Token 的普通成员，用于验证终态结算后触发 C0429 超额拦截
        mockMvc.perform(post("/api/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "task_member",
                                  "nickname": "小张",
                                  "password": "password123",
                                  "role": "MEMBER",
                                  "dailyTokenLimit": 100
                                }
                                """))
                .andExpect(status().isOk());
        String memberToken = loginAndGetToken("task_member", "password123");

        // 2. 导入内置演示靶场仓库
        MvcResult importRes = mockMvc.perform(post("/api/repos/import")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"repoUrl": "LOCAL_DEMO", "name": "orchestrator-e2e-demo"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        long repoId = objectMapper.readTree(importRes.getResponse().getContentAsString())
                .get("data").get("id").asLong();

        // 统计沙箱执行轮次：第 1 轮模拟单测失败触发 REPAIRING，第 2 轮模拟全量单测通过
        AtomicInteger sandboxRound = new AtomicInteger(0);
        Long autoRepairTaskId = null;
        Long diagnoseTaskId = null;

        try {
            // 3. 注入按角色返回结构化 JSON 的仿真 ChatModel
            ChatModel stubChatModel = (Prompt prompt) -> {
                String text = prompt.getContents();
                String reply;
                if (text.contains("Code-HyDE Query Rewriter") || text.contains("代码语义查询改写器")) {
                    reply = """
                            ```json
                            {
                              "codeSemanticQuery": "coupon discount exceeds total amount causing negative payable amount",
                              "candidateIdentifiers": ["OrderServiceImpl", "CouponServiceImpl", "createOrder", "redeemCoupon"],
                              "defectHypotheses": [
                                "订单实付金额相减后未校验下限导致负数",
                                "过期优惠券校验抛出的异常类型不正确导致 500"
                              ],
                              "hypotheticalCodeSnippet": "BigDecimal payable = total.subtract(discount);\\nif (payable.compareTo(BigDecimal.ZERO) < 0) { payable = BigDecimal.ZERO; }"
                            }
                            ```
                            """;
                } else if (text.contains("Keyword Glossary Extractor") || text.contains("术语提炼器")) {
                    reply = """
                            ```json
                            {
                              "mappings": [
                                {
                                  "keywords": ["优惠券", "折扣券", "满减券"],
                                  "identifiers": ["Coupon", "CouponServiceImpl", "redeemCoupon", "OrderServiceImpl"]
                                }
                              ]
                            }
                            ```
                            """;
                } else if (text.contains("Coder & Repair Agent") || text.contains("实现与修复 Agent")) {
                    reply = """
                            ```json
                            {
                              "summary": "已修改 OrderServiceImpl 并补充单测",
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
                              "summary": "修复 OrderServiceImpl 负实付金额并补充边界单测",
                              "steps": [
                                {
                                  "order": 1,
                                  "targetFile": "src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java",
                                  "action": "MODIFY",
                                  "description": "当优惠券面额大于总额时实付金额归零"
                                }
                              ],
                              "plannedTestCases": ["testCouponExceedsTotalReturnsZero"],
                              "targetFiles": ["src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java"],
                              "llmSuggestedRiskLevel": "LOW",
                              "riskReason": "单文件低风险逻辑修正"
                            }
                            ```
                            """;
                } else if (text.contains("Diagnosis Agent") || text.contains("诊断分析 Agent")) {
                    reply = """
                            ```json
                            {
                              "rootCauses": ["OrderServiceImpl 未对抵扣后的实付金额做归零下限保护"],
                              "evidences": [
                                {
                                  "filePath": "src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java",
                                  "startLine": 35,
                                  "endLine": 50,
                                  "snippet": "total.subtract(discount)",
                                  "reason": "面额大于总额时产生负实付金额"
                                }
                              ],
                              "suspectCommits": [],
                              "impactedFiles": ["src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java"],
                              "relatedTestFiles": ["src/test/java/com/demo/mall/OrderServiceTest.java"],
                              "confidence": 0.95
                            }
                            ```
                            """;
                } else {
                    reply = """
                            ```json
                            {
                              "overallRating": "APPROVE",
                              "recommendMerge": true,
                              "summary": "补丁精准修复负实付缺陷且回归测试全部通过",
                              "potentialSideEffects": [],
                              "cochangeOmissionWarnings": [],
                              "testCoverageAssessment": "覆盖正常路径与超额抵扣边界"
                            }
                            ```
                            """;
                }
                ChatResponseMetadata meta = ChatResponseMetadata.builder()
                        .usage(new DefaultUsage(60, 40, 100))
                        .build();
                return new ChatResponse(List.of(new Generation(new AssistantMessage(reply))), meta);
            };
            modelRouter.setOverrideChatModel(stubChatModel);

            // 4. 注入仿真沙箱：第 1 轮在工作区写入真实变更并模拟 1 条测试失败，第 2 轮全部通过
            SandboxExecutor stubSandbox = new SandboxExecutor() {
                @Override
                public VerificationReport runVerification(Long taskId,
                                                          String workspaceRelPath,
                                                          Path workspaceHostDir,
                                                          String targetTestPattern) {
                    int r = sandboxRound.incrementAndGet();
                    try {
                        // 在任务隔离工作区写入一处合法注释修改，使 git diff 真实非空，触发完工术语自学习
                        Path pom = workspaceHostDir.resolve("README-HELIX-FIX.txt");
                        Files.writeString(pom, "verified fix round " + r + " for OrderServiceImpl.createOrder\n",
                                StandardCharsets.UTF_8);
                    } catch (Exception ignored) {
                    }
                    if (r == 1) {
                        return new VerificationReport(
                                true, false, false, false,
                                2, 1, 1, 0,
                                List.of(new VerificationReport.TestFailureDetail(
                                        "com.demo.mall.OrderServiceTest",
                                        "testCouponExceedsTotal",
                                        "AssertionFailedError",
                                        "expected 0 but was -10",
                                        "at OrderServiceTest.java:42")),
                                "BUILD FAILURE: 1 test failed", 120L, null);
                    }
                    return new VerificationReport(
                            true, true, true, true,
                            3, 3, 0, 0,
                            List.of(), "BUILD SUCCESS: 3 tests passed", 150L, null);
                }

                @Override
                public void killActiveSandbox(Long taskId) {
                }
            };
            taskOrchestrator.setOverrideSandboxExecutor(stubSandbox);

            // 5. 先由 Admin 发起一条 DIAGNOSE_ONLY 任务（校验仅定位任务不触发词表自动入库）
            MvcResult diagRes = mockMvc.perform(post("/api/tasks")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "repoId": %d,
                                      "title": "仅定位优惠券问题",
                                      "taskType": "DIAGNOSE_ONLY",
                                      "description": "排查优惠券核销报错原因"
                                    }
                                    """.formatted(repoId)))
                    .andExpect(status().isOk())
                    .andReturn();
            diagnoseTaskId = objectMapper.readTree(diagRes.getResponse().getContentAsString())
                    .get("data").get("id").asLong();
            awaitStatus(diagnoseTaskId, "COMPLETED", 10_000);
            assertThat(keywordMappingMapper.selectCount(
                    new LambdaQueryWrapper<RepoKeywordMapping>().eq(RepoKeywordMapping::getRepoId, repoId)))
                    .isZero();

            // 6. 普通成员针对 Issue #1 一键发起 AUTO_REPAIR（强制开启人工确认）
            MvcResult runRes = mockMvc.perform(post("/api/repos/" + repoId + "/issues/1/run")
                            .header("Authorization", "Bearer " + memberToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"taskType": "AUTO_REPAIR", "requireApproval": true}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.issueNumber").value(1))
                    .andReturn();
            autoRepairTaskId = objectMapper.readTree(runRes.getResponse().getContentAsString())
                    .get("data").get("id").asLong();

            // 等待状态机挂起至 WAITING_CONFIRMATION
            awaitStatus(autoRepairTaskId, "WAITING_CONFIRMATION", 10_000);

            // 7. 同 Issue 防撞车拦截校验：在任务未结束时再次发起 Issue #1 应返回 409 + C0409
            mockMvc.perform(post("/api/repos/" + repoId + "/issues/1/run")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"taskType": "AUTO_REPAIR"}
                                    """))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("C0409"))
                    .andExpect(jsonPath("$.data.runningTaskId").value(autoRepairTaskId));

            // 8. 发起人审批通过 -> 自动恢复进入 2 轮沙箱验证（失败修复 -> 通过）-> 独立审查 -> COMPLETED
            mockMvc.perform(post("/api/tasks/" + autoRepairTaskId + "/confirm")
                            .header("Authorization", "Bearer " + memberToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"action": "APPROVE", "comment": "同意按计划修复"}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("00000"));

            awaitStatus(autoRepairTaskId, "COMPLETED", 15_000);

            // 9. 校验任务详情、执行轨迹、2 轮补丁快照、Diff、评审留言与 SSE 事件日志
            MvcResult detailRes = mockMvc.perform(get("/api/tasks/" + autoRepairTaskId)
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                    .andExpect(jsonPath("$.data.currentRound").value(2))
                    .andExpect(jsonPath("$.data.review.overallRating").value("APPROVE"))
                    .andReturn();
            JsonNode detailData = objectMapper.readTree(detailRes.getResponse().getContentAsString()).get("data");
            assertThat(detailData.get("totalTokens").asLong()).isGreaterThan(100L);
            assertThat(detailData.get("llmCallCount").asInt()).isGreaterThanOrEqualTo(5);

            mockMvc.perform(get("/api/tasks/" + autoRepairTaskId + "/snapshots")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(2))
                    .andExpect(jsonPath("$.data[0].testsFailed").value(1))
                    .andExpect(jsonPath("$.data[1].testsFailed").value(0));

            MvcResult tracesRes = mockMvc.perform(get("/api/tasks/" + autoRepairTaskId + "/traces")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andReturn();
            String tracesBody = tracesRes.getResponse().getContentAsString();
            assertThat(tracesBody).contains("QUERY_REWRITER", "DIAGNOSIS", "PLANNER", "CODER_REPAIR", "REVIEWER", "GLOSSARY_EXTRACTOR");

            mockMvc.perform(get("/api/tasks/" + autoRepairTaskId + "/diff")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.unifiedDiff").isNotEmpty());

            // 协作评审留言
            mockMvc.perform(post("/api/tasks/" + autoRepairTaskId + "/comments")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"content": "LGTM，测试覆盖很完整"}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.content").value("LGTM，测试覆盖很完整"));

            // 持久化 SSE 事件日志校验
            List<TaskEventLog> events = eventLogMapper.selectList(
                    new LambdaQueryWrapper<TaskEventLog>().eq(TaskEventLog::getTaskId, autoRepairTaskId));
            assertThat(events).extracting(TaskEventLog::getEventType)
                    .contains("STATE_CHANGED", "AGENT_STARTED", "AGENT_COMPLETED", "HUMAN_CONFIRM_REQUIRED");

            // 10. 验证完工后自动沉淀了仓库自学习关键词映射词簇
            List<RepoKeywordMapping> learned = keywordMappingMapper.selectList(
                    new LambdaQueryWrapper<RepoKeywordMapping>().eq(RepoKeywordMapping::getRepoId, repoId));
            assertThat(learned).hasSize(1);
            assertThat(learned.getFirst().getSourceType()).isEqualTo("AUTO_LEARNED");
            assertThat(learned.getFirst().getSourceTaskId()).isEqualTo(autoRepairTaskId);
            assertThat(learned.getFirst().getKeywordsJson()).contains("优惠券", "满减券");
            assertThat(learned.getFirst().getIdentifiersJson()).contains("CouponServiceImpl", "redeemCoupon");

            // 11. 验证终态结算后普通成员超过 100 Token 配额，再次发起任务应返回 429 + C0429
            mockMvc.perform(post("/api/tasks")
                            .header("Authorization", "Bearer " + memberToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "repoId": %d,
                                      "title": "超额测试任务",
                                      "taskType": "DIAGNOSE_ONLY",
                                      "description": "验证 C0429 额度拦截"
                                    }
                                    """.formatted(repoId)))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("C0429"));
        } finally {
            modelRouter.setOverrideChatModel(null);
            taskOrchestrator.setOverrideSandboxExecutor(null);
            queryRewriteService.clearCache(repoId);
            if (autoRepairTaskId != null) {
                gitRepoStorage.deleteTaskWorkspace(gitRepoStorage.resolveTaskWorkspaceDir("task-" + autoRepairTaskId));
            }
            if (diagnoseTaskId != null) {
                gitRepoStorage.deleteTaskWorkspace(gitRepoStorage.resolveTaskWorkspaceDir("task-" + diagnoseTaskId));
            }
            mockMvc.perform(delete("/api/repos/" + repoId)
                    .header("Authorization", "Bearer " + adminToken));
        }
    }

    /**
     * 轮询等待异步任务达到目标状态（用于确定性集成测试断言）。
     *
     * @param taskId         任务 ID
     * @param expectedStatus 期望状态名
     * @param timeoutMs      最大等待超时毫秒数
     * @throws InterruptedException 线程等待中断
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
     * 登录获取指定账号的 JWT 令牌。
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
