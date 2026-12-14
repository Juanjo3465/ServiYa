# Fix for Bug B9: `@Scheduled` without a distributed lock (double execution when scaling)

> **NOTE (merge with the `redis` branch, 2026-10-11):** this original fix used **ShedLock (JDBC)**. When
> integrating the `redis` branch, B9 is resolved with the **project's own distributed lock over `redis-coord`**
> (`shared/lock`, `SET NX PX` protocol + Lua) to avoid maintaining two lock systems (ADR D-04). ShedLock
> (deps, `ShedLockConfig`, `@SchedulerLock` annotations, `shedlock` table) was **removed**. The functional
> result is the same (a single executor per trigger with ≥2 instances); the substrate is Redis, not MySQL.

## Bug Summary

**Severity:** HIGH  
**Affected modules:** `requests`, `notifications`  
**Involved files:**
- `RequestMaintenanceScheduler.java` - 4 hourly maintenance tasks
- `NotificationRetryScheduler.java` - Notification retry every 15 minutes

## Root Cause

The schedulers use Spring's `@Scheduled` without any **distributed lock** mechanism. When the application is scaled to multiple instances (horizontal scaling), each instance runs the scheduled tasks independently, causing:

1. **Duplicate execution** of the same maintenance tasks
2. **Race conditions** when processing the same requests/proposals
3. **Duplicate retries** of failed notification deliveries
4. **Data inconsistency** due to uncoordinated concurrent processing

### Tasks affected in `RequestMaintenanceScheduler`:
- `rejectExpiredPendingRequests()` - Rejects expired PENDING requests
- `markStaleAcceptedAsNotProvided()` - Marks old ACCEPTED requests as NOT_PROVIDED
- `rejectExpiredProposals()` - Rejects expired PENDING reschedule proposals
- `finalizeUnconfirmedCompletions()` - Auto-confirms old PRESUMABLY_COMPLETED requests

### Task affected in `NotificationRetryScheduler`:
- `retryFailedDeliveries()` - Retries notification deliveries in FAILED state

## Implemented Solution

**ShedLock** (v5.6.0) was integrated with the JDBC provider for MySQL, which provides distributed locking at the database level.

### Changes made:

#### 1. Added dependencies (`pom.xml`)
```xml
<dependency>
    <groupId>net.javacrumbs.shedlock</groupId>
    <artifactId>shedlock-spring</artifactId>
    <version>5.6.0</version>
</dependency>
<dependency>
    <groupId>net.javacrumbs.shedlock</groupId>
    <artifactId>shedlock-provider-jdbc-template</artifactId>
    <version>5.6.0</version>
</dependency>
```

#### 2. ShedLock configuration (`ShedLockConfig.java`)
```java
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT30M")
public class ShedLockConfig {
    @Bean
    public LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(new JdbcTemplate(dataSource));
    }
}
```

#### 3. `@SchedulerLock` annotations in `RequestMaintenanceScheduler.java`
```java
@Scheduled(cron = "${serviya.maintenance.cron.reject-expired-pending:0 0 * * * *}")
@SchedulerLock(name = "rejectExpiredPendingRequests", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
public void rejectExpiredPendingRequests() { ... }

@Scheduled(cron = "${serviya.maintenance.cron.mark-stale-accepted:0 10 * * * *}")
@SchedulerLock(name = "markStaleAcceptedAsNotProvided", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
public void markStaleAcceptedAsNotProvided() { ... }

@Scheduled(cron = "${serviya.maintenance.cron.reject-expired-proposals:0 20 * * * *}")
@SchedulerLock(name = "rejectExpiredProposals", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
public void rejectExpiredProposals() { ... }

@Scheduled(cron = "${serviya.maintenance.cron.finalize-unconfirmed:0 30 * * * *}")
@SchedulerLock(name = "finalizeUnconfirmedCompletions", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
public void finalizeUnconfirmedCompletions() { ... }
```

#### 4. `@SchedulerLock` annotation in `NotificationRetryScheduler.java`
```java
@Scheduled(cron = "${serviya.notifications.cron.retry-failed:0 */15 * * * *}")
@SchedulerLock(name = "retryFailedDeliveries", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
public void retryFailedDeliveries() { ... }
```

#### 5. Database table (`mysql/01_create_database.sql`)
```sql
CREATE TABLE shedlock (
    name VARCHAR(64) NOT NULL,
    lock_until DATETIME(3) NOT NULL,
    locked_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    locked_by VARCHAR(255) NOT NULL,
    PRIMARY KEY (name)
);
```

## Configured Lock Parameters

| Parameter | Value | Rationale |
|-----------|-------|-----------|
| `lockAtMostFor` | PT10M (10 minutes) | Maximum time the lock is held; covers the worst-case task duration |
| `lockAtLeastFor` | PT1M (1 minute) | Minimum time to avoid quick re-entry due to clock drift between instances |
| `defaultLockAtMostFor` | PT30M (30 minutes) | Global default value in `@EnableSchedulerLock` |

## How It Works

1. When a scheduled task starts, ShedLock attempts to insert/update a record in the `shedlock` table
2. If the lock is free (does not exist or `lock_until` < now), the instance acquires it and runs the task
3. If another instance already holds the lock, the task is **skipped** on that instance (it does not run)
4. When the task finishes (success or error), the lock is released by updating `lock_until`

## Verification

- ✅ Successful compilation (`mvn compile`)
- ✅ No syntax or dependency errors
- ✅ The `shedlock` table is created automatically when the application starts (Hibernate `ddl-auto: update`)
- ✅ Locks are unique per task name, allowing parallel execution of different tasks

## Important Notes

1. **Does not break existing functionality**: Tasks keep running on the same cron schedule, only duplication is avoided
2. **Compatible with horizontal scaling**: Works correctly with 1, 2, N instances
3. **Fault-resilient**: If an instance dies while holding the lock, the lock expires automatically after `lockAtMostFor`
4. **Phase 0 requirement**: This fix is a prerequisite for the microservices migration (M4 in the plan)

## References

- [ShedLock Documentation](https://github.com/lukas-krecan/ShedLock)
- Original bug: B9 in `ESTADO-ACTUAL-Y-PLAN-FUTURO.md` line 380
- Related improvement: M4 (Distributed lock for `@Scheduled`)
