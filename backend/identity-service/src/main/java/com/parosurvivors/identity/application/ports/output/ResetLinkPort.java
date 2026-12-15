package com.parosurvivors.identity.application.ports.output;

public interface ResetLinkPort {
    String buildResetLink(String rawToken);
}
