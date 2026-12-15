-- M27: verificación de email en el registro.
-- (1) Bandera en users. DEFAULT 1 a propósito: las cuentas PRE-EXISTENTES y los seeds de dev quedan como
--     verificadas (no se bloquean). La aplicación SIEMPRE fija el valor explícito en código: false al
--     registrar (requiere confirmar el enlace) y true al verificar o al crear por admin.
ALTER TABLE `users`
  ADD COLUMN `email_verified` tinyint(1) NOT NULL DEFAULT 1 AFTER `is_banned`;

-- (2) Tokens de verificación de email (mismo patrón que password_reset_tokens: SHA-256 en hex, un solo
--     uso, TTL). El valor en claro nunca se persiste.
CREATE TABLE `email_verification_tokens` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `user_id` bigint unsigned NOT NULL,
  `token_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `expires_at` datetime NOT NULL,
  `used_at` datetime DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `version` int DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_evt_token_hash` (`token_hash`),
  KEY `idx_evt_user` (`user_id`),
  KEY `idx_evt_expires` (`expires_at`),
  CONSTRAINT `fk_email_verification_tokens_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
