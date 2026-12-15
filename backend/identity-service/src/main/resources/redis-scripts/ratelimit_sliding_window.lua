-- Ventana deslizante (sliding window) sobre redis-coord (§3.4)
-- KEYS[1] = rl:v1:{<scope>:<id>}:<policy>
-- ARGV[1] = capacity, ARGV[2] = windowMs, ARGV[3] = unique member
local key = KEYS[1]
local capacity = tonumber(ARGV[1])
local windowMs = tonumber(ARGV[2])
local member = ARGV[3]
local t = redis.call('TIME')
local nowMs = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
redis.call('ZREMRANGEBYSCORE', key, '-inf', nowMs - windowMs)
local count = redis.call('ZCARD', key)
if count < capacity then
  redis.call('ZADD', key, nowMs, member)
  redis.call('PEXPIRE', key, windowMs)
  return {1, capacity - count - 1, 0}
end
local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
local retryMs = windowMs
if oldest[2] then
  retryMs = math.max(1000, tonumber(oldest[2]) + windowMs - nowMs)
end
return {0, 0, math.ceil(retryMs / 1000)}
