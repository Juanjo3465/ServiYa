package com.parosurvivors.identity.shared.validation;

/** Patrones canónicos de Bean Validation (M30). */
public final class ValidationPatterns {

    public static final String PHONE = "^$|^\\+?[0-9][0-9\\s()\\-]{6,19}$";
    public static final String PHONE_MESSAGE = "Formato de teléfono inválido";

    public static final String DOCUMENT_TYPE = "^(CC|CE|TI|PA|NIT|PASAPORTE|DNI|PEP|PPT)$";
    public static final String DOCUMENT_TYPE_MESSAGE = "Tipo de documento inválido";

    public static final String DOCUMENT_NUMBER = "^[A-Za-z0-9\\-]{4,30}$";
    public static final String DOCUMENT_NUMBER_MESSAGE = "Número de documento inválido";

    private ValidationPatterns() {
    }
}
