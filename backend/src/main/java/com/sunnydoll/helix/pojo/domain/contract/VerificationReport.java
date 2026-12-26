package com.sunnydoll.helix.pojo.domain.contract;

import java.util.List;

/**
 * Docker 无网沙箱验证器（SandboxVerifier）输出的结构化编译与测试报告契约。
 *
 * @param compilePassed    Maven {@code test-compile} 编译阶段是否通过
 * @param targetedPassed   定向单元测试阶段是否通过（未执行定向测试时视为 true）
 * @param regressionPassed 全量回归测试阶段是否通过
 * @param allPassed        整轮沙箱验证是否全部通过
 * @param testsRun         执行的测试用例总数
 * @param testsPassed      通过的测试用例数
 * @param testsFailed      失败及出错的测试用例总数
 * @param testsSkipped     跳过的测试用例数
 * @param failures         精简裁剪后的失败用例异常堆栈明细列表
 * @param logTail          Maven 沙箱输出尾部裁剪日志
 * @param durationMs       沙箱验证总耗时（毫秒）
 * @param sandboxError     非业务测试失败导致的容器/超时/基础设施错误说明（正常时为 null）
 */
public record VerificationReport(
        /** Maven 编译阶段是否通过 */
        boolean compilePassed,
        /** 定向单测阶段是否通过 */
        boolean targetedPassed,
        /** 全量回归测试阶段是否通过 */
        boolean regressionPassed,
        /** 整轮沙箱验证是否全部通过 */
        boolean allPassed,
        /** 执行的测试用例总数 */
        int testsRun,
        /** 通过的测试用例数 */
        int testsPassed,
        /** 失败及出错的测试用例总数 */
        int testsFailed,
        /** 跳过的测试用例数 */
        int testsSkipped,
        /** 精简裁剪后的失败用例异常堆栈明细列表 */
        List<TestFailureDetail> failures,
        /** Maven 沙箱输出尾部裁剪日志 */
        String logTail,
        /** 沙箱验证总耗时（毫秒） */
        long durationMs,
        /** 基础设施级沙箱异常说明（无异常时为 null） */
        String sandboxError
) {

    /**
     * 单个失败或报错的 JUnit 测试用例详情。
     *
     * @param testClass     测试类全限定名
     * @param testMethod    测试方法名
     * @param errorType     异常类型名称
     * @param message       断言或异常摘要信息
     * @param stackTrace    裁剪至 80 行以内的关键堆栈文本
     */
    public record TestFailureDetail(
            /** 测试类全限定名 */
            String testClass,
            /** 测试方法名 */
            String testMethod,
            /** 异常类型名称 */
            String errorType,
            /** 断言或异常摘要信息 */
            String message,
            /** 裁剪至 80 行以内的关键堆栈文本 */
            String stackTrace
    ) {
    }
}
