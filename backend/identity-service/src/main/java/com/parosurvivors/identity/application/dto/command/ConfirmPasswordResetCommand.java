package com.parosurvivors.identity.application.dto.command;

public record ConfirmPasswordResetCommand(String token, String newPassword) {
}
