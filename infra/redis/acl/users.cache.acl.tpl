# infra/redis/acl/users.cache.acl.tpl — plantilla VERSIONADA para redis-cache (Fase 6)
# Render:  ./render-acl.sh users.cache.acl.tpl users.cache.acl
# Se guardan HASHES SHA-256 (#<hash>), nunca la contraseña en claro.
user default off
user admin on #${ADMIN_HASH} ~* &* +@all
user healthcheck on #${HEALTHCHECK_HASH} +ping
user monitor on #${MONITOR_HASH} ~* +@connection +ping +info +client|list +slowlog +latency +config|get +memory|usage +scan +type +ttl +pttl +strlen
# Monolito ServiYa: solo prefijo ~cache:serviya:*, sin KEYS/FLUSH/ADMIN (usa SCAN para evictions masivas).
user svc-serviya-cache on #${SVC_SERVIYA_CACHE_HASH} ~cache:serviya:* +@connection +ping +get +set +del +unlink +exists +pexpire +pttl +mget +scan
