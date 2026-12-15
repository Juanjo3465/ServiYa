-- M28: Audit log transversal de acciones sensibles y administrativas.
-- Amplia security_audit (creada en T6.1 para auth/seguridad) con actor_id, target_type y target_id,
-- y convierte event_type de ENUM cerrado a VARCHAR(40) para permitir nuevos tipos de evento sin
-- redefinir el ENUM en cada dominio.
ALTER TABLE security_audit
    MODIFY COLUMN event_type VARCHAR(40) NOT NULL,
    ADD COLUMN actor_id BIGINT NULL,
    ADD COLUMN target_type VARCHAR(40) NULL,
    ADD COLUMN target_id BIGINT NULL;

CREATE INDEX idx_security_audit_actor ON security_audit (actor_id, occurred_at);
CREATE INDEX idx_security_audit_target ON security_audit (target_type, target_id);
