package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.pojo.domain.contract.QueryRewriteResult;
import com.sunnydoll.helix.pojo.domain.contract.RetrievalChannels;
import com.sunnydoll.helix.pojo.model.result.index.HybridSearchHitResult;
import com.sunnydoll.helix.service.CodeRetrievalService;
import com.sunnydoll.helix.service.KeywordGlossaryService;
import com.sunnydoll.helix.service.QueryRewriteService;
import com.sunnydoll.helix.storage.VectorIndexStorage;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 仓库自学习关键词映射表（全簇注入、停用词过滤、交集并集归并）与 Code-HyDE 多查询 RRF 集成测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class KeywordGlossaryAndQueryRewriteIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private KeywordGlossaryService keywordGlossaryService;

    @Autowired
    private QueryRewriteService queryRewriteService;

    @Autowired
    private CodeRetrievalService codeRetrievalService;

    @Autowired
    private ModelRouter modelRouter;

    @Autowired
    private VectorIndexStorage vectorIndexStorage;

    @Test
    void glossaryClusterMergeAndCodeHydeMultiQueryRrfShouldWorkEndToEnd() throws Exception {
        String adminToken = loginAndGetToken("admin", "admin123");

        MvcResult importRes = mockMvc.perform(post("/api/repos/import")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"repoUrl": "LOCAL_DEMO", "name": "glossary-hyde-demo"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        long repoId = objectMapper.readTree(importRes.getResponse().getContentAsString())
                .get("data").get("id").asLong();

        // 记录 R2 多查询实际送入向量库的全部子问句，用于断言 Code-HyDE 假想代码片段被真实检索
        List<String> capturedVectorQueries = new CopyOnWriteArrayList<>();

        try {
            // 1. 人工新增词簇："围栏,栅栏,边界" -> "Fence,Distance,OrderServiceImpl,redeemCoupon"
            MvcResult createRes = mockMvc.perform(post("/api/repos/" + repoId + "/glossary")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "keywords": ["围栏", "栅栏", "边界", "单"],
                                      "identifiers": ["Fence", "Distance", "OrderServiceImpl", "redeemCoupon"]
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("00000"))
                    .andExpect(jsonPath("$.data.sourceType").value("MANUAL"))
                    .andReturn();
            long mappingId = objectMapper.readTree(createRes.getResponse().getContentAsString())
                    .get("data").get("id").asLong();
            // 单字关键词 "单" 必须被过滤
            JsonNode savedKw = objectMapper.readTree(createRes.getResponse().getContentAsString())
                    .get("data").get("keywords");
            assertThat(savedKw).hasSize(3);

            // 2. 自动学习词簇与已有词簇存在交集（"围栏"）：应触发并集归并，同时过滤泛化停用词 String / List / Service
            int mergedCount = keywordGlossaryService.upsertAndMergeClusters(
                    repoId,
                    List.of(new KeywordGlossaryService.KeywordClusterInput(
                            List.of("围栏", "电子围栏", "修复"),
                            List.of("String", "List", "Service", "CouponServiceImpl"))),
                    "AUTO_LEARNED",
                    99L);
            assertThat(mergedCount).isEqualTo(1);

            // 校验归并后仍仅 1 条记录，保留 MANUAL 标记、verifiedCount=2、关键词含"电子围栏"且标识符含 CouponServiceImpl（无 String）
            MvcResult listRes = mockMvc.perform(get("/api/repos/" + repoId + "/glossary")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(1))
                    .andExpect(jsonPath("$.data[0].verifiedCount").value(2))
                    .andExpect(jsonPath("$.data[0].sourceType").value("MANUAL"))
                    .andReturn();
            String listBody = listRes.getResponse().getContentAsString();
            assertThat(listBody).contains("电子围栏", "CouponServiceImpl", "Fence", "Distance");
            assertThat(listBody).doesNotContain("\"String\"", "\"List\"");

            // 3. 命中任一关键词（"边界"）即注入整组全部候选标识符（含离线降级场景）
            modelRouter.setOverrideChatModel(null);
            QueryRewriteResult offlineRewrite = queryRewriteService.rewrite(
                    repoId, "设备在边界外却未触发", RetrievalChannels.allEnabled(), null);
            assertThat(offlineRewrite.rewriteApplied()).isFalse();
            assertThat(offlineRewrite.matchedGlossaryIdentifiers())
                    .contains("Fence", "Distance", "OrderServiceImpl", "redeemCoupon", "CouponServiceImpl");

            // 4. 注入桩 ChatModel 与桩 VectorStore：验证 Code-HyDE 假想代码片段生成 + 多查询 RRF 融合
            ChatModel stubHydeModel = (Prompt prompt) -> {
                String json = """
                        ```json
                        {
                          "codeSemanticQuery": "判断优惠券过期时间与抵扣金额计算 check coupon expiration and order payable amount",
                          "candidateIdentifiers": ["CouponServiceImpl", "OrderServiceImpl", "applyCoupon", "String"],
                          "defectHypotheses": [
                            "过期时间比较方向写反（isBefore 与 isAfter 反转）",
                            "满减抵扣后实付金额未做下限归零校验导致负数",
                            "优惠券为空或状态非法时未抛出业务异常"
                          ],
                          "hypotheticalCodeSnippet": "public BigDecimal redeemCoupon(Coupon coupon, BigDecimal total) {\\n    if (coupon.getExpireTime().isBefore(LocalDateTime.now())) {\\n        throw new IllegalStateException(\\"expired\\");\\n    }\\n    return total.subtract(coupon.getDiscount()).max(BigDecimal.ZERO);\\n}"
                        }
                        ```
                        """;
                ChatResponseMetadata meta = ChatResponseMetadata.builder()
                        .usage(new DefaultUsage(120, 95, 215))
                        .build();
                return new ChatResponse(List.of(new Generation(new AssistantMessage(json))), meta);
            };
            modelRouter.setOverrideChatModel(stubHydeModel);
            queryRewriteService.clearCache(repoId);

            VectorStore recordingStore = new RecordingVectorStore(capturedVectorQueries);
            vectorIndexStorage.setOverrideVectorStoresForTest(recordingStore, recordingStore);

            QueryRewriteResult hydeRewrite = queryRewriteService.rewrite(
                    repoId, "电子围栏优惠券抵扣异常", RetrievalChannels.allEnabled(), null);
            assertThat(hydeRewrite.rewriteApplied()).isTrue();
            assertThat(hydeRewrite.defectHypotheses()).hasSize(3);
            assertThat(hydeRewrite.hypotheticalCodeSnippet()).contains("redeemCoupon", "LocalDateTime.now()");
            // 泛化词 String 应被过滤，同时保留词表注入的 Fence 与模型扩展的 applyCoupon
            assertThat(hydeRewrite.candidateIdentifiers()).contains("Fence", "CouponServiceImpl", "applyCoupon");
            assertThat(hydeRewrite.candidateIdentifiers()).doesNotContain("String");

            // 执行完整四维多查询 RRF 检索：验证原句、语义描述、Code-HyDE 假想代码片段及 3 条假设全部送入 R2 向量库
            List<HybridSearchHitResult> hits = codeRetrievalService.hybridSearch(
                    repoId, "电子围栏优惠券抵扣异常", 8, RetrievalChannels.allEnabled());
            assertThat(hits).isNotEmpty();
            assertThat(hits.getFirst().matchedChannels()).contains("GLOSSARY_INJECTED", "CODE_HYDE_REWRITE");
            assertThat(capturedVectorQueries).hasSizeGreaterThanOrEqualTo(5);
            assertThat(capturedVectorQueries).anyMatch(q -> q.contains("public BigDecimal redeemCoupon"));

            // 5. 验证人工修订与删除词簇 API
            mockMvc.perform(put("/api/repos/" + repoId + "/glossary/" + mappingId)
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"keywords": ["围栏", "边界"], "identifiers": ["FenceService"]}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.identifiers[0]").value("FenceService"));

            mockMvc.perform(delete("/api/repos/" + repoId + "/glossary/" + mappingId)
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("00000"));
        } finally {
            modelRouter.setOverrideChatModel(null);
            vectorIndexStorage.setOverrideVectorStoresForTest(null, null);
            queryRewriteService.clearCache(repoId);
            mockMvc.perform(delete("/api/repos/" + repoId)
                    .header("Authorization", "Bearer " + adminToken));
        }
    }

    /**
     * 轻量记录型桩向量库（用于验证 R2 多查询集合确实包含原句、语义查询、Code-HyDE 假想代码与缺陷假设）。
     */
    private static class RecordingVectorStore implements VectorStore {
        /** 记录每次 similaritySearch 接收到的查询字符串 */
        private final List<String> queries;

        private RecordingVectorStore(List<String> queries) {
            this.queries = queries;
        }

        @Override
        public void add(List<Document> documents) {
        }

        @Override
        public void delete(List<String> idList) {
        }

        @Override
        public void delete(Filter.Expression filterExpression) {
        }

        @Override
        public List<Document> similaritySearch(SearchRequest request) {
            if (request != null && request.getQuery() != null) {
                queries.add(request.getQuery());
            }
            return List.of();
        }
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
