package com.parosurvivors.identity.application.ports.output;

public interface VerifyLinkPort {
    String buildVerificationLink(String rawToken);
}
