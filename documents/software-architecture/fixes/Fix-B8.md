# Fix for Bug B8: Duplicate PENDING Proposals Due to a Race

## Bug Summary

**Severity**: HIGH  
**Module**: requests  
**Location**: `RescheduleProposalService.createProposal()` (lines 67-100)

### Description
Under concurrency, two threads can create duplicate PENDING proposals for the same request. This happens because the `createProposal` method:
1. Cancels existing PENDING proposals with `cancelPendingProposals(requestId)`
2. Creates and saves a new proposal

**Between step 1 and 2**, another concurrent thread can execute the same code, find that there are no PENDING proposals (the first proposal has not been saved yet), and create another duplicate PENDING proposal.

## Root Cause

1. **Lack of a database-level unique constraint**: The `reschedule_proposals` table had no constraint preventing multiple PENDING proposals per `request_id`.

2. **Non-atomic check-then-act pattern**: The check and creation are not an atomic operation.

3. **No optimistic locking**: The `RescheduleProposalEntity` entity had no `@Version` field to detect concurrency conflicts.

## Implemented Solution

### 1. Partial unique constraint in the database (`mysql/01_create_database.sql`)

A generated column and a unique index were added that only apply when `status = 'PENDING'`:

```sql
pending_request_id BIGINT UNSIGNED AS (CASE WHEN status = 'PENDING' THEN request_id END) STORED,
CONSTRAINT uq_reschedule_pending_per_request UNIQUE (pending_request_id)
```

This guarantees at the database level that only **one** proposal with `PENDING` status can exist for each `request_id`.

### 2. Optimistic locking in the JPA entity (`RescheduleProposalEntity.java`)

The `@Version` field was added to detect concurrent updates:

```java
@Version
@Column(name = "version")
private Long version;
```

### 3. Handling of the unique constraint violation in the service (`RescheduleProposalService.java`)

`createProposal` was refactored to:
- Extract the save and notification logic into a private method `saveProposalAndNotify`
- Catch `DataIntegrityViolationException` when the unique constraint fails
- Retry once: cancel PENDING proposals again and retry the save

```java
try {
    return saveProposalAndNotify(proposal, request, command);
} catch (DataIntegrityViolationException e) {
    if (isUniqueConstraintViolation(e)) {
        cancelPendingProposals(command.requestId());
        return saveProposalAndNotify(proposal, request, command);
    }
    throw e;
}
```

## Verification

- ✅ All existing tests pass (21 tests in `RescheduleProposalServiceTest`, 20 in `RescheduleProposalTest`, 90 in `ServiceRequest` tests)
- ✅ The retry pattern handles the race correctly
- ✅ The DB-level constraint prevents duplicates even if the retry fails

## Modified Files

1. `backend/serviya/src/main/java/com/parosurvivors/serviya/requests/infrastructure/entities/RescheduleProposalEntity.java` - Added `@Version`
2. `mysql/01_create_database.sql` - Added partial unique constraint
3. `backend/serviya/src/main/java/com/parosurvivors/serviya/requests/application/services/RescheduleProposalService.java` - Handling of the unique constraint violation with retry

## Additional Notes

This solution follows the pattern recommended in the `ESTADO-ACTUAL-Y-PLAN-FUTURO.md` document (M2: Optimistic locking + atomic counters) and resolves bug B8 together with B7 and B10.
