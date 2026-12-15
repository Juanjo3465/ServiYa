# infra/redis/acl/users.coord.acl.tpl — plantilla VERSIONADA (el users.coord.acl generado NO se versiona)
# Render:  ./render-acl.sh users.coord.acl.tpl users.coord.acl   (con las contraseñas exportadas en el entorno)
# Se guardan HASHES SHA-256 (#<hash>), nunca la contraseña en claro.
user default off
user admin on #${ADMIN_HASH} ~* &* +@all
user healthcheck on #${HEALTHCHECK_HASH} +ping
user monitor on #${MONITOR_HASH} ~* +@connection +ping +info +client|list +slowlog +latency +config|get +memory|usage +scan +type +ttl +pttl +strlen
# notifications-service: SOLO comprueba que redis-coord responde (modo degradado D-07/1a). Sin acceso a claves.
user svc-notifications-coord on #${SVC_NOTIFICATIONS_COORD_HASH} resetkeys resetchannels +@connection +ping
# serviya (monolito): locks y rate limiting de dominio (~lock:*, ~fence:*, ~rl:*).
# ~auth:min_iat:* retirado en Fase 8A Slice 4 (S4-03): solo identity-service escribe min_iat.
user svc-serviya-coord on #${SVC_SERVIYA_COORD_HASH} ~lock:* ~fence:* ~rl:* +@connection +ping +get +set +del +incr +pexpire +pttl +hmget +hset +time +zadd +zcard +zrange +zremrangebyscore +eval +evalsha +script|load +script|exists
# identity-service (Fase 8A Slice 2, I8A-07): usuario ACL dedicado (no comparte svc-serviya-coord).
# Escribe ~auth:min_iat:*, opera locks de schedulers (~lock:*, ~fence:*) y cuotas de auth/email (~rl:*).
user svc-identity-coord on #${SVC_IDENTITY_COORD_HASH} ~lock:* ~fence:* ~rl:* ~auth:min_iat:* +@connection +ping +get +set +del +incr +pexpire +pttl +hmget +hset +time +zadd +zcard +zrange +zremrangebyscore +eval +evalsha +script|load +script|exists
# gateway: LEE min_iat (~auth:min_iat:*, +get) y opera rate limiting en ~rl:* vía EVAL — techo global
# token-bucket (TIME/HMGET/HSET/PEXPIRE) y cuotas de auth por IP en ventana deslizante (ZADD/ZCARD/ZRANGE/
# ZREMRANGEBYSCORE, portadas del monolito en T4.9). NO hace locks (sin lock:*).
user svc-gateway-coord on #${SVC_GATEWAY_COORD_HASH} ~auth:min_iat:* ~rl:* +@connection +ping +get +hmget +hset +pexpire +time +zadd +zcard +zrange +zremrangebyscore +eval +evalsha +script|load +script|exists
# chat-service: rate limiting de mensajes y tickets WebSocket de un solo uso (fase 0 del chat).
# Solo claves chat:*; sin PUB/SUB (la difusión usa su propia instancia), sin KEYS/FLUSH/ADMIN.
user chat on #${CHAT_COORD_HASH} ~chat:* +@connection +ping +get +set +del +unlink +exists +expire +pexpire +ttl +pttl +mget +scan +incr +decr
