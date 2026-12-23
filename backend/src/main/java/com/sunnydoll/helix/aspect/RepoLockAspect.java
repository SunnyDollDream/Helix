package com.sunnydoll.helix.aspect;

import com.sunnydoll.helix.annotation.RepoLock;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 仓库并发分段读写锁 AOP 切面：基于 {@link ConcurrentHashMap#compute} 原子引用计数管理按 {@code repoId} 分段的读写锁。
 * 当且仅当持有及等待该仓库锁的线程数归零时自动从 Map 回收，杜绝锁淘汰竞态导致的“新旧两把锁并存”问题。
 */
@Slf4j
@Aspect
@Component
public class RepoLockAspect {

    /** 仓库主键 repoId -> 对应分段读写锁及活跃引用计数条目（由 ConcurrentHashMap.compute 桶锁保证原子回收） */
    private final ConcurrentHashMap<Long, LockEntry> locks = new ConcurrentHashMap<>();
    /** 用于解析 @RepoLock 注解中 repoId 属性的 SpEL 表达式解析器 */
    private final ExpressionParser spelParser = new SpelExpressionParser();
    /** 用于读取切点方法形参名称的参数名发现器 */
    private final ParameterNameDiscoverer nameDiscoverer = new DefaultParameterNameDiscoverer();

    /**
     * 环绕增强：原子递增引用计数获取目标仓库读写锁，退出时可靠解锁并在引用计数归零后自动回收。
     *
     * @param joinPoint 切入点
     * @param repoLock  仓库锁注解元数据
     * @return 目标方法返回值
     * @throws Throwable 目标方法抛出的原始异常
     */
    @Around("@annotation(repoLock)")
    public Object around(ProceedingJoinPoint joinPoint, RepoLock repoLock) throws Throwable {
        Long repoId = resolveRepoId(joinPoint, repoLock.repoId());
        if (repoId == null) {
            throw new IllegalArgumentException("@RepoLock 无法解析有效的 repoId: expression=" + repoLock.repoId());
        }

        LockEntry entry = acquireEntry(repoId);
        Lock lock = repoLock.value() == RepoLock.LockType.WRITE
                ? entry.rwLock.writeLock()
                : entry.rwLock.readLock();

        // 使用 locked 标志位守护 unlock()，防止 lock.lock() 发生异常时误调 unlock() 抛出 IllegalMonitorStateException
        boolean locked = false;
        try {
            lock.lock();
            locked = true;
            return joinPoint.proceed();
        } finally {
            if (locked) {
                lock.unlock();
            }
            // 无论是否成功拿到读写锁，acquireEntry 已递增引用计数，必须在 finally 中成对递减释放
            releaseEntry(repoId);
        }
    }

    /**
     * 查询当前内存中仍被持有或等待的活跃仓库锁数量（用于监控与并发测试验证）。
     *
     * @return 活跃锁条目数
     */
    public int activeLockCount() {
        return locks.size();
    }

    /**
     * 在 ConcurrentHashMap 桶锁保护下原子获取或创建锁条目并递增引用计数。
     *
     * @param repoId 仓库 ID
     * @return 引用计数已递增的锁条目
     */
    LockEntry acquireEntry(Long repoId) {
        // 依赖 ConcurrentHashMap.compute 的桶级互斥锁：保证“读取/创建条目 + refCount++”原子完成，不会与 releaseEntry 淘汰产生竞态
        return locks.compute(repoId, (id, existing) -> {
            LockEntry target = (existing != null) ? existing : new LockEntry();
            target.refCount++;
            return target;
        });
    }

    /**
     * 在 ConcurrentHashMap 桶锁保护下原子递减引用计数，仅当计数归零（既无持锁者也无等待者）时移除条目。
     *
     * @param repoId 仓库 ID
     */
    void releaseEntry(Long repoId) {
        // 只要仍有等待线程（refCount > 0），锁条目就会保留在 Map 中，后续新线程必然拿到同一把 rwLock
        locks.compute(repoId, (id, existing) -> {
            if (existing == null) {
                return null;
            }
            existing.refCount--;
            return existing.refCount <= 0 ? null : existing;
        });
    }

    /**
     * 通过 Spring SpEL 从目标方法实参上下文中解析仓库主键 {@code repoId}。
     *
     * @param joinPoint  切入点（提供方法签名与实参列表）
     * @param expression 注解上的 SpEL 表达式（默认 {@code #repoId}）
     * @return 解析得到的仓库 ID，无法解析时返回 null
     */
    private Long resolveRepoId(ProceedingJoinPoint joinPoint, String expression) {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Method method = signature.getMethod();
        Object[] args = joinPoint.getArgs();
        // 优先使用 Spring 参数名发现器（依赖 -parameters 编译选项），缺失时回退 AspectJ 签名参数名
        String[] paramNames = nameDiscoverer.getParameterNames(method);
        if (paramNames == null) {
            paramNames = signature.getParameterNames();
        }

        EvaluationContext context = new StandardEvaluationContext();
        if (paramNames != null) {
            for (int i = 0; i < Math.min(paramNames.length, args.length); i++) {
                context.setVariable(paramNames[i], args[i]);
            }
        }
        Object value = spelParser.parseExpression(expression).getValue(context);
        if (value instanceof Number num) {
            return num.longValue();
        }
        if (value instanceof String str && !str.isBlank()) {
            return Long.valueOf(str.trim());
        }
        return null;
    }

    /**
     * 单个仓库的分段锁包装条目（受 {@link ConcurrentHashMap#compute} 桶锁保护，无需额外同步）。
     */
    static final class LockEntry {
        /** 仓库专属可重入读写锁 */
        final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();
        /** 当前正在持有或排队等待该锁的线程引用计数 */
        int refCount = 0;
    }
}
