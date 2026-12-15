package com.parosurvivors.chat.shared.application.exceptions;

import com.parosurvivors.chat.shared.domain.DomainException;

public class RateLimitExceededException extends DomainException {

    public RateLimitExceededException() {
        // M42: código transversal alineado con gateway/monolito (RATE_LIMITED).
        super("RATE_LIMITED", "Estás enviando mensajes demasiado rápido");
    }
}
