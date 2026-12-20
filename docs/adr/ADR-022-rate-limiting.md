# ADR-022: Sliding window in one Redis script, with a local share when Redis is slow

Status: Accepted (Day 11)
Related: ADR-021, brief pp.14-15, 35. Policy: [rate-limiting.md](../05-apis/rate-limiting.md)

## Context

Five limits per request, exact enough over several gateway pods, inside a budget of a few milliseconds. The brief asks for atomic counters in Redis (p.15). Two of its numbers collide: 1,000 payments per second for a large acquirer, and 50 requests per minute per IP address (p.14). An acquirer sends from a handful of addresses.

## Decision

1. **Sliding window counter**: count of this window plus the weighted count of the window before. Two numbers per limit.
2. **One Lua script for all limits of a request.** It counts in all or in none. A request that is refused by one limit uses up nothing of the others.
3. **The clock is that of Redis**, so differences between pods do not matter.
4. **5 ms for Redis.** After that the pod counts alone and allows its share: limit divided by the number of pods.
5. **The limit per address counts only requests without valid credentials.** It is there against guessing. A client with a valid token is counted by its contract.
6. **429 when the caller is over its own limit, 503 when an endpoint or the platform is full.** The first is the fault of the caller, the second is not.
7. **The adaptive factor is one key in Redis with an end time**, set by an alert. If the alerting stops, the factor ends by itself.

## Alternatives considered

- **Fixed window.** One number, but 100 requests at the end of a second and 100 at the start of the next pass. The test shows that the chosen method stops that.
- **Sliding log.** Exact, but one entry per request: 1,000 per second and client.
- **Token bucket.** Equal quality. The headers Limit, Remaining and Reset of the brief describe a window, not a bucket.
- **Rate limit service of Envoy (Go).** Ready to use, fixed windows, and it has no factor per client that changes at run time.
- **Refuse everything without Redis.** Turns a failure of a counter into a failure of all payments.
- **Allow everything without Redis.** Invites the attack at that moment.

## Consequences

- After a burst, one window length can see nearly twice the limit in the worst case. The services are sized for three times their peak, so this is accepted.
- A slow Redis makes the limits looser, not stricter: what was counted in Redis and timed out is then counted locally too. With 6 pods, up to one more limit can pass.
- In local mode the adaptive factor does not apply.
- One script uses keys of several limits. In Redis Cluster they would have to share a slot, so all limits are on one primary. It counts 29,000 to 39,000 requests per second on a laptop ([measured](../05-apis/rate-limiting.md)): enough for ten times the peak, not for the global limit of 50,000.
