package com.sunnydoll.helix.sandbox;

import com.sunnydoll.helix.pojo.domain.contract.VerificationReport;
import lombok.extern.slf4j.Slf4j;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Maven Surefire 测试报告（{@code target/surefire-reports/TEST-*.xml}）解析工具类。
 * <p>提取精确的用例运行数、通过数、失败/错误数、跳过数与裁剪至 80 行以内的精简异常堆栈。</p>
 */
@Slf4j
public final class SurefireReportParser {

    /** 单条失败用例保留的最大异常堆栈行数 */
    private static final int MAX_STACK_TRACE_LINES = 80;

    private SurefireReportParser() {
    }

    /**
     * Surefire XML 聚合解析结果载体。
     *
     * @param testsRun     执行用例总数
     * @param testsPassed  通过用例数
     * @param testsFailed  失败与出错用例总数
     * @param testsSkipped 跳过用例数
     * @param failures     裁剪后的失败用例详情列表
     */
    public record ParsedSurefireSummary(
            /** 执行用例总数 */
            int testsRun,
            /** 通过用例数 */
            int testsPassed,
            /** 失败与出错用例总数 */
            int testsFailed,
            /** 跳过用例数 */
            int testsSkipped,
            /** 裁剪后的失败用例详情列表 */
            List<VerificationReport.TestFailureDetail> failures
    ) {
    }

    /**
     * 扫描工作区下全部（含多模块子目录）{@code target/surefire-reports/TEST-*.xml} 并汇总测试指标。
     *
     * @param workspaceRoot 任务隔离工作区根目录
     * @return 聚合后的 Surefire 解析结果
     */
    public static ParsedSurefireSummary parseWorkspace(Path workspaceRoot) {
        if (workspaceRoot == null || !Files.isDirectory(workspaceRoot)) {
            return new ParsedSurefireSummary(0, 0, 0, 0, List.of());
        }
        // 累计执行总数、失败与出错总数、跳过总数及失败明细列表
        int totalRun = 0;
        int totalFailed = 0;
        int totalSkipped = 0;
        List<VerificationReport.TestFailureDetail> failures = new ArrayList<>();

        List<Path> reportFiles = findSurefireXmlFiles(workspaceRoot);
        for (Path xmlFile : reportFiles) {
            try {
                Document doc = parseXmlSecurely(xmlFile);
                Element suite = doc.getDocumentElement();
                if (suite == null || !"testsuite".equals(suite.getTagName())) {
                    continue;
                }
                int tests = parseIntAttr(suite, "tests");
                int failCount = parseIntAttr(suite, "failures");
                int errCount = parseIntAttr(suite, "errors");
                int skipped = parseIntAttr(suite, "skipped");
                totalRun += tests;
                totalFailed += (failCount + errCount);
                totalSkipped += skipped;

                NodeList cases = suite.getElementsByTagName("testcase");
                for (int i = 0; i < cases.getLength(); i++) {
                    if (!(cases.item(i) instanceof Element tc)) {
                        continue;
                    }
                    extractFailureFromTestcase(tc, failures);
                }
            } catch (Exception ex) {
                log.warn("解析 Surefire XML 失败: {}, err={}", xmlFile, ex.getMessage());
            }
        }
        int totalPassed = Math.max(0, totalRun - totalFailed - totalSkipped);
        return new ParsedSurefireSummary(totalRun, totalPassed, totalFailed, totalSkipped, failures);
    }

    /**
     * 递归查找工作区内全部 Surefire {@code TEST-*.xml} 报告文件。
     *
     * @param workspaceRoot 工作区根目录
     * @return XML 报告文件路径列表
     */
    private static List<Path> findSurefireXmlFiles(Path workspaceRoot) {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(workspaceRoot)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> {
                        String norm = p.toString().replace('\\', '/');
                        String name = p.getFileName().toString();
                        return norm.contains("/target/surefire-reports/")
                                && name.startsWith("TEST-")
                                && name.endsWith(".xml");
                    })
                    .forEach(files::add);
        } catch (IOException ex) {
            log.warn("遍历 Surefire 报告目录失败: {}", ex.getMessage());
        }
        return files;
    }

    /**
     * 使用禁用 XXE 外部实体的安全 XML 解析器解析单个 Surefire 报告文件。
     *
     * @param xmlFile XML 文件路径
     * @return DOM 文档对象
     * @throws Exception XML 解析异常
     */
    private static Document parseXmlSecurely(Path xmlFile) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(xmlFile.toFile());
    }

    /**
     * 从单个 {@code <testcase>} 节点中提取 {@code <failure>} 或 {@code <error>} 子节点详情。
     *
     * @param testcase 测试用例 XML 元素
     * @param failures 失败详情累加列表
     */
    private static void extractFailureFromTestcase(Element testcase,
                                                   List<VerificationReport.TestFailureDetail> failures) {
        String className = testcase.getAttribute("classname");
        String methodName = testcase.getAttribute("name");
        NodeList failNodes = testcase.getElementsByTagName("failure");
        for (int i = 0; i < failNodes.getLength(); i++) {
            if (failNodes.item(i) instanceof Element el) {
                failures.add(buildFailureDetail(className, methodName, el));
            }
        }
        NodeList errNodes = testcase.getElementsByTagName("error");
        for (int i = 0; i < errNodes.getLength(); i++) {
            if (errNodes.item(i) instanceof Element el) {
                failures.add(buildFailureDetail(className, methodName, el));
            }
        }
    }

    /**
     * 组装单条精简裁剪后的失败详情记录。
     *
     * @param className  测试类全限定名
     * @param methodName 测试方法名
     * @param node       failure 或 error XML 元素
     * @return 结构化失败详情
     */
    private static VerificationReport.TestFailureDetail buildFailureDetail(String className,
                                                                           String methodName,
                                                                           Element node) {
        String type = node.getAttribute("type");
        String msg = node.getAttribute("message");
        String rawStack = node.getTextContent() != null ? node.getTextContent().trim() : "";
        return new VerificationReport.TestFailureDetail(
                className,
                methodName,
                type,
                msg,
                trimStackLines(rawStack, MAX_STACK_TRACE_LINES)
        );
    }

    /**
     * 将异常堆栈按行裁剪至指定最大行数以内。
     *
     * @param stackTrace 原始堆栈文本
     * @param maxLines   最大保留行数
     * @return 裁剪后堆栈文本
     */
    private static String trimStackLines(String stackTrace, int maxLines) {
        if (stackTrace == null || stackTrace.isEmpty()) {
            return "";
        }
        String[] lines = stackTrace.split("\\R");
        if (lines.length <= maxLines) {
            return stackTrace;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < maxLines; i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(lines[i]);
        }
        sb.append("\n...[trimmed ").append(lines.length - maxLines).append(" lines]");
        return sb.toString();
    }

    /**
     * 安全解析 XML 元素整型属性（缺失或非法时回退 0）。
     *
     * @param element XML 元素
     * @param attr    属性名
     * @return 整型值
     */
    private static int parseIntAttr(Element element, String attr) {
        String val = element.getAttribute(attr);
        if (val == null || val.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(val.trim());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }
}
