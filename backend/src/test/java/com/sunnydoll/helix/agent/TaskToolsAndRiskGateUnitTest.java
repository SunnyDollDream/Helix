package com.sunnydoll.helix.agent;

import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.pojo.domain.contract.DiagnosisReport;
import com.sunnydoll.helix.sandbox.SurefireReportParser;
import com.sunnydoll.helix.tool.TaskWorkspaceTools;
import com.sunnydoll.helix.util.JsonBlockExtractor;
import com.sunnydoll.helix.util.JsonUtils;
import com.sunnydoll.helix.util.WorkspacePathUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 受限文件锚点替换、JavaParser 写前语法快检、Surefire XML 解析与 JSON 容错提取单元测试。
 */
class TaskToolsAndRiskGateUnitTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void jsonBlockExtractorShouldHandleProseAndFencedJson() {
        String raw = """
                我已排查完源码，结论如下：
                ```json
                {
                  "rootCauses": ["优惠券过期判断写反 {demo}"],
                  "evidences": [
                    {"filePath": "src/main/java/CouponServiceImpl.java", "startLine": 25, "endLine": 30, "snippet": "if (expired)", "reason": "条件反转"}
                  ],
                  "suspectCommits": [],
                  "impactedFiles": ["src/main/java/CouponServiceImpl.java"],
                  "relatedTestFiles": ["src/test/java/CouponServiceTest.java"],
                  "confidence": 0.92
                }
                ```
                """;
        DiagnosisReport report = JsonBlockExtractor.extractAndParse(raw, DiagnosisReport.class);
        assertThat(report.rootCauses()).containsExactly("优惠券过期判断写反 {demo}");
        assertThat(report.evidences()).hasSize(1);
        assertThat(report.confidence()).isEqualTo(0.92);
    }

    @Test
    void replaceCodeShouldMatchAnchorWithLineOffsetAndBlockBrokenJavaSyntax(@TempDir Path tempDir) throws Exception {
        new JsonUtils(objectMapper);
        Path javaFile = tempDir.resolve("src/main/java/Demo.java");
        Files.createDirectories(javaFile.getParent());
        String original = """
                public class Demo {
                    public int add(int a, int b) {
                        return a - b;
                    }
                }
                """;
        Files.writeString(javaFile, original, StandardCharsets.UTF_8);

        TaskWorkspaceTools.CoderWriteWorkspaceTools writeTools = new TaskWorkspaceTools.CoderWriteWorkspaceTools(
                1L, tempDir, null, null);

        // 1. 故意写入缺失分号的非法 Java：JavaParser 语法快检必须拦截且严禁覆盖磁盘原文件
        String badResp = writeTools.replaceCode(
                "src/main/java/Demo.java", 1, 5, "return a - b;", "return a + b");
        JsonNode badNode = objectMapper.readTree(badResp);
        assertThat(badNode.get("success").asBoolean()).isFalse();
        assertThat(badNode.get("syntaxCheckPassed").asBoolean()).isFalse();
        assertThat(Files.readString(javaFile, StandardCharsets.UTF_8)).contains("return a - b;");

        // 2. 故意传入偏移 10 行的行号范围：锚点容错匹配应成功替换并通过 JavaParser 语法快检
        String okResp = writeTools.replaceCode(
                "src/main/java/Demo.java", 12, 15, "return a - b;", "return a + b;");
        JsonNode okNode = objectMapper.readTree(okResp);
        assertThat(okNode.get("success").asBoolean()).isTrue();
        assertThat(okNode.get("syntaxCheckPassed").asBoolean()).isTrue();
        assertThat(Files.readString(javaFile, StandardCharsets.UTF_8)).contains("return a + b;");

        // 3. 路径越权与 .git 访问必须被 WorkspacePathUtils 拒绝
        assertThatThrownBy(() -> WorkspacePathUtils.resolveSafePath(tempDir, "../secret.txt"))
                .isInstanceOf(HelixBaseException.class);
        assertThatThrownBy(() -> WorkspacePathUtils.resolveSafePath(tempDir, ".git/config"))
                .isInstanceOf(HelixBaseException.class);
    }

    @Test
    void surefireReportParserShouldParseCountsAndTrimLongStackTrace(@TempDir Path tempDir) throws Exception {
        Path reportDir = tempDir.resolve("target/surefire-reports");
        Files.createDirectories(reportDir);
        StringBuilder longStack = new StringBuilder();
        for (int i = 1; i <= 120; i++) {
            longStack.append("at com.demo.Class").append(i).append(".m(Class.java:").append(i).append(")\n");
        }
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <testsuite name="com.demo.OrderServiceTest" tests="3" failures="1" errors="0" skipped="0">
                  <testcase classname="com.demo.OrderServiceTest" name="testNormalOrder"/>
                  <testcase classname="com.demo.OrderServiceTest" name="testBoundary"/>
                  <testcase classname="com.demo.OrderServiceTest" name="testCouponExceedTotal">
                    <failure message="expected: 0 but was: -5" type="org.opentest4j.AssertionFailedError">%s</failure>
                  </testcase>
                </testsuite>
                """.formatted(longStack);
        Files.writeString(reportDir.resolve("TEST-com.demo.OrderServiceTest.xml"), xml, StandardCharsets.UTF_8);

        SurefireReportParser.ParsedSurefireSummary summary = SurefireReportParser.parseWorkspace(tempDir);
        assertThat(summary.testsRun()).isEqualTo(3);
        assertThat(summary.testsPassed()).isEqualTo(2);
        assertThat(summary.testsFailed()).isEqualTo(1);
        assertThat(summary.failures()).hasSize(1);
        assertThat(summary.failures().getFirst().testMethod()).isEqualTo("testCouponExceedTotal");
        assertThat(summary.failures().getFirst().stackTrace()).contains("[trimmed 40 lines]");
    }
}
