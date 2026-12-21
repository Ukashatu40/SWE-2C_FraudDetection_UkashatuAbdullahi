-- Second masking layer of the log standard (configs/observability/logging.yaml, masks), for every line of the node:
-- also Envoy, Kafka, Neo4j and PostgreSQL, which do not use our formatter. Called by the lua filter of fluent-bit.yaml.
--
-- Lua patterns have no alternation and no look-behind, so each mask is written by hand in the order of logging.yaml.
-- It passes the same mask_tests as the Java formatter and the Python reference (samples/observability/logging_test.py
-- runs them in the pinned Fluent Bit image). Hand-written, not generated: change it together with logging.yaml.

local function is_digit(c) return c ~= "" and c:match("%d") ~= nil end

local function luhn(d)
  local sum = 0
  for i = 0, #d - 1 do
    local n = tonumber(d:sub(#d - i, #d - i))
    if i % 2 == 1 then n = n * 2; if n > 9 then n = n - 9 end end
    sum = sum + n
  end
  return sum % 10 == 0
end

local D = {{0,1,2,3,4,5,6,7,8,9},{1,2,3,4,0,6,7,8,9,5},{2,3,4,0,1,7,8,9,5,6},{3,4,0,1,2,8,9,5,6,7},{4,0,1,2,3,9,5,6,7,8},
           {5,9,8,7,6,0,4,3,2,1},{6,5,9,8,7,1,0,4,3,2},{7,6,5,9,8,2,1,0,4,3},{8,7,6,5,9,3,2,1,0,4},{9,8,7,6,5,4,3,2,1,0}}
local P = {{0,1,2,3,4,5,6,7,8,9},{1,5,7,6,2,8,3,0,9,4},{5,8,0,3,7,9,6,1,4,2},{8,9,1,6,0,4,3,5,2,7},
           {9,4,5,3,1,2,6,8,7,0},{4,2,8,6,5,7,3,9,0,1},{2,7,9,3,8,0,6,4,1,5},{7,0,4,6,9,1,3,2,5,8}}

local function verhoeff(d)
  local c = 0
  for i = 0, #d - 1 do
    c = D[c + 1][P[(i % 8) + 1][tonumber(d:sub(#d - i, #d - i)) + 1] + 1]
  end
  return c == 0
end

-- card-number: (?<![0-9])[0-9](?:[ -]?[0-9]){12,18}(?![0-9]), then the Luhn check.
local function cards(s)
  local out, i, n, from = {}, 1, #s, 1
  while i <= n do
    if is_digit(s:sub(i, i)) and not is_digit(s:sub(i - 1, i - 1)) then
      local j, count, ends = i, 0, {}
      while j <= n and count < 19 do
        local c = s:sub(j, j)
        if is_digit(c) then count = count + 1; ends[count] = j; j = j + 1
        elseif (c == " " or c == "-") and count > 0 and is_digit(s:sub(j + 1, j + 1)) then j = j + 1
        else break end
      end
      local stop
      for k = count, 13, -1 do -- longest first, like the greedy regex
        if not is_digit(s:sub(ends[k] + 1, ends[k] + 1)) then stop = ends[k]; break end
      end
      if stop then
        local found = s:sub(i, stop)
        if luhn((found:gsub("[^0-9]", ""))) then
          out[#out + 1] = s:sub(from, i - 1); out[#out + 1] = "[card]"; from = stop + 1
        end
        i = stop + 1
      else
        i = (count > 0 and ends[count] or i) + 1
      end
    else
      i = i + 1
    end
  end
  out[#out + 1] = s:sub(from)
  return table.concat(out)
end

-- aadhaar: (?<![0-9])[2-9][0-9]{3}[ -]?[0-9]{4}[ -]?[0-9]{4}(?![0-9]), then the Verhoeff check.
local function aadhaar(s)
  local out, i, n, from = {}, 1, #s, 1
  while i <= n do
    local c = s:sub(i, i)
    if c:match("[2-9]") and not is_digit(s:sub(i - 1, i - 1)) then
      local j, digits, ok = i, "", true
      for group = 1, 3 do
        if group > 1 and (s:sub(j, j) == " " or s:sub(j, j) == "-") then j = j + 1 end
        local part = s:sub(j, j + 3)
        if not part:match("^%d%d%d%d$") then ok = false; break end
        digits = digits .. part; j = j + 4
      end
      if ok and not is_digit(s:sub(j, j)) and verhoeff(digits) then
        out[#out + 1] = s:sub(from, i - 1); out[#out + 1] = "[aadhaar]"; from = j; i = j
      else
        i = i + 1
      end
    else
      i = i + 1
    end
  end
  out[#out + 1] = s:sub(from)
  return table.concat(out)
end

local function caseless(word)
  return (word:gsub("%a", function(c) return "[" .. c:upper() .. c:lower() .. "]" end))
end

local SECRETS = {caseless("password"), caseless("passwd"), caseless("secret"), caseless("api") .. "[_%-]?" .. caseless("key"), caseless("private") .. "[_%-]?" .. caseless("key")}

-- ipv4: the last octet becomes 0; not inside a longer dotted number such as a version.
local function ipv4(s)
  local out, init, from = {}, 1, 1
  while true do
    local a, b, o1, o2, o3, o4 = s:find("(%d+)%.(%d+)%.(%d+)%.(%d+)", init)
    if not a then break end
    local function octet(x) return #x <= 3 and tonumber(x) <= 255 and not (#x == 3 and x:sub(1, 1) == "0") end
    local before, after = s:sub(a - 1, a - 1), s:sub(b + 1, b + 1)
    if octet(o1) and octet(o2) and octet(o3) and octet(o4) and not before:match("[%d.]") and not after:match("[%d.]") then
      out[#out + 1] = s:sub(from, a - 1); out[#out + 1] = o1 .. "." .. o2 .. "." .. o3 .. ".0"; from = b + 1; init = b + 1
    else
      init = a + 1
    end
  end
  out[#out + 1] = s:sub(from)
  return table.concat(out)
end

function mask_text(s)
  s = cards(s)
  s = aadhaar(s)
  s = s:gsub("%f[%w]%u%u%u[ABCFGHLJPT]%u%d%d%d%d%u%f[%W]", "[tax-id]")
  s = s:gsub("[%w%._%%%+%-]+@[%w%.%-]+%.%a%a+", "[email]")
  s = s:gsub("%+91[ %-]?[6-9]%d%d%d%d[ %-]?%d%d%d%d%d%f[%D]", "[phone]")
  s = s:gsub("0091[ %-]?[6-9]%d%d%d%d[ %-]?%d%d%d%d%d%f[%D]", "[phone]")
  s = s:gsub("(eyJ([%w_%-]+)%.([%w_%-]+)%.[%w_%-]*)", function(all, a, b) if #a >= 5 and #b >= 5 then return "[token]" end return all end)
  s = s:gsub("([Bb][Ee][Aa][Rr][Ee][Rr]%s+([%w%._~%+/%-]+)=*)", function(all, t) if #t >= 10 then return "[token]" end return all end)
  for _, name in ipairs(SECRETS) do
    s = s:gsub("%f[%w_](" .. name .. ")%s*[=:]%s*[^%s,;]+", "%1=[secret]")
  end
  return ipv4(s)
end

local function mask_value(v)
  if type(v) == "string" then return mask_text(v) end
  if type(v) == "table" then
    for k, x in pairs(v) do v[k] = mask_value(x) end
  end
  return v
end

-- 2026-12-21T10:42:07.311Z -> seconds since 1970, without the time zone of the node.
local function epoch(iso)
  local y, m, d, H, M, S, frac = iso:match("^(%d%d%d%d)-(%d%d)-(%d%d)T(%d%d):(%d%d):(%d%d)(%.?%d*)Z$")
  if not y then return nil end
  y, m, d = tonumber(y), tonumber(m), tonumber(d)
  if m <= 2 then y = y - 1 end
  local era = math.floor(y / 400)
  local yoe = y - era * 400
  local doy = math.floor((153 * (m + (m > 2 and -3 or 9)) + 2) / 5) + d - 1
  local doe = yoe * 365 + math.floor(yoe / 4) - math.floor(yoe / 100) + doy
  local days = era * 146097 + doe - 719468
  return days * 86400 + tonumber(H) * 3600 + tonumber(M) * 60 + tonumber(S) + (tonumber("0" .. frac) or 0)
end

-- The time of the line becomes the time of the record; Elasticsearch gets it back as @timestamp from the output.
function mask_record(tag, timestamp, record)
  mask_value(record)
  local at = type(record["@timestamp"]) == "string" and epoch(record["@timestamp"])
  if at then
    record["@timestamp"] = nil
    return 1, at, record
  end
  return 2, timestamp, record
end
