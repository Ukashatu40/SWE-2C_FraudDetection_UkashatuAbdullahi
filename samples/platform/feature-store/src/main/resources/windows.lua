-- Records one transaction in the streams of one entity and computes window features, in one atomic step.
-- All keys belong to one entity and share a hash tag, so the script also runs on Redis Cluster.
-- The rules are those of WindowMath.java. RedisFeatureRepositoryTest compares the two.
--
-- KEYS: the streams
-- ARGV: now (ms), transaction id, entry, then per stream: retention (ms), cap, record (0 or 1), longest window (ms),
--       number of features, and per feature: aggregate, column (1 = id), duration (ms)
-- Returns one value per feature, in order. An empty list means there is no value.
local now, id, entry = tonumber(ARGV[1]), ARGV[2], ARGV[3]
local at, out = 4, {}
local SEPARATOR = '\31'

local function split(member)
  local parts, from = {}, 1
  while true do
    local to = string.find(member, SEPARATOR, from, true)
    if not to then
      parts[#parts + 1] = string.sub(member, from)
      return parts
    end
    parts[#parts + 1] = string.sub(member, from, to - 1)
    from = to + 1
  end
end

local function number(n)
  return string.format('%.17g', n)
end

for _, key in ipairs(KEYS) do
  local retention, cap, record, longest, features = tonumber(ARGV[at]), tonumber(ARGV[at + 1]), ARGV[at + 2], tonumber(ARGV[at + 3]), tonumber(ARGV[at + 4])
  at = at + 5
  if record == '1' and redis.call('ZADD', key, 'NX', now, entry) == 1 then
    redis.call('ZREMRANGEBYSCORE', key, '-inf', now - retention)
    redis.call('ZREMRANGEBYRANK', key, 0, -(cap + 1))
    redis.call('PEXPIRE', key, retention)
  end
  local rows, times = {}, {}
  if features > 0 then
    local raw = redis.call('ZRANGEBYSCORE', key, '(' .. number(now - longest), number(now), 'WITHSCORES')
    for i = 1, #raw, 2 do
      rows[#rows + 1] = split(raw[i])
      times[#times + 1] = tonumber(raw[i + 1])
    end
  end
  for _ = 1, features do
    local aggregate, column, from = ARGV[at], tonumber(ARGV[at + 1]), now - tonumber(ARGV[at + 2])
    at = at + 3
    local count, amounts, sum, min, max, distinct, seen, previous = 0, 0, 0, nil, nil, 0, {}, nil
    for i, row in ipairs(rows) do
      if times[i] > from then
        count = count + 1
        local amount = tonumber(row[2])
        if amount then
          amounts = amounts + 1
          sum = sum + amount
          if not min or amount < min then min = amount end
          if not max or amount > max then max = amount end
        end
        if not seen[row[column]] then
          seen[row[column]] = true
          distinct = distinct + 1
        end
        if row[1] ~= id then previous = i end
      end
    end
    local value = {}
    if aggregate == 'COUNT' then value = number(count)
    elseif aggregate == 'COUNT_DISTINCT' then value = number(distinct)
    elseif aggregate == 'SUM' then value = number(sum / 100)
    elseif amounts > 0 and aggregate == 'AVG' then value = number(sum / 100 / amounts)
    elseif amounts > 0 and aggregate == 'MIN' then value = number(min / 100)
    elseif amounts > 0 and aggregate == 'MAX' then value = number(max / 100)
    elseif previous and aggregate == 'PREVIOUS' then value = rows[previous][column]
    elseif previous and aggregate == 'PREVIOUS_AGE_S' then value = number((now - times[previous]) / 1000)
    end
    out[#out + 1] = value
  end
end
return out
