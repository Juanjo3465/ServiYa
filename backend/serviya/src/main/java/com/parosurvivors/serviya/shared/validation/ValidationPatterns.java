package com.parosurvivors.serviya.shared.validation;

/**
 * Patrones canónicos de Bean Validation para formatos transversales (M30). Centralizar las regex evita
 * divergencia entre formularios de registro, perfil y administración.
 */
public final class ValidationPatterns {

    /** Teléfono opcional/PATCH: vacío o formato internacional/local (7 a 20 caracteres, dígitos y separadores). */
    public static final String PHONE = "^$|^\\+?[0-9][0-9\\s()\\-]{6,19}$";
    public static final String PHONE_MESSAGE = "Formato de teléfono inválido";

    /** Tipo de documento requerido (estándar CO/LATAM). */
    public static final String DOCUMENT_TYPE = "^(CC|CE|TI|PA|NIT|PASAPORTE|DNI|PEP|PPT)$";
    /** Tipo de documento opcional (admite vacío). */
    public static final String DOCUMENT_TYPE_OPTIONAL = "^$|^(CC|CE|TI|PA|NIT|PASAPORTE|DNI|PEP|PPT)$";
    public static final String DOCUMENT_TYPE_MESSAGE = "Tipo de documento inválido";

    /** Número de documento requerido: alfanumérico (y guion para NIT), 4 a 30 caracteres. */
    public static final String DOCUMENT_NUMBER = "^[A-Za-z0-9\\-]{4,30}$";
    /** Número de documento opcional (admite vacío). */
    public static final String DOCUMENT_NUMBER_OPTIONAL = "^$|^[A-Za-z0-9\\-]{4,30}$";
    public static final String DOCUMENT_NUMBER_MESSAGE = "Número de documento inválido";

    private ValidationPatterns() {
    }
}
