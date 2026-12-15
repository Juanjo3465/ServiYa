-- name: waf_strike
-- version: 1
-- keys: KEYS[1] = rl:v1:{ip:<addr>}:waf-strikes  (ZSET: un miembro por bloqueo del WAF)
--       KEYS[2] = rl:v1:{ip:<addr>}:waf-ban      (HASH: campo "until" = fin del baneo en ms)
-- args: ARGV[1] = strikes que provocan el baneo
--       ARGV[2] = ventana de strikes en ms
--       ARGV[3] = duracion del baneo en ms
--       ARGV[4] = id unico de esta llamada (miembro del ZSET)
-- returns: { baneada (1/0), strikes en la ventana, fin del baneo en ms (0 si no) }
-- cluster-safe: si (las dos claves comparten el hash tag {ip:<addr>})
-- acl: solo ZREMRANGEBYSCORE/ZADD/ZCARD/HSET/PEXPIRE/TIME sobre ~rl:* (usuario svc-gateway-coord, sin cambios)
local threshold = tonumber(ARGV[1])
local window    = tonumber(ARGV[2])
local ban_ms    = tonumber(ARGV[3])
local member    = ARGV[4]

local t   = redis.call("TIME")
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

redis.call("ZREMRANGEBYSCORE", KEYS[1], 0, now - window)
redis.call("ZADD", KEYS[1], now, member)
redis.call("PEXPIRE", KEYS[1], window)
local strikes = redis.call("ZCARD", KEYS[1])

if strikes >= threshold then
  local untilMs = now + ban_ms
  redis.call("HSET", KEYS[2], "until", untilMs)
  redis.call("PEXPIRE", KEYS[2], ban_ms)
  return { 1, strikes, untilMs }
end
return { 0, strikes, 0 }
