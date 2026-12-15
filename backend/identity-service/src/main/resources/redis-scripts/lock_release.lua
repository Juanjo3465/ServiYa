-- Release atómico de lock distribuido por propietario (§3.4)
-- KEYS[1] = lock:{<resource>}, ARGV[1] = owner token
if redis.call('GET', KEYS[1]) == ARGV[1] then
  return redis.call('DEL', KEYS[1])
else
  return 0
end
