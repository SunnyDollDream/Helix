package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.aspect.RepoLockAspect;
import com.sunnydoll.helix.mapper.AppSettingMapper;
import com.sunnydoll.helix.pojo.domain.po.AppSetting;
import com.sunnydoll.helix.service.SettingsService;
import org.junit.jupiter.api.Test;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SettingsRepoAndIssueIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AppSettingMapper appSettingMapper;

    @Autowired
    private SettingsService settingsService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RepoLockAspect repoLockAspect;

    @Test
    void settingsEncryptionDemoRepoImportTreeAndIssueBadgesFlow() throws Exception {
        String adminToken = loginAndGetToken("admin", "admin123");

        // 1. Admin updates global settings including GitHub PAT (stored AES-GCM encrypted, returned masked)
        mockMvc.perform(put("/api/settings")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"defaultModelPreset":"FLASH","riskFileThreshold":4,"githubPat":"ghp_SecretToken9876543210"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("00000"))
                .andExpect(jsonPath("$.data.defaultModelPreset").value("FLASH"))
                .andExpect(jsonPath("$.data.riskFileThreshold").value(4))
                .andExpect(jsonPath("$.data.githubPatConfigured").value(true))
                .andExpect(jsonPath("$.data.githubPatMasked").value("ghp_****3210"));

        AppSetting rawPat = appSettingMapper.selectById("github_pat");
        assertThat(rawPat).isNotNull();
        assertThat(rawPat.getEncrypted()).isTrue();
        assertThat(rawPat.getSettingValue()).doesNotContain("SecretToken");
        assertThat(settingsService.getEffectiveGithubPat()).isEqualTo("ghp_SecretToken9876543210");

        // 2. Create a MEMBER account and verify MEMBER cannot update settings or import repo (403)
        MvcResult memberResp = mockMvc.perform(post("/api/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"bob_repo","nickname":"Bob","password":"password123","role":"MEMBER"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        long bobId = objectMapper.readTree(memberResp.getResponse().getContentAsString())
                .path("data").path("id").asLong();
        String memberToken = loginAndGetToken("bob_repo", "password123");

        mockMvc.perform(put("/api/settings")
                        .header("Authorization", "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"riskFileThreshold\":2}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("D0403"));

        mockMvc.perform(post("/api/repos/import")
                        .header("Authorization", "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repoUrl\":\"LOCAL_DEMO\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("D0403"));

        // 3. Admin imports built-in LOCAL_DEMO repository (auto-inits Git history + syncs 3 demo issues)
        MvcResult importResp = mockMvc.perform(post("/api/repos/import")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repoUrl\":\"LOCAL_DEMO\",\"name\":\"mall-demo\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("00000"))
                .andExpect(jsonPath("$.data.name").value("mall-demo"))
                .andExpect(jsonPath("$.data.platformType").value("LOCAL_DEMO"))
                .andExpect(jsonPath("$.data.jdkVersion").value("17"))
                .andExpect(jsonPath("$.data.lastCommitHash").isNotEmpty())
                .andReturn();

        long repoId = objectMapper.readTree(importResp.getResponse().getContentAsString())
                .path("data").path("id").asLong();

        // 4. Member can browse file tree, read valid source files, and is blocked on path traversal
        mockMvc.perform(get("/api/repos/" + repoId + "/tree")
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());

        mockMvc.perform(get("/api/repos/" + repoId + "/file")
                        .header("Authorization", "Bearer " + memberToken)
                        .param("path", "src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").value(org.hamcrest.Matchers.containsString("createOrder")));

        mockMvc.perform(get("/api/repos/" + repoId + "/file")
                        .header("Authorization", "Bearer " + memberToken)
                        .param("path", "../pom.xml"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("D0403"));

        // 5. Simulate Bob having an active task on Issue #1 -> Issue list exposes anti-collision badge
        jdbcTemplate.update("""
                INSERT INTO maintenance_task
                (repo_id, title, task_type, description, issue_number, base_branch, task_branch, workspace_rel_path, status, total_tokens, created_by)
                VALUES (?, 'Fix #1', 'AUTO_REPAIR', 'desc', 1, 'main', 'agent/issue-1', 'task-101', 'IMPLEMENTING', 0, ?)
                """, repoId, bobId);

        mockMvc.perform(get("/api/repos/" + repoId + "/issues")
                        .header("Authorization", "Bearer " + memberToken)
                        .param("state", "open"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[2].issueNumber").value(1))
                .andExpect(jsonPath("$.data[2].activeTask.ownerNickname").value("Bob"))
                .andExpect(jsonPath("$.data[2].activeTask.status").value("IMPLEMENTING"));

        // 6. Admin cleans up repo cleanly and verifies atomic ref-counted locks are auto-evicted to 0
        mockMvc.perform(delete("/api/repos/" + repoId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("00000"));
        assertThat(repoLockAspect.activeLockCount()).isEqualTo(0);
    }

    private String loginAndGetToken(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        return root.path("data").path("token").asString();
    }
}
