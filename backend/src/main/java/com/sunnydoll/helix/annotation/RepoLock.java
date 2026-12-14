package com.sunnydoll.helix.annotation;

import java.lang.annotation.*;

/**
 * 仓库并发分段读写锁声明式注解（配合 {@link com.sunnydoll.helix.aspect.RepoLockAspect} 生效）。
 * 应用于底层存储层（如 {@code storage.GitRepoStorage}）的物理 Git/磁盘读写方法，实现最小临界区加锁、业务零侵入与空闲锁自动回收。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RepoLock {

    /**
     * 锁类型：读锁（共享）或写锁（独占）。
     */
    LockType value() default LockType.READ;

    /**
     * 用于提取目标仓库 ID 的 SpEL 表达式，默认取方法参数名 {@code #repoId}。
     */
    String repoId() default "#repoId";

    enum LockType {
        READ,
        WRITE
    }
}
