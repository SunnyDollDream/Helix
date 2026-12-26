package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.agent.TaskOrchestrator;
import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.mapper.EvalRunMapper;
import com.sunnydoll.helix.pojo.domain.contract.VerificationReport;
import com.sunnydoll.helix.pojo.domain.po.EvalRun;
import com.sunnydoll.helix.sandbox.SandboxExecutor;
import com.sunnydoll.helix.service.QueryRewriteService;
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
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 开源基准评测数据集加载、Admin 权限控制、对比实验与消融实验批量调度及 CSV/Markdown 多批次报表导出集成测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EvalRunnerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ModelRouter modelRouter;

    @Autowired
    private TaskOrchestrator taskOrchestrator;

    @Autowired
    private EvalRunMapper evalRunMapper;

    @Autowired
    private QueryRewriteService queryRewriteService;

    @Test
    void benchmarkDatasetsMultiModeRunsAndExportsShouldSucceed() throws Exception {
        String adminToken = loginAndGetToken("admin", "admin123");

        // 创建普通成员用于验证“仅 Admin 可触发评测，MEMBER 可查看与导出报表”
        mockMvc.perform(post("/api/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "eval_member",
                                  "nickname": "评测观察员",
                                  "password": "password123",
                                  "role": "MEMBER",
                                  "dailyTokenLimit": 100000
                                }
                                """))
                .andExpect(status().isOk());
        String memberToken = loginAndGetToken("eval_member", "password123");

        // 1. 校验内置开源评测集 java-maintenance-bench.json 加载 32 条用例
        MvcResult dsRes = mockMvc.perform(get("/api/eval/datasets")
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].datasetPath").value("java-maintenance-bench.json"))
                .andExpect(jsonPath("$.data[0].caseCount").value(32))
                .andReturn();
        assertThat(dsRes.getResponse().getContentAsString()).contains("BENCH-001");

        // 2. 普通成员发起评测批次应返回 403 D0403
        mockMvc.perform(post("/api/eval/runs")
                        .header("Authorization", "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"experimentMode": "OURS", "maxCases": 2}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("D0403"));

        // 3. 导入内置演示靶场用于运行基准评测
        MvcResult importRes = mockMvc.perform(post("/api/repos/import")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"repoUrl": "LOCAL_DEMO", "name": "eval-bench-demo"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        long repoId = objectMapper.readTree(importRes.getResponse().getContentAsString())
                .get("data").get("id").asLong();

        try {
            // 注入仿真 ChatModel 与沙箱
            ChatModel stubChatModel = (Prompt prompt) -> {
                String text = prompt.getContents();
                String reply;
                if (text.contains("Code-HyDE Query Rewriter") || text.contains("代码语义查询改写器")) {
                    reply = """
                            ```json
                            {
                              "codeSemanticQuery": "order checkout coupon discount negative payAmount validation",
                              "candidateIdentifiers": ["OrderServiceImpl", "CouponServiceImpl", "createOrder", "redeemCoupon"],
                              "defectHypotheses": ["未截断负实付金额", "未校验过期优惠券状态"],
                              "hypotheticalCodeSnippet": "BigDecimal payAmount = totalAmount.subtract(discount).max(BigDecimal.ZERO);"
                            }
                            ```
                            """;
                } else if (text.contains("Coder & Repair Agent") || text.contains("实现与修复 Agent")) {
                    reply = """
                            ```json
                            {
                              "summary": "完成单轮或方案修复",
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
                              "summary": "修复核心业务校验并补充单元测试",
                              "steps": [
                                {
                                  "order": 1,
                                  "targetFile": "src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java",
                                  "action": "MODIFY",
                                  "description": "修复边界计算与校验逻辑"
                                }
                              ],
                              "plannedTestCases": ["testBoundaryCase"],
                              "targetFiles": ["src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java"],
                              "llmSuggestedRiskLevel": "LOW",
                              "riskReason": "单文件低风险"
                            }
                            ```
                            """;
                } else if (text.contains("Diagnosis Agent") || text.contains("诊断分析 Agent")) {
                    reply = """
                            ```json
                            {
                              "rootCauses": ["核心服务类缺少边界与状态校验"],
                              "evidences": [
                                {
                                  "filePath": "src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java",
                                  "startLine": 25,
                                  "endLine": 35,
                                  "snippet": "totalAmount.subtract(discount)",
                                  "reason": "边界缺陷证据"
                                }
                              ],
                              "suspectCommits": [],
                              "impactedFiles": ["src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java"],
                              "relatedTestFiles": ["src/test/java/com/demo/mall/service/OrderServiceTest.java"],
                              "confidence": 0.92
                            }
                            ```
                            """;
                } else {
                    reply = """
                            ```json
                            {
                              "overallRating": "APPROVE",
                              "recommendMerge": true,
                              "summary": "审查通过",
                              "potentialSideEffects": [],
                              "cochangeOmissionWarnings": [],
                              "testCoverageAssessment": "覆盖完整"
                            }
                            ```
                            """;
                }
                return new ChatResponse(
                        List.of(new Generation(new AssistantMessage(reply))),
                        ChatResponseMetadata.builder().usage(new DefaultUsage(40, 20, 60)).build());
            };
            modelRouter.setOverrideChatModel(stubChatModel);

            taskOrchestrator.setOverrideSandboxExecutor(new SandboxExecutor() {
                @Override
                public VerificationReport runVerification(Long taskId,
                                                          String workspaceRelPath,
                                                          Path workspaceHostDir,
                                                          String targetTestPattern) {
                    return new VerificationReport(
                            true, true, true, true,
                            3, 3, 0, 0,
                            List.of(), "BUILD SUCCESS", 80L, null);
                }

                @Override
                public void killActiveSandbox(Long taskId) {
                }
            });

            // 4. 依次发起 BASELINE_LLM、ABLATION_NO_HYDE 与 OURS 三组实验（各取前 2 条用例）
            long baselineRunId = startRunAndAwait(adminToken, repoId, "Baseline-1 Smoke", "BASELINE_LLM", 2);
            long ablationRunId = startRunAndAwait(adminToken, repoId, "Ablation-NoHyDE Smoke", "ABLATION_NO_HYDE", 2);
            long oursRunId = startRunAndAwait(adminToken, repoId, "Ours Smoke", "OURS", 2);

            // 5. 普通成员可查询全部批次列表与单批次详情指标
            mockMvc.perform(get("/api/eval/runs")
                            .header("Authorization", "Bearer " + memberToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));

            MvcResult summaryRes = mockMvc.perform(get("/api/eval/runs/" + oursRunId + "/summary")
                            .header("Authorization", "Bearer " + memberToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.run.status").value("COMPLETED"))
                    .andExpect(jsonPath("$.data.run.completedCases").value(2))
                    .andExpect(jsonPath("$.data.run.summary.compilePassRate").value(1.0))
                    .andExpect(jsonPath("$.data.run.summary.testPassRate").value(1.0))
                    .andExpect(jsonPath("$.data.run.summary.taskCompletionRate").value(1.0))
                    .andExpect(jsonPath("$.data.cases.length()").value(2))
                    .andReturn();
            JsonNode oursSummary = objectMapper.readTree(summaryRes.getResponse().getContentAsString())
                    .get("data").get("run").get("summary");
            assertThat(oursSummary.get("fileHitTop5Rate").asDouble()).isGreaterThanOrEqualTo(0.5);
            assertThat(oursSummary.get("totalTokens").asLong()).isGreaterThan(0L);

            // 6. 校验多批次横向对比 CSV 与 Markdown 论文表格导出
            MvcResult csvRes = mockMvc.perform(get("/api/eval/runs/" + oursRunId + "/export")
                            .param("format", "csv")
                            .param("compareRunIds", baselineRunId + "," + ablationRunId)
                            .header("Authorization", "Bearer " + memberToken))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Disposition",
                            "attachment; filename=\"helix-eval-run-" + oursRunId + ".csv\""))
                    .andReturn();
            String csvText = csvRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(csvText).contains("SUMMARY", "OURS", "BASELINE_LLM", "ABLATION_NO_HYDE", "CASE", "BENCH-001", "BENCH-002");

            MvcResult mdRes = mockMvc.perform(get("/api/eval/runs/" + oursRunId + "/export")
                            .param("format", "markdown")
                            .param("compareRunIds", baselineRunId + "," + ablationRunId)
                            .header("Authorization", "Bearer " + memberToken))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Disposition",
                            "attachment; filename=\"helix-eval-run-" + oursRunId + ".md\""))
                    .andReturn();
            String mdText = mdRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(mdText).contains("# Helix 基准评测对比实验报告", "`OURS`", "`BASELINE_LLM`", "`ABLATION_NO_HYDE`", "BENCH-001");
        } finally {
            modelRouter.setOverrideChatModel(null);
            taskOrchestrator.setOverrideSandboxExecutor(null);
            queryRewriteService.clearCache(repoId);
            mockMvc.perform(delete("/api/repos/" + repoId)
                    .header("Authorization", "Bearer " + adminToken));
        }
    }

    /**
     * 发起一次评测批次并轮询等待至 {@code COMPLETED} 终态。
     *
     * @param adminToken     管理员 JWT
     * @param repoId         目标仓库 ID
     * @param name           批次名称
     * @param experimentMode 实验模式
     * @param maxCases       用例数上限
     * @return 已完成的评测批次 ID
     * @throws Exception 请求或等待异常
     */
    private long startRunAndAwait(String adminToken,
                                  long repoId,
                                  String name,
                                  String experimentMode,
                                  int maxCases) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/eval/runs")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "datasetPath": "java-maintenance-bench.json",
                                  "experimentMode": "%s",
                                  "modelPreset": "PRO",
                                  "repoId": %d,
                                  "maxCases": %d
                                }
                                """.formatted(name, experimentMode, repoId, maxCases)))
                .andExpect(status().isOk())
                .andReturn();
        long runId = objectMapper.readTree(res.getResponse().getContentAsString())
                .get("data").get("id").asLong();

        long deadline = System.currentTimeMillis() + 15_000L;
        EvalRun last = null;
        while (System.currentTimeMillis() < deadline) {
            last = evalRunMapper.selectById(runId);
            if (last != null && "COMPLETED".equals(last.getStatus())) {
                return runId;
            }
            if (last != null && "FAILED".equals(last.getStatus())) {
                break;
            }
            Thread.sleep(60L);
        }
        assertThat(last != null ? last.getStatus() : "null")
                .as("等待评测批次 #%d (%s) 完成超时", runId, experimentMode)
                .isEqualTo("COMPLETED");
        return runId;
    }

    /**
     * 登录获取指定账号 JWT 令牌。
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
