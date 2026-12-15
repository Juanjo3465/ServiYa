-- name: waf_ban_check
-- version: 1
-- keys: KEYS[1] = rl:v1:{ip:<addr>}:waf-ban  (HASH: campo "until" = fin del baneo en ms)
-- returns: ms de baneo restantes (0 = no baneada). Minimo 1000 mientras la clave exista.
-- cluster-safe: si (una sola clave)
-- nota: usa el reloj de Redis (TIME), el mismo que fijo "until" en waf_strike.lua (sin desfase de relojes).
-- acl: solo HMGET/TIME (usuario svc-gateway-coord, sin cambios). Se usa script y no HMGET directo porque el
--      deserializador reactivo de Spring Data Redis falla con el nil de una clave ausente.
local untilMs = redis.call("HMGET", KEYS[1], "until")[1]
if not untilMs then
  return 0
end
local t   = redis.call("TIME")
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
local remaining = tonumber(untilMs) - now
if remaining < 1000 then
  remaining = 1000
end
return remaining
