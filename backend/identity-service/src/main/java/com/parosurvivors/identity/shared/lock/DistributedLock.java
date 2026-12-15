package com.parosurvivors.identity.shared.lock;

import java.time.Duration;

/** Lock distribuido para schedulers multi-réplica (B9 / ADR D-04 / I8A-08). */
public interface DistributedLock {
    boolean runIfAcquired(String resource, Duration ttl, Runnable task);
}
