package com.parosurvivors.serviya.users.infrastructure.adapters.input;

import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.parosurvivors.serviya.notifications.api.NotificationCommandApi;
import com.parosurvivors.serviya.profiles.api.ProfileQueryApi;
import com.parosurvivors.serviya.users.api.UserCommandApi;
import com.parosurvivors.serviya.users.application.ports.input.UserRoleServicePort;
import com.parosurvivors.serviya.users.application.ports.output.TokenProviderPort;
import com.parosurvivors.serviya.users.infrastructure.mappers.UserWebMapper;
import com.parosurvivors.serviya.users.infrastructure.repositories.UserRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * RF-007: integration test del endpoint PATCH /api/v1/users/me/password.
 * Verifica que el controller extrae el userId del SecurityContext y delega en {@link UserCommandApi}.
 */
@WebMvcTest(controllers = AccountController.class, properties = "INTERNAL_SERVICE_SECRET=test-internal-secret-1234567890")
@AutoConfigureMockMvc(addFilters = false)
class AccountControllerIntegrationTest {

    @Autowired private MockMvc mockMvc;

    @MockitoBean private UserCommandApi userCommandApi;
    @MockitoBean private UserRoleServicePort userRoleService;
    @MockitoBean private TokenProviderPort tokenProvider;
    @MockitoBean private NotificationCommandApi notificationCommandApi;
    @MockitoBean private UserWebMapper mapper;
    @MockitoBean private UserRepository userRepository;
    @MockitoBean private ProfileQueryApi profileQueryApi;

    private static final Long USER_ID = 1L;

    @BeforeEach
    void setUpSecurityContext() {
        var auth = new UsernamePasswordAuthenticationToken(
                USER_ID, null, List.of(new SimpleGrantedAuthority("ROLE_CLIENT")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void changePassword_returns204_whenValid() throws Exception {
        mockMvc.perform(patch("/api/v1/users/me/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"oldPass123\",\"newPassword\":\"NewPass456\"}"))
                .andExpect(status().isNoContent());

        verify(userCommandApi).changePassword(USER_ID, "oldPass123", "NewPass456");
    }

    @Test
    void changePassword_returns400_whenCurrentPasswordBlank() throws Exception {
        mockMvc.perform(patch("/api/v1/users/me/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"\",\"newPassword\":\"NewPass456\"}"))
                .andExpect(status().isBadRequest());
    }
}
