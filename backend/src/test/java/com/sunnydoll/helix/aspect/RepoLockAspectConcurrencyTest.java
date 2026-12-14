package com.sunnydoll.helix.aspect;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RepoLockAspectConcurrencyTest {

    @Test
    void referenceCountedEvictionPreventsT2AndT3FromGettingDifferentLocks() throws Exception {
        RepoLockAspect aspect = new RepoLockAspect();
        long repoId = 99L;

        CountDownLatch t1HoldingLock = new CountDownLatch(1);
        CountDownLatch t2QueuedOnSameEntry = new CountDownLatch(1);
        CountDownLatch allowT1Release = new CountDownLatch(1);
        CountDownLatch t1Finished = new CountDownLatch(1);
        CountDownLatch allDone = new CountDownLatch(3);

        AtomicInteger concurrentWriters = new AtomicInteger(0);
        AtomicInteger maxConcurrentWriters = new AtomicInteger(0);
        AtomicReference<RepoLockAspect.LockEntry> entryT1 = new AtomicReference<>();
        AtomicReference<RepoLockAspect.LockEntry> entryT2 = new AtomicReference<>();
        AtomicReference<RepoLockAspect.LockEntry> entryT3 = new AtomicReference<>();

        // T1: acquires write lock and holds it while T2 queues up
        Thread t1 = new Thread(() -> {
            RepoLockAspect.LockEntry e = aspect.acquireEntry(repoId);
            entryT1.set(e);
            e.rwLock.writeLock().lock();
            try {
                t1HoldingLock.countDown();
                allowT1Release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                e.rwLock.writeLock().unlock();
                aspect.releaseEntry(repoId);
                t1Finished.countDown();
                allDone.countDown();
            }
        });

        // T2: acquires entry while T1 holds lock, then blocks waiting on the same rwLock
        Thread t2 = new Thread(() -> {
            try {
                t1HoldingLock.await(5, TimeUnit.SECONDS);
                RepoLockAspect.LockEntry e = aspect.acquireEntry(repoId);
                entryT2.set(e);
                t2QueuedOnSameEntry.countDown();
                e.rwLock.writeLock().lock();
                try {
                    int current = concurrentWriters.incrementAndGet();
                    maxConcurrentWriters.accumulateAndGet(current, Math::max);
                    Thread.sleep(60);
                } finally {
                    concurrentWriters.decrementAndGet();
                    e.rwLock.writeLock().unlock();
                    aspect.releaseEntry(repoId);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                allDone.countDown();
            }
        });

        // T3: arrives right after T1 releases; MUST receive the exact same LockEntry as T2 (not a new lock!)
        Thread t3 = new Thread(() -> {
            try {
                t1Finished.await(5, TimeUnit.SECONDS);
                RepoLockAspect.LockEntry e = aspect.acquireEntry(repoId);
                entryT3.set(e);
                e.rwLock.writeLock().lock();
                try {
                    int current = concurrentWriters.incrementAndGet();
                    maxConcurrentWriters.accumulateAndGet(current, Math::max);
                    Thread.sleep(30);
                } finally {
                    concurrentWriters.decrementAndGet();
                    e.rwLock.writeLock().unlock();
                    aspect.releaseEntry(repoId);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                allDone.countDown();
            }
        });

        t1.start();
        t2.start();
        t3.start();

        assertThat(t2QueuedOnSameEntry.await(5, TimeUnit.SECONDS)).isTrue();
        // Give T2 a brief moment to enter rwLock.writeLock().lock() before T1 releases
        Thread.sleep(30);
        allowT1Release.countDown();

        assertThat(allDone.await(5, TimeUnit.SECONDS)).isTrue();
        // T1, T2, and T3 must all share the exact same LockEntry instance; T2 and T3 never overlap!
        assertThat(entryT2.get()).isSameAs(entryT1.get());
        assertThat(entryT3.get()).isSameAs(entryT2.get());
        assertThat(maxConcurrentWriters.get()).isEqualTo(1);
        // After all threads exit, refCount hits 0 and the entry is automatically evicted
        assertThat(aspect.activeLockCount()).isEqualTo(0);
    }
}
