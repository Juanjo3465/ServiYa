-- M31: claves de idempotencia para POST de cambio de estado.
-- Unicidad por (user_id, scope, idem_key); scope = método+URI. response_* guardan la respuesta a repetir.
CREATE TABLE `idempotency_keys` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `idem_key` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL,
  `scope` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL,
  `user_id` bigint NOT NULL,
  `status` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `response_status` int DEFAULT NULL,
  `response_body` longtext COLLATE utf8mb4_unicode_ci,
  `response_content_type` varchar(150) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `response_headers` longtext COLLATE utf8mb4_unicode_ci,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_idempotency` (`user_id`,`scope`,`idem_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
