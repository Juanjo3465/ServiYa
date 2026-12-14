# Fix B6: Secrets with Insecure Embedded Defaults (JWT/PII)

## Bug Description

**Severity:** HIGH  
**Module:** config  
**Affected files:** `JwtService`, `PiiAttributeConverter`, `.env.example`

The system allowed the use of default/insecure cryptographic keys (`JWT_SECRET` and `ENCRYPTION_KEY`) if they were not explicitly configured. This allowed:
- Signing JWT tokens with a publicly known secret → forgeable tokens
- Encrypting PII data (document_number, phone_number) with a known passphrase → decryptable PII

## Root Cause

1. **`.env.example` contained insecure default values:**
   ```
   JWT_SECRET=dev-serviya-jwt-secret-change-me-in-production
   ENCRYPTION_KEY=dev-serviya-pii-encryption-key-change-me
   ```

2. **Insufficient validation in the code:** The validation only checked that the variables were not `null` or empty, but **did not reject weak/known values** that came from copying `.env.example` to `.env` without modifying them.

3. **History:** In earlier commits (before `c62c3e0`), the code had defaults embedded directly in `@Value` and `DEFAULT_PASSPHRASE` constants. Commit `c62c3e0` added fail-fast for empty values, but not for known weak values.

## Implemented Solution

### 1. Update of `.env.example`
- Empty values for `JWT_SECRET` and `ENCRYPTION_KEY`
- Clear comments indicating that secure values **must** be configured (≥32 random chars)
- Warning that the app fails at startup if weak values are used

### 2. Strengthened validation in `JwtService.java`
```java
private static boolean isWeakJwtSecret(String secret) {
    String lower = secret.toLowerCase();
    return lower.contains("dev-")
            || lower.contains("change-me")
            || lower.contains("example")
            || lower.contains("default")
            || lower.equals("secret")
            || secret.length() < 32;
}
```
Throws `IllegalStateException` when weak values are detected.

### 3. Strengthened validation in `PiiAttributeConverter.java`
```java
private static boolean isWeakEncryptionKey(String passphrase) {
    String lower = passphrase.toLowerCase();
    return lower.contains("dev-")
            || lower.contains("change-me")
            || lower.contains("example")
            || lower.contains("default")
            || passphrase.length() < 32;
}
```
Throws `IllegalStateException` when weak values are detected.

### 4. Update of the `ServiyaApplicationTests.java` test
- Test values updated to strong strings (≥32 chars, without weak patterns)

## Verification

- ✅ Successful compilation
- ✅ 344 unit/integration tests pass (excluding `ServiyaApplicationTests`, which has a pre-existing missing H2 dependency)
- ✅ The app fails at startup with:
  - Empty `JWT_SECRET` or a known weak value
  - Empty `ENCRYPTION_KEY` or a known weak value
- ✅ The app starts correctly with secure values (≥32 random chars)

## Impact

- **Security:** Eliminates the possibility of starting in production with default keys
- **Development:** Forces developers to generate real secrets when configuring the local environment
- **Operations:** Clear fail-fast on misconfigured deployments

## Modified Files

1. `.env.example` - Empty values + documentation
2. `backend/serviya/src/main/java/com/parosurvivors/serviya/users/infrastructure/security/JwtService.java` - `isWeakJwtSecret` validation
3. `backend/serviya/src/main/java/com/parosurvivors/serviya/shared/security/PiiAttributeConverter.java` - `isWeakEncryptionKey` validation
4. `backend/serviya/src/test/java/com/parosurvivors/serviya/ServiyaApplicationTests.java` - Strong test values
