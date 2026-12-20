-- Counts one request against several limits, in all of them or in none. Redis runs a script without interruption, so two
-- gateway pods cannot both take the last free place. The rules are those of SlidingWindow.java; LimitsTest compares them.
--
-- KEYS: one hash per limit (w = number of the window, c = its count, p = count of the window before), then the key of the
--       adaptive factor if the first limit is adaptive
-- ARGV: time in ms (0 = clock of Redis, so that the clocks of the pods do not matter), adaptive (1 or 0), then per limit:
--       most requests, length of the window in ms
-- Returns: number of the limit that refuses (0 = none), wait in ms, most requests of the first limit, what is left of it,
--          ms until its window ends
local now = tonumber(ARGV[1])
if now == 0 then
  local t = redis.call('TIME')
  now = t[1] * 1000 + math.floor(t[2] / 1000)
end
local limits = (#ARGV - 2) / 2
local refused, wait, state = 0, 0, {}

for i = 1, limits do
  local max, length = tonumber(ARGV[1 + 2 * i]), tonumber(ARGV[2 + 2 * i])
  if i == 1 and ARGV[2] == '1' then
    local factor = redis.call('GET', KEYS[limits + 1])
    if factor then max = math.max(1, math.floor(max * tonumber(factor))) end
  end
  local h = redis.call('HMGET', KEYS[i], 'w', 'c', 'p')
  local window = math.floor(now / length)
  local current, previous = 0, 0
  if tonumber(h[1]) == window then
    current, previous = tonumber(h[2]), tonumber(h[3])
  elseif tonumber(h[1]) == window - 1 then
    previous = tonumber(h[2])
  end
  local used = current + previous * (1 - (now % length) / length)
  state[i] = {window, current, previous, used, max, length}
  if refused == 0 and used + 1 > max then
    refused = i
    wait = length - now % length
    local per_ms, too_many = previous / length, used + 1 - max
    if per_ms * wait >= too_many then wait = math.ceil(too_many / per_ms) end
  end
end

if refused == 0 then
  for i = 1, limits do
    local s = state[i]
    redis.call('HSET', KEYS[i], 'w', s[1], 'c', s[2] + 1, 'p', s[3])
    redis.call('PEXPIRE', KEYS[i], 2 * s[6])
    s[4] = s[4] + 1
  end
end
local first = state[1]
return {refused, wait, first[5], math.max(0, math.floor(first[5] - first[4])), first[6] - now % first[6]}
