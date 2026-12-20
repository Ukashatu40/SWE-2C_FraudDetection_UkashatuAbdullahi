# Test of the gateway

Written by [gateway_test.py](../../samples/gateway/gateway_test.py). Two gateways, each Envoy 1.40.2 with the generated configuration and a gateway-guard, one Redis, a test identity provider, stand-ins for the services behind. Only addresses and certificates differ from production. All requests are real HTTPS requests. Times are MEASURED on one laptop.

**Result: passed, 37 checks.**

| Part | Check | Result |
|---|---|---|
| Start | two gateways answer | passed |
| Transport | TLS 1.2 is refused | passed |
| Transport | a client certificate of an unknown authority ends the connection | passed |
| Transport | a renewed certificate is used without a restart, and open connections stay | passed |
| Permissions | 32 combinations of route, kind of caller and scope | passed |
| Credentials | 9 bad tokens get 401 | passed |
| Credentials | identity headers of a client are ignored | passed |
| Credentials | an API key is replaced by a token of the identity provider | passed |
| Credentials | a wrong API key, or the right one on another route, gets 401 or 403 | passed |
| Card numbers | only a token bound to the certificate of the connection may send one | passed |
| Transformation | JSON becomes Protobuf and back: numbers as text, names of enums, no default values | passed |
| Transformation | the service gets the deadline of the contract | passed |
| Transformation | repeated parameters, path fields and 64-bit numbers arrive | passed |
| Validation | unknown field, wrong value, broken JSON, 70 KB and unknown parameter are refused before the service | passed |
| Validation | the refusal does not repeat the value | passed |
| Transformation | errors have one form: google.rpc.Status as JSON | passed |
| Transformation | a correlation id is kept, a dangerous one is replaced | passed |
| Cache | a repeated question within 5 s is answered without the service, by both gateways | passed |
| Cache | another client gets its own answer, and after 5 s the service is asked again | passed |
| Cache | the explanation needs its scope in every spelling, also when the answer is cached | passed |
| Cache | an error is not kept | passed |
| Limits | 100 per second hold over both gateways | passed |
| Limits | a refusal says when to come back | passed |
| Limits | another client is not affected | passed |
| Limits | 50 guesses per minute and address over both gateways; a false X-Forwarded-For does not help | passed |
| Limits | an alert at one gateway halves the limit at both, the end of the alert restores it | passed |
| Limits | the webhook is not reachable from outside | passed |
| Circuit breaker | at 50% errors the dashboard circuit opens: 503 at once, the service is left alone | passed |
| Circuit breaker | the circuit for payments stays closed: the good part still gets through | passed |
| Circuit breaker | it closes by itself | passed |
| Circuit breaker | a slow service gets at most 17 calls at once, the others are refused | passed |
| Time | 3,000 payments one after the other (MEASURED, laptop) | passed |
| Failure | Redis hangs: payments go on, each gateway allows its share of the limit | passed |
| Failure | Redis is gone: payments go on; after its return the shared limit counts again | passed |
| Failure | the guard is gone: nothing passes unchecked | passed |
| Logs | one line per request with route, client and correlation id, and no card number, key or token | passed |
| Logs | refusals are written to the security log | passed |

## Time

3,000 payments, one after the other, over one connection. The service behind is a stand-in that answers at once.

| Way | p50 | p99 |
|---|---|---|
| service alone | 0.4 ms | 0.9 ms |
| through the gateway | 4.0 ms | 8.3 ms |

The budget of the gateway is p50 3 ms, p95 7 ms, p99 10 ms ([latency budget](../03-architecture/latency-budget.md)), a TARGET. On this laptop Envoy runs in a virtual machine and the guard outside of it, so each request crosses that border four times. In the cluster both are in one pod.

## Not tested

- The gateway inside the mesh: its sidecar, its public certificate from cert-manager and a real identity provider.
- Throughput. The test sends what one laptop can send, not 50,000 requests per second.
- The audit route reaches a stand-in, because audit-compliance is not built yet.
