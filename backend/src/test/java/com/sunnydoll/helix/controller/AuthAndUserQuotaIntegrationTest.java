package com.sunnydoll.helix.controller;

import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.SysUserMapper;
import com.sunnydoll.helix.pojo.domain.po.SysUser;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.service.QuotaService;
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

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthAndUserQuotaIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SysUserMapper sysUserMapper;

    @Autowired
    private QuotaService quotaService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void fullAuthRoleBoundaryAndTokenQuotaResetFlow() throws Exception {
        // 1. Unauthenticated request is rejected with 401 + ResultEnum.TOKEN_NULL
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("D0500"));

        // 2. Initial bootstrapped Admin can log in
        MvcResult adminLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"admin","password":"admin123"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("00000"))
                .andExpect(jsonPath("$.data.user.role").value("ADMIN"))
                .andReturn();

        String adminToken = extractToken(adminLogin);

        // 3. Admin creates a MEMBER account with 50,000 daily token limit
        MvcResult createdMember = mockMvc.perform(post("/api/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"alice","nickname":"Alice","password":"password123","role":"MEMBER","dailyTokenLimit":50000}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("00000"))
                .andExpect(jsonPath("$.data.username").value("alice"))
                .andExpect(jsonPath("$.data.dailyTokenLimit").value(50000))
                .andReturn();

        long aliceId = objectMapper.readTree(createdMember.getResponse().getContentAsString())
                .path("data").path("id").asLong();

        // 4. Member logs in and gets 403 on Admin-only endpoints
        MvcResult memberLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"alice","password":"password123"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.role").value("MEMBER"))
                .andReturn();

        String memberToken = extractToken(memberLogin);

        mockMvc.perform(get("/api/users")
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("D0403"));

        // 5. Running task does NOT count towards quota until finished
        jdbcTemplate.update("""
                INSERT INTO maintenance_task
                (repo_id, title, task_type, description, base_branch, task_branch, workspace_rel_path, status, total_tokens, created_by, finished_at)
                VALUES (1, 'running task', 'AUTO_REPAIR', 'desc', 'main', 'agent/t1', 'task-1', 'IMPLEMENTING', 80000, ?, NULL)
                """, aliceId);

        SysUser alice = sysUserMapper.selectById(aliceId);
        assertThat(quotaService.getTodayUsedTokens(alice)).isEqualTo(0L);
        quotaService.assertQuotaAvailable(alice);

        // 6. Finished task settles tokens; exceeding daily limit blocks new tasks with C0429
        jdbcTemplate.update("""
                INSERT INTO maintenance_task
                (repo_id, title, task_type, description, base_branch, task_branch, workspace_rel_path, status, total_tokens, created_by, finished_at)
                VALUES (1, 'finished task', 'AUTO_REPAIR', 'desc', 'main', 'agent/t2', 'task-2', 'COMPLETED', 60000, ?, ?)
                """, aliceId, LocalDateTime.now().minusSeconds(2));

        assertThat(quotaService.getTodayUsedTokens(alice)).isEqualTo(60000L);
        assertThatThrownBy(() -> quotaService.assertQuotaAvailable(alice))
                .isInstanceOf(HelixBaseException.class)
                .satisfies(ex -> assertThat(((HelixBaseException) ex).getCode()).isEqualTo(ResultEnum.QUOTA_EXCEEDED));

        // 7. Admin resets Alice's today quota -> immediately restored and logged to activity_log
        mockMvc.perform(post("/api/users/" + aliceId + "/reset-quota")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("00000"))
                .andExpect(jsonPath("$.data.todayUsedTokens").value(0))
                .andExpect(jsonPath("$.data.quotaExceeded").value(false));

        SysUser refreshedAlice = sysUserMapper.selectById(aliceId);
        assertThat(quotaService.getTodayUsedTokens(refreshedAlice)).isEqualTo(0L);
        quotaService.assertQuotaAvailable(refreshedAlice);

        // 8. Activity log records RESET_USER_QUOTA and is visible to team
        mockMvc.perform(get("/api/activities")
                        .header("Authorization", "Bearer " + memberToken)
                        .param("actionType", "RESET_USER_QUOTA"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].actionType").value("RESET_USER_QUOTA"));
    }

    private String extractToken(MvcResult result) throws Exception {
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        return root.path("data").path("token").asString();
    }
}
