package com.parosurvivors.serviya.shared.idempotency.infrastructure;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Fila de idempotencia (M31). Unicidad por {@code (user_id, scope, idem_key)}: el scope es método+URI, así
 * que la misma clave en endpoints/recursos distintos no colisiona. {@code created_at} se asigna a mano
 * (convención del proyecto: nunca {@code @CreationTimestamp}).
 */
@Entity
@Table(name = "idempotency_keys",
        uniqueConstraints = @UniqueConstraint(name = "uq_idempotency", columnNames = {"user_id", "scope", "idem_key"}))
@Getter
@Setter
@NoArgsConstructor
public class IdempotencyKeyEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "idem_key", nullable = false)
    private String idemKey;

    @Column(name = "scope", nullable = false)
    private String scope;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "response_status")
    private Integer responseStatus;

    // LONGVARCHAR → MySQL longtext (el body de respuesta puede superar el límite de varchar). NO usar @Lob:
    // en Hibernate 6 @Lob String espera tinytext/CLOB y rompe validate contra una columna longtext.
    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "response_body")
    private String responseBody;

    @Column(name = "response_content_type", length = 150)
    private String responseContentType;

    // Cabeceras repetibles serializadas (Location, X-* de negocio...). longtext por el mismo motivo que el body.
    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "response_headers")
    private String responseHeaders;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
