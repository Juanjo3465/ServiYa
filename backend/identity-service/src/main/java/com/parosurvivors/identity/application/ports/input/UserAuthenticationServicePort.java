package com.parosurvivors.identity.application.ports.input;

import com.parosurvivors.identity.application.dto.command.ConfirmPasswordResetCommand;
import com.parosurvivors.identity.application.dto.command.LoginCommand;
import com.parosurvivors.identity.application.dto.command.RegisterUserCommand;
import com.parosurvivors.identity.application.dto.command.RequestPasswordResetCommand;
import com.parosurvivors.identity.application.dto.result.AuthResult;

public interface UserAuthenticationServicePort {
    AuthResult login(LoginCommand command);
    AuthResult register(RegisterUserCommand command);
    void requestPasswordReset(RequestPasswordResetCommand command);
    void validatePasswordResetToken(String rawToken);
    void confirmPasswordReset(ConfirmPasswordResetCommand command);
    void verifyEmail(String rawToken);
    void resendVerificationEmail(Long userId);
}
