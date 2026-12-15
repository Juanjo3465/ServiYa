package com.parosurvivors.serviya.shared.idempotency.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    @Mock IdempotencyStorePort store;
    @InjectMocks IdempotencyService service;

    private static final Long USER = 7L;
    private static final String SCOPE = "POST /api/v1/service-requests";
    private static final String KEY = "abc-123";

    @Test
    void claim_firstTime_returnsClaimed() {
        // insertInProgress no lanza => primera vez
        ClaimResult result = service.claim(USER, SCOPE, KEY);
        assertThat(result).isInstanceOf(ClaimResult.Claimed.class);
    }

    @Test
    void claim_duplicateCompleted_returnsReplayWithStoredResponse() {
        doThrow(new DuplicateIdempotencyKeyException())
                .when(store).insertInProgress(anyLong(), anyString(), anyString(), any());
        when(store.find(USER, SCOPE, KEY)).thenReturn(Optional.of(
                new IdempotencyRecord(true, 201, "{\"id\":9}", "application/json", "Location\t/api/v1/x/9")));

        ClaimResult result = service.claim(USER, SCOPE, KEY);

        assertThat(result).isInstanceOf(ClaimResult.Replay.class);
        ClaimResult.Replay replay = (ClaimResult.Replay) result;
        assertThat(replay.status()).isEqualTo(201);
        assertThat(replay.body()).isEqualTo("{\"id\":9}");
        assertThat(replay.contentType()).isEqualTo("application/json");
        assertThat(replay.headers()).isEqualTo("Location\t/api/v1/x/9");
    }

    @Test
    void claim_duplicateInProgress_returnsInProgress() {
        doThrow(new DuplicateIdempotencyKeyException())
                .when(store).insertInProgress(anyLong(), anyString(), anyString(), any());
        when(store.find(USER, SCOPE, KEY)).thenReturn(Optional.of(
                new IdempotencyRecord(false, null, null, null, null)));

        ClaimResult result = service.claim(USER, SCOPE, KEY);

        assertThat(result).isInstanceOf(ClaimResult.InProgress.class);
    }

    @Test
    void claim_duplicateButRowGone_returnsClaimed() {
        doThrow(new DuplicateIdempotencyKeyException())
                .when(store).insertInProgress(anyLong(), anyString(), anyString(), any());
        when(store.find(USER, SCOPE, KEY)).thenReturn(Optional.empty());

        ClaimResult result = service.claim(USER, SCOPE, KEY);

        assertThat(result).isInstanceOf(ClaimResult.Claimed.class);
    }

    @Test
    void complete_delegatesToStore() {
        service.complete(USER, SCOPE, KEY, 204, "", null, "Location\t/x");
        verify(store).markCompleted(eq(USER), eq(SCOPE), eq(KEY), eq(204), eq(""), eq(null), eq("Location\t/x"));
    }

    @Test
    void release_delegatesToStore() {
        service.release(USER, SCOPE, KEY);
        verify(store).delete(USER, SCOPE, KEY);
    }
}
