package com.sunnydoll.helix.pojo.domain.contract;

import java.util.List;

/**
 * 仓库静态结构与演化索引画像契约（序列化后存储于 {@code code_repository.repo_profile_json}）。
 *
 * @param jdkVersion        从 pom.xml 自动探测的目标 JDK 版本
 * @param springBootVersion 从 pom.xml 探测到的 Spring Boot 版本（未识别时为 null）
 * @param junitVersion      从 pom.xml 探测到的测试框架版本（如 JUnit 5 / JUnit 4 / Unknown）
 * @param modules           Maven 多模块子模块名称列表（单模块仓库为空列表）
 * @param basePackages      主源码目录中识别到的顶层基础包路径列表
 * @param mainJavaFiles     主源码目录（非 test）下的 Java 文件数量
 * @param testJavaFiles     测试源码目录（src/test）下的 Java 文件数量
 * @param totalSymbols      JavaParser 提取的 AST 符号节点总数
 * @param callEdges         静态解析与单实现派发构建的调用边总数
 * @param coreChunkCount    入选核心业务向量切片的方法数量
 * @param scannedCommits    JGit 演进挖掘扫描的有效非合并提交数量
 * @param bugfixCommits     命中的历史缺陷修复（Bugfix）提交数量
 */
public record RepoProfile(
        /** 从 pom.xml 自动探测的目标 JDK 版本 */
        String jdkVersion,
        /** 从 pom.xml 探测到的 Spring Boot 版本（未识别时为 null） */
        String springBootVersion,
        /** 从 pom.xml 探测到的测试框架版本（如 JUnit 5 / JUnit 4 / Unknown） */
        String junitVersion,
        /** Maven 多模块子模块名称列表 */
        List<String> modules,
        /** 主源码目录中识别到的顶层基础包路径列表 */
        List<String> basePackages,
        /** 主源码目录（非 test）下的 Java 文件数量 */
        int mainJavaFiles,
        /** 测试源码目录（src/test）下的 Java 文件数量 */
        int testJavaFiles,
        /** JavaParser 提取的 AST 符号节点总数 */
        int totalSymbols,
        /** 静态解析与单实现派发构建的调用边总数 */
        int callEdges,
        /** 入选核心业务向量切片的方法数量 */
        int coreChunkCount,
        /** JGit 演进挖掘扫描的有效非合并提交数量 */
        int scannedCommits,
        /** 命中的历史缺陷修复（Bugfix）提交数量 */
        int bugfixCommits
) {
}
