# Fix-B13: Listings load the full table and paginate in memory

## Bug Information

- **ID**: B13
- **Severity**: MEDIUM
- **Affected modules**: `reports`, `admin`
- **Source file**: `ESTADO-ACTUAL-Y-PLAN-FUTURO.md` (bug catalog, line 384)

## Problem Description

Bug B13 describes two performance problems related to paginating in memory instead of using database-level pagination:

### 1. ReportService.getReports() (Reports Module)
**Location**: `ReportService.java:192-204`

The `getReports()` method called `reportPersistencePort.findAll()`, which loads **ALL** reports from the database into memory, and then applied filters (type, category, status), sorting and pagination manually using Java Streams.

```java
// ANTES (problemático)
List<Report> reports = reportPersistencePort.findAll().stream()
    .filter(report -> type == null || type.isBlank() || report.getReportType().name().equalsIgnoreCase(type))
    .filter(report -> category == null || category.isBlank() || report.getCategory().equalsIgnoreCase(category))
    .filter(report -> status == null || status.isBlank() || report.getStatus().name().equalsIgnoreCase(status))
    .sorted(Comparator.comparing(Report::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
    .toList();

// Paginación manual en memoria
int start = (int) pageable.getOffset();
int end = Math.min(start + pageable.getPageSize(), reports.size());
List<Report> pageContent = start >= reports.size() ? List.of() : reports.subList(start, end);
return new PageImpl<>(pageContent, pageable, reports.size());
```

**Problems**:
- Loads O(N) records into memory (N = total reports in the DB)
- Memory consumption proportional to the table size
- Latency growing with the data volume
- Does not scale for large tables

### 2. AdminService.searchFeedback() (Admin Module)
**Location**: `AdminService.java:252-318`

The `searchServiceFeedback()` and `searchClientFeedback()` methods used `PageRequest.of(0, Integer.MAX_VALUE)` to load **ALL** the service/client feedback into memory, and then applied additional filters (keyword, ratingMin, ratingMax) and pagination manually.

```java
// ANTES (problemático)
feedbacks = serviceFeedbackPersistencePort.findByServiceId(query.serviceId(),
    PageRequest.of(0, Integer.MAX_VALUE)).getContent(); // ¡Carga TODO!
```

**Problems**:
- Same as above: O(N) loading into memory
- The persistence ports **already had pagination methods** (`Page<T> findByX(Long id, Pageable pageable)`) but they were not used
- Search filters (keyword, rating) were applied in memory instead of in the DB

## Root Cause

1. **Lack of pagination methods with filters in ReportRepository**: The repository only had `findAll()` and simple queries that returned `List<T>`, with no support for `Page<T>` with combined filters.

2. **Underutilization of existing methods in Feedback**: The feedback persistence ports (`ServiceFeedbackPersistencePort`, `ClientFeedbackPersistencePort`) already had `Page<T> findByX(Long id, Pageable pageable)` methods, but `AdminService` did not use them, preferring to load everything with `Integer.MAX_VALUE`.

3. **Absence of queries with dynamic filters**: There were no repository methods that allowed filtering by keyword, ratingMin, ratingMax at the DB level.

## Implemented Solution

### 1. Fix for ReportService.getReports()

#### Changes in ReportRepository
Pagination methods were added for all possible filter combinations:
```java
Page<ReportEntity> findByReportTypeAndCategoryAndStatus(ReportType, String, ReportStatus, Pageable);
Page<ReportEntity> findByReportTypeAndCategory(ReportType, String, Pageable);
Page<ReportEntity> findByReportTypeAndStatus(ReportType, ReportStatus, Pageable);
Page<ReportEntity> findByCategoryAndStatus(String, ReportStatus, Pageable);
Page<ReportEntity> findByReportType(ReportType, Pageable);
Page<ReportEntity> findByCategory(String, Pageable);
Page<ReportEntity> findByStatus(ReportStatus, Pageable);
@Query("SELECT r FROM ReportEntity r")
Page<ReportEntity> findAllReports(Pageable);
```

#### Changes in ReportPersistencePort
```java
Page<Report> findReports(String type, String category, String status, Pageable pageable);
```

#### Changes in ReportPersistenceAdapter
Implementation that selects the appropriate repository method according to which filters are present.

#### Changes in ReportService
```java
// DESPUÉS (eficiente)
@Override
public Page<Report> getReports(String type, String category, String status, Pageable pageable) {
    return reportPersistencePort.findReports(type, category, status, pageable);
}
```

### 2. Fix for AdminService.searchFeedback()

#### Changes in ServiceFeedbackPersistencePort and ClientFeedbackPersistencePort
Methods with search filters were added:
```java
Page<ServiceFeedback> findByServiceIdAndFilters(Long serviceId, String keyword, Integer ratingMin, Integer ratingMax, Pageable pageable);
Page<ServiceFeedback> findByClientIdAndFilters(Long clientId, String keyword, Integer ratingMin, Integer ratingMax, Pageable pageable);
Page<ClientFeedback> findByClientIdAndFilters(Long clientId, String keyword, Integer ratingMin, Integer ratingMax, Pageable pageable);
Page<ClientFeedback> findByOffererIdAndFilters(Long offererId, String keyword, Integer ratingMin, Integer ratingMax, Pageable pageable);
```

#### Changes in Repositories (ServiceFeedbackRepository, ClientFeedbackRepository)
JPQL queries with optional parameters:
```java
@Query("SELECT f FROM ServiceFeedbackEntity f WHERE f.serviceId = :serviceId "
    + "AND (:keyword IS NULL OR :keyword = '' OR LOWER(f.comment) LIKE LOWER(CONCAT('%', :keyword, '%'))) "
    + "AND (:ratingMin IS NULL OR f.rating >= :ratingMin) "
    + "AND (:ratingMax IS NULL OR f.rating <= :ratingMax) "
    + "ORDER BY f.createdAt DESC")
Page<ServiceFeedbackEntity> findByServiceIdAndFilters(Long serviceId, String keyword, Integer ratingMin, Integer ratingMax, Pageable pageable);
```

#### Changes in AdminService
Complete rewrite of `searchFeedback()` and helper methods to use native pagination:
```java
// DESPUÉS (eficiente)
private Page<AdminFeedbackSearchResult> searchServiceFeedback(AdminFeedbackSearchQuery query, Pageable pageable) {
    if (query.serviceId() == null && query.clientId() == null) {
        return Page.empty(pageable);
    }
    Page<ServiceFeedback> feedbackPage;
    if (query.serviceId() != null) {
        feedbackPage = serviceFeedbackPersistencePort.findByServiceIdAndFilters(
                query.serviceId(), query.keyword(), query.ratingMin(), query.ratingMax(), pageable);
    } else {
        feedbackPage = serviceFeedbackPersistencePort.findByClientIdAndFilters(
                query.clientId(), query.keyword(), query.ratingMin(), query.ratingMax(), pageable);
    }
    return feedbackPage.map(f -> new AdminFeedbackSearchResult(...));
}
```

## Modified Files

### Reports Module
1. `backend/serviya/src/main/java/com/parosurvivors/serviya/reports/infrastructure/repositories/ReportRepository.java`
2. `backend/serviya/src/main/java/com/parosurvivors/serviya/reports/application/ports/output/ReportPersistencePort.java`
3. `backend/serviya/src/main/java/com/parosurvivors/serviya/reports/infrastructure/adapters/output/ReportPersistenceAdapter.java`
4. `backend/serviya/src/main/java/com/parosurvivors/serviya/reports/application/services/ReportService.java`

### Feedback Module
5. `backend/serviya/src/main/java/com/parosurvivors/serviya/feedback/application/ports/output/ServiceFeedbackPersistencePort.java`
6. `backend/serviya/src/main/java/com/parosurvivors/serviya/feedback/application/ports/output/ClientFeedbackPersistencePort.java`
7. `backend/serviya/src/main/java/com/parosurvivors/serviya/feedback/infrastructure/repositories/ServiceFeedbackRepository.java`
8. `backend/serviya/src/main/java/com/parosurvivors/serviya/feedback/infrastructure/repositories/ClientFeedbackRepository.java`
9. `backend/serviya/src/main/java/com/parosurvivors/serviya/feedback/infrastructure/adapters/output/ServiceFeedbackPersistenceAdapter.java`
10. `backend/serviya/src/main/java/com/parosurvivors/serviya/feedback/infrastructure/adapters/output/ClientFeedbackPersistenceAdapter.java`

### Admin Module
11. `backend/serviya/src/main/java/com/parosurvivors/serviya/admin/application/services/AdminService.java`

## Verification

- ✅ Successful compilation (`./mvnw clean compile`)
- ✅ Unit tests pass: `ReportServiceTest` (9 tests), `AdminServiceTest` (5 tests)
- ✅ No existing tests were broken

## Impact

- **Memory**: Drastic reduction in memory consumption (from O(N) to O(pageSize))
- **Performance**: Queries executed in the DB with indexes, leveraging the database engine
- **Scalability**: The system now scales correctly with data growth
- **Latency**: Predictable and constant response times regardless of table size

## Additional Notes

This fix is part of **Phase 0 - Harden the modular monolith** (improvement M7: Read-models / projections for heavy composite reads) of the microservices migration plan, since it resolves one of the performance bottlenecks identified in the cross-cutting diagnosis (§3.4).
