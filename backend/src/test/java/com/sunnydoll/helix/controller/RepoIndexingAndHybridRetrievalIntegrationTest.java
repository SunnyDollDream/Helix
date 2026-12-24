package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.aspect.RepoLockAspect;
import com.sunnydoll.helix.pojo.domain.contract.RetrievalChannels;
import com.sunnydoll.helix.pojo.model.result.index.HybridSearchHitResult;
import com.sunnydoll.helix.pojo.model.result.index.SimilarFixCommitResult;
import com.sunnydoll.helix.service.CodeRetrievalService;
import com.sunnydoll.helix.storage.VectorIndexStorage;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.PersonIdent;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RepoIndexingAndHybridRetrievalIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CodeRetrievalService codeRetrievalService;

    @Autowired
    private VectorIndexStorage vectorIndexStorage;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RepoLockAspect repoLockAspect;

    @Test
    void fullDualHelixIndexingCallGraphEvolutionHybridSearchAndCleanup() throws Exception {
        String adminToken = loginAndGetToken("admin", "admin123");

        // 创建普通成员账号用于校验 /reindex 仅限 ADMIN 的权限边界
        mockMvc.perform(post("/api/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"member_idx","nickname":"IdxMember","password":"password123","role":"MEMBER"}
                                """))
                .andExpect(status().isOk());
        String memberToken = loginAndGetToken("member_idx", "password123");

        // 1. Admin 导入内置 LOCAL_DEMO 靶场 -> 自动完成双螺旋代码索引（indexStatus = READY，symbolCount > 0）
        MvcResult importResp = mockMvc.perform(post("/api/repos/import")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repoUrl\":\"LOCAL_DEMO\",\"name\":\"helix-demo-index\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("00000"))
                .andExpect(jsonPath("$.data.indexStatus").value("READY"))
                .andExpect(jsonPath("$.data.symbolCount").isNumber())
                .andReturn();
        JsonNode importData = objectMapper.readTree(importResp.getResponse().getContentAsString()).path("data");
        long repoId = importData.path("id").asLong();
        assertThat(importData.path("symbolCount").asInt()).isGreaterThan(15);

        // 2. MEMBER 尝试调用 /reindex 必须返回 403；ADMIN 调用 /reindex 成功并返回完整画像与统计
        mockMvc.perform(post("/api/repos/" + repoId + "/reindex")
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("D0403"));

        MvcResult reindexResp = mockMvc.perform(post("/api/repos/" + repoId + "/reindex")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("00000"))
                .andExpect(jsonPath("$.data.indexStatus").value("READY"))
                .andExpect(jsonPath("$.data.repoProfile.jdkVersion").value("17"))
                .andExpect(jsonPath("$.data.repoProfile.scannedCommits").value(3))
                .andExpect(jsonPath("$.data.repoProfile.bugfixCommits").value(1))
                .andReturn();
        JsonNode reindexData = objectMapper.readTree(reindexResp.getResponse().getContentAsString()).path("data");
        assertThat(reindexData.path("callEdgeCount").asInt()).isGreaterThan(0);
        assertThat(reindexData.path("cochangePairCount").asInt()).isGreaterThan(0);
        assertThat(reindexData.path("evolutionFileCount").asInt()).isGreaterThan(0);
        assertThat(reindexData.path("fixHistoryChunkCount").asInt()).isEqualTo(1);

        // 校验 /profile 端点可读且包含 com.demo.mall 基础包
        mockMvc.perform(get("/api/repos/" + repoId + "/profile")
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.basePackages[0]").value("com.demo.mall"));

        // 3. 校验 Spring 单实现派发静态调用图（OrderController -> OrderServiceImpl -> CouponServiceImpl）
        MvcResult symbolsResp = mockMvc.perform(get("/api/repos/" + repoId + "/symbols")
                        .header("Authorization", "Bearer " + memberToken)
                        .param("query", "createOrder"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode symbolsArr = objectMapper.readTree(symbolsResp.getResponse().getContentAsString()).path("data");

        JsonNode controllerCreateOrder = findSymbolNode(symbolsArr, "OrderController", "createOrder");
        assertThat(controllerCreateOrder).isNotNull();
        assertThat(hasCallEdge(controllerCreateOrder.path("outgoingCalls"), "OrderServiceImpl", "createOrder", "IMPL_DISPATCH"))
                .isTrue();

        JsonNode implCreateOrder = findSymbolNode(symbolsArr, "OrderServiceImpl", "createOrder");
        assertThat(implCreateOrder).isNotNull();
        assertThat(hasCallEdge(implCreateOrder.path("outgoingCalls"), "CouponServiceImpl", "redeemCoupon", "IMPL_DISPATCH"))
                .isTrue();
        assertThat(hasCallEdge(implCreateOrder.path("incomingCallers"), "OrderController", "createOrder", "IMPL_DISPATCH"))
                .isTrue();

        // 4. 校验 Git 共变关系图与文件演进热点（Commit 3 中 OrderServiceImpl 与 CouponServiceImpl 共变，置信度 1.0）
        MvcResult cochangeResp = mockMvc.perform(get("/api/repos/" + repoId + "/evolution/cochange")
                        .header("Authorization", "Bearer " + memberToken)
                        .param("path", "src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode cochangeArr = objectMapper.readTree(cochangeResp.getResponse().getContentAsString()).path("data");
        boolean foundCouponCochange = false;
        for (JsonNode item : cochangeArr) {
            if ("src/main/java/com/demo/mall/service/impl/CouponServiceImpl.java".equals(item.path("relatedFile").asString())) {
                assertThat(item.path("cochangeCount").asInt()).isGreaterThanOrEqualTo(1);
                assertThat(item.path("confidence").asDouble()).isEqualTo(1.0);
                foundCouponCochange = true;
            }
        }
        assertThat(foundCouponCochange).isTrue();

        Integer userServiceBugfixCount = jdbcTemplate.queryForObject(
                "SELECT bugfix_count FROM code_file_evolution WHERE repo_id = ? AND file_path = ?",
                Integer.class, repoId, "src/main/java/com/demo/mall/service/impl/UserServiceImpl.java");
        assertThat(userServiceBugfixCount).isEqualTo(1);

        // 5. 校验 Git Blame 行区间溯源与路径穿越防护
        mockMvc.perform(get("/api/repos/" + repoId + "/evolution/blame")
                        .header("Authorization", "Bearer " + memberToken)
                        .param("path", "src/main/java/com/demo/mall/service/impl/UserServiceImpl.java")
                        .param("startLine", "1")
                        .param("endLine", "25"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].author").value("Bob"))
                .andExpect(jsonPath("$.data[0].commitMessage")
                        .value(org.hamcrest.Matchers.containsString("fix(user): validate blank username")));

        mockMvc.perform(get("/api/repos/" + repoId + "/evolution/blame")
                        .header("Authorization", "Bearer " + memberToken)
                        .param("path", "../pom.xml"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("D0403"));

        // 6. 校验四维 RRF 混合检索（REST + 通道标签 + 消融开关）
        MvcResult hybridResp = mockMvc.perform(get("/api/repos/" + repoId + "/search/hybrid")
                        .header("Authorization", "Bearer " + memberToken)
                        .param("query", "createOrder coupon negative amount")
                        .param("topK", "6"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode hybridArr = objectMapper.readTree(hybridResp.getResponse().getContentAsString()).path("data");
        assertThat(hybridArr.size()).isGreaterThanOrEqualTo(2);

        Set<String> allChannelsObserved = new HashSet<>();
        boolean hitOrderCreate = false;
        boolean hitCouponRedeem = false;
        for (JsonNode hit : hybridArr) {
            if ("OrderServiceImpl".equals(hit.path("className").asString())
                    && "createOrder".equals(hit.path("symbolName").asString())) {
                hitOrderCreate = true;
            }
            if ("CouponServiceImpl".equals(hit.path("className").asString())
                    && "redeemCoupon".equals(hit.path("symbolName").asString())) {
                hitCouponRedeem = true;
            }
            for (JsonNode ch : hit.path("matchedChannels")) {
                allChannelsObserved.add(ch.asString());
            }
        }
        assertThat(hitOrderCreate).isTrue();
        assertThat(hitCouponRedeem).isTrue();
        assertThat(allChannelsObserved).contains("R1_SYMBOL_KEYWORD", "R3_CALL_GRAPH", "R4_GIT_COCHANGE");

        // 消融实验开关校验：仅开启 R1 时不应出现 R3_CALL_GRAPH 或 R4_GIT_COCHANGE
        List<HybridSearchHitResult> r1Only = codeRetrievalService.hybridSearch(
                repoId, "createOrder", 10, new RetrievalChannels(true, false, false, false));
        assertThat(r1Only).isNotEmpty();
        assertThat(r1Only).allSatisfy(hit ->
                assertThat(hit.matchedChannels()).containsOnly("R1_SYMBOL_KEYWORD"));

        // 7. 校验 Commit-as-Memory 离线历史修复经验检索
        List<SimilarFixCommitResult> similarFixes = codeRetrievalService.searchSimilarFixCommits(
                repoId, "blank username BusinessException", 3);
        assertThat(similarFixes).isNotEmpty();
        assertThat(similarFixes.get(0).commitMessage()).contains("fix(user): validate blank username");
        assertThat(similarFixes.get(0).diffSummary()).contains("BusinessException");

        // 8. 注入内存 VectorStore 替身校验 R2 语义向量通道融合及按 repoId 严格隔离
        InMemoryTestVectorStore codeStub = new InMemoryTestVectorStore();
        InMemoryTestVectorStore fixStub = new InMemoryTestVectorStore();
        try {
            vectorIndexStorage.setOverrideVectorStoresForTest(codeStub, fixStub);
            // 预先写入一条其他仓库（repoId=999999）的干扰向量，验证检索与重索引按 repoId 严格隔离
            codeStub.add(List.of(new Document(
                    UUID.randomUUID().toString(),
                    "discount coupon redeemCoupon createOrder",
                    Map.of("repoId", 999999L, "symbolId", 999999L, "filePath", "OtherRepo.java",
                            "className", "OtherRepo", "methodName", "redeemCoupon",
                            "signature", "redeemCoupon()", "startLine", 1, "endLine", 10))));

            mockMvc.perform(post("/api/repos/" + repoId + "/reindex")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.vectorIndexed").value(true));

            List<HybridSearchHitResult> fullFourDim = codeRetrievalService.hybridSearch(
                    repoId, "redeemCoupon discount coupon", 6, RetrievalChannels.allEnabled());
            assertThat(fullFourDim).anyMatch(hit -> hit.matchedChannels().contains("R2_VECTOR"));
            assertThat(fullFourDim).noneMatch(hit -> "OtherRepo.java".equals(hit.filePath()));
            // 干扰仓库的数据不受当前 repoId 重建清理影响
            assertThat(codeStub.countByRepoId(999999L)).isEqualTo(1);
            assertThat(codeStub.countByRepoId(repoId)).isGreaterThan(0);

            // 9. 删除仓库并校验全部索引表、向量及原子引用计数锁完全清理归零
            mockMvc.perform(delete("/api/repos/" + repoId)
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk());
            assertThat(codeStub.countByRepoId(repoId)).isEqualTo(0);
            assertThat(codeStub.countByRepoId(999999L)).isEqualTo(1);
        } finally {
            vectorIndexStorage.setOverrideVectorStoresForTest(null, null);
        }

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM code_symbol_node WHERE repo_id = ?", Integer.class, repoId)).isEqualTo(0);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM code_call_edge WHERE repo_id = ?", Integer.class, repoId)).isEqualTo(0);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM code_git_cochange WHERE repo_id = ?", Integer.class, repoId)).isEqualTo(0);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM code_file_evolution WHERE repo_id = ?", Integer.class, repoId)).isEqualTo(0);
        assertThat(repoLockAspect.activeLockCount()).isEqualTo(0);
    }

    @Test
    void threeLayerBugfixCommitDetectionWithIssueLabelAndDiffHeuristics() throws Exception {
        String adminToken = loginAndGetToken("admin", "admin123");

        // 1. 导入内置靶场，基线 3 次提交中仅 Commit 2 命中第一层正则（bugfixCommits == 1）
        MvcResult importResp = mockMvc.perform(post("/api/repos/import")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repoUrl\":\"LOCAL_DEMO\",\"name\":\"helix-demo-3layer-bugfix\"}"))
                .andExpect(status().isOk())
                .andReturn();
        long repoId = objectMapper.readTree(importResp.getResponse().getContentAsString())
                .path("data").path("id").asLong();

        try {
            String localBasePath = jdbcTemplate.queryForObject(
                    "SELECT local_base_path FROM code_repository WHERE id = ?", String.class, repoId);
            Path mirrorDir = Path.of(localBasePath);

            // 2. 向本地镜像追加 6 条模拟提交，全面验证三层正向命中与第一层/第三层负向降噪过滤
            try (Git git = Git.open(mirrorDir.toFile())) {
                PersonIdent dev = new PersonIdent("Charlie", "charlie@helix.local");

                // Commit D（第一层中文词库命中）：普通字符串改动（不触发第三层），通过中文“修复”命中第一层
                Path orderServiceImpl = mirrorDir.resolve("src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java");
                String orderSvcSrc = Files.readString(orderServiceImpl, StandardCharsets.UTF_8);
                String patchedOrderSvc = orderSvcSrc.replace("\"Order#\"", "\"Order-\"");
                Files.writeString(orderServiceImpl, patchedOrderSvc, StandardCharsets.UTF_8);
                git.add().addFilepattern("src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java").call();
                git.commit().setAuthor(dev).setCommitter(dev).setMessage("修复订单详情编号拼接格式错误").call();

                // Commit E1（第一层负向降噪：docs: fix typo + 纯注释行）-> 不应被误判为 Bugfix
                Path orderRepo = mirrorDir.resolve("src/main/java/com/demo/mall/repository/OrderRepository.java");
                String repoSrc = Files.readString(orderRepo, StandardCharsets.UTF_8);
                Files.writeString(orderRepo, repoSrc + "\n// fix comment typo in repository\n", StandardCharsets.UTF_8);
                git.add().addFilepattern("src/main/java/com/demo/mall/repository/OrderRepository.java").call();
                git.commit().setAuthor(dev).setCommitter(dev).setMessage("docs: fix typo in repository comment").call();

                // Commit E2（第一层负向降噪：仅改动 src/test 测试夹具且含“修复”）-> 不应被误判为业务 Bugfix
                Path orderServiceTest = mirrorDir.resolve("src/test/java/com/demo/mall/service/OrderServiceTest.java");
                String testSrc = Files.readString(orderServiceTest, StandardCharsets.UTF_8);
                String touchedTestSrc = testSrc.replace("SAVE20", "SAVE20");
                Files.writeString(orderServiceTest, touchedTestSrc.replace("assertNotNull(order.getId());",
                        "assertNotNull(order.getId());\n        assertNotNull(order.getPayAmount());"), StandardCharsets.UTF_8);
                git.add().addFilepattern("src/test/java/com/demo/mall/service/OrderServiceTest.java").call();
                git.commit().setAuthor(dev).setCommitter(dev).setMessage("修复订单测试夹具断言").call();

                // Commit A（第二层兜底）：无修复关键字、无防御代码/条件修正/测试变动，但关联带 bug 标签的 Issue #1
                Path orderController = mirrorDir.resolve("src/main/java/com/demo/mall/controller/OrderController.java");
                String ctrlSrc = Files.readString(orderController, StandardCharsets.UTF_8);
                String patchedCtrl = ctrlSrc.replace(
                        "return orderService.createOrder(userId, totalAmount, couponCode);",
                        "Order created = orderService.createOrder(userId, totalAmount, couponCode);\n        return created;");
                Files.writeString(orderController, patchedCtrl, StandardCharsets.UTF_8);
                git.add().addFilepattern("src/main/java/com/demo/mall/controller/OrderController.java").call();
                git.commit().setAuthor(dev).setCommitter(dev).setMessage("update order entry (#1)").call();

                // Commit B（第三层兜底）：中文随性提交且无 Issue 编号，但修改已有业务类并新增判空与异常抛出防御代码
                Path couponImpl = mirrorDir.resolve("src/main/java/com/demo/mall/service/impl/CouponServiceImpl.java");
                String couponSrc = Files.readString(couponImpl, StandardCharsets.UTF_8);
                String patchedCouponSrc = couponSrc.replace(
                        "Coupon coupon = couponStore.get(couponCode);",
                        "if (couponCode == null || couponCode.isBlank()) {\n"
                                + "            throw new BusinessException(400, \"优惠券编码不能为空\");\n"
                                + "        }\n"
                                + "        Coupon coupon = couponStore.get(couponCode);");
                Files.writeString(couponImpl, patchedCouponSrc, StandardCharsets.UTF_8);
                git.add().addFilepattern("src/main/java/com/demo/mall/service/impl/CouponServiceImpl.java").call();
                git.commit().setAuthor(dev).setCommitter(dev).setMessage("调整优惠券核销入参判断").call();

                // Commit C（第三层负样本对照）：无关键字、无 Issue 引用、无防御性代码/条件修正/测试改动 -> 不应被误判为 Bugfix
                String repoSrcAfterE1 = Files.readString(orderRepo, StandardCharsets.UTF_8);
                String touchedRepoSrc = repoSrcAfterE1.replace(
                        "return saved;",
                        "int currentSize = store.size();\n        return saved;");
                Files.writeString(orderRepo, touchedRepoSrc, StandardCharsets.UTF_8);
                git.add().addFilepattern("src/main/java/com/demo/mall/repository/OrderRepository.java").call();
                git.commit().setAuthor(dev).setCommitter(dev).setMessage("日常代码微调").call();
            }

            // 3. 触发重建索引并校验三层判定计数与文件级 bugfix_count
            // 共 9 条提交：基线 3 条（1 条英文 fix）+ 新增 6 条（D 第一层中文 + A 第二层 Issue 标签 + B 第三层结构启发；E1/E2/C 均排除）
            mockMvc.perform(post("/api/repos/" + repoId + "/reindex")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.repoProfile.scannedCommits").value(9))
                    .andExpect(jsonPath("$.data.repoProfile.bugfixCommits").value(4))
                    .andExpect(jsonPath("$.data.fixHistoryChunkCount").value(4));

            Integer orderSvcBugfix = jdbcTemplate.queryForObject(
                    "SELECT bugfix_count FROM code_file_evolution WHERE repo_id = ? AND file_path = ?",
                    Integer.class, repoId, "src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java");
            Integer ctrlBugfix = jdbcTemplate.queryForObject(
                    "SELECT bugfix_count FROM code_file_evolution WHERE repo_id = ? AND file_path = ?",
                    Integer.class, repoId, "src/main/java/com/demo/mall/controller/OrderController.java");
            Integer couponBugfix = jdbcTemplate.queryForObject(
                    "SELECT bugfix_count FROM code_file_evolution WHERE repo_id = ? AND file_path = ?",
                    Integer.class, repoId, "src/main/java/com/demo/mall/service/impl/CouponServiceImpl.java");
            Integer repoBugfix = jdbcTemplate.queryForObject(
                    "SELECT bugfix_count FROM code_file_evolution WHERE repo_id = ? AND file_path = ?",
                    Integer.class, repoId, "src/main/java/com/demo/mall/repository/OrderRepository.java");
            Integer orderTestBugfix = jdbcTemplate.queryForObject(
                    "SELECT bugfix_count FROM code_file_evolution WHERE repo_id = ? AND file_path = ?",
                    Integer.class, repoId, "src/test/java/com/demo/mall/service/OrderServiceTest.java");

            assertThat(orderSvcBugfix).isEqualTo(1);
            assertThat(ctrlBugfix).isEqualTo(1);
            assertThat(couponBugfix).isEqualTo(1);
            assertThat(repoBugfix).isEqualTo(0);
            assertThat(orderTestBugfix).isEqualTo(0);

            // 4. 校验经第三层兜底识别的 Commit B 同样写入 Commit-as-Memory 并可被检索召回
            List<SimilarFixCommitResult> recalled = codeRetrievalService.searchSimilarFixCommits(
                    repoId, "调整优惠券核销 BusinessException", 5);
            assertThat(recalled).anySatisfy(item -> {
                assertThat(item.commitMessage()).contains("调整优惠券核销入参判断");
                assertThat(item.diffSummary()).contains("BusinessException");
            });
        } finally {
            mockMvc.perform(delete("/api/repos/" + repoId)
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk());
        }
    }

    private JsonNode findSymbolNode(JsonNode array, String className, String symbolName) {
        for (JsonNode node : array) {
            if (className.equals(node.path("className").asString())
                    && symbolName.equals(node.path("symbolName").asString())) {
                return node;
            }
        }
        return null;
    }

    private boolean hasCallEdge(JsonNode edges, String className, String symbolName, String edgeType) {
        for (JsonNode e : edges) {
            if (className.equals(e.path("className").asString())
                    && symbolName.equals(e.path("symbolName").asString())
                    && edgeType.equals(e.path("edgeType").asString())) {
                return true;
            }
        }
        return false;
    }

    private String loginAndGetToken(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("token").asString();
    }

    /**
     * 轻量内存版 Spring AI VectorStore 测试替身，用于离线验证 R2 通道融合、UUID ID 校验与按 repoId 过滤删除。
     */
    private static final class InMemoryTestVectorStore implements VectorStore {

        private final Map<String, Document> store = new ConcurrentHashMap<>();

        @Override
        public void add(List<Document> documents) {
            for (Document doc : documents) {
                // 校验每个文档 ID 均为合法 UUID（模拟 Qdrant 严格校验）
                UUID.fromString(doc.getId());
                store.put(doc.getId(), doc);
            }
        }

        @Override
        public void delete(List<String> idList) {
            for (String id : idList) {
                store.remove(id);
            }
        }

        @Override
        public void delete(Filter.Expression filterExpression) {
            Long targetRepoId = extractRepoIdFromEqFilter(filterExpression);
            if (targetRepoId == null) {
                return;
            }
            store.entrySet().removeIf(e -> Objects.equals(targetRepoId, e.getValue().getMetadata().get("repoId")));
        }

        @Override
        public List<Document> similaritySearch(SearchRequest request) {
            Long targetRepoId = extractRepoIdFromEqFilter(request.getFilterExpression());
            String[] terms = request.getQuery().toLowerCase(Locale.ROOT).split("[^a-z0-9_]+");
            record ScoredDoc(Document doc, double score) {
            }
            List<ScoredDoc> matches = new ArrayList<>();
            for (Document doc : store.values()) {
                if (targetRepoId != null && !Objects.equals(targetRepoId, doc.getMetadata().get("repoId"))) {
                    continue;
                }
                String text = doc.getText() != null ? doc.getText().toLowerCase(Locale.ROOT) : "";
                int hits = 0;
                for (String t : terms) {
                    if (t.length() >= 2 && text.contains(t)) {
                        hits++;
                    }
                }
                if (hits > 0) {
                    double score = (double) hits / Math.max(1, terms.length);
                    Document withScore = Document.builder()
                            .id(doc.getId())
                            .text(doc.getText())
                            .metadata(doc.getMetadata())
                            .score(score)
                            .build();
                    matches.add(new ScoredDoc(withScore, score));
                }
            }
            return matches.stream()
                    .sorted(Comparator.comparingDouble(ScoredDoc::score).reversed())
                    .limit(request.getTopK())
                    .map(ScoredDoc::doc)
                    .toList();
        }

        long countByRepoId(Long repoId) {
            return store.values().stream()
                    .filter(d -> Objects.equals(repoId, d.getMetadata().get("repoId")))
                    .count();
        }

        private Long extractRepoIdFromEqFilter(Filter.Expression expr) {
            if (expr == null) {
                return null;
            }
            if (expr.type() == Filter.ExpressionType.EQ
                    && expr.left() instanceof Filter.Key key
                    && "repoId".equals(key.key())
                    && expr.right() instanceof Filter.Value val
                    && val.value() instanceof Number num) {
                return num.longValue();
            }
            return null;
        }
    }
}
