"""Runs the generated policies in a real cluster and lets every identity try every method (Day 10).

k3s in one Docker container, Istio as in configs/istio/00-install.yaml, and one pod per service with the real name,
namespace, service account and policies. The pods answer every request, so each refusal comes from a policy.

  Phase 1, Istio without network policies   every identity calls every method; wrong and missing scopes; plain text
  Phase 2, with network policies            allowed calls still work; a pod without a sidecar reaches nothing
  Phase 3, rate limit                       more requests than one pod may take

Usage (repository root): python samples/security/mesh_test.py [--keep]   Needs Docker with 6 GB and about 3 minutes.
Writes docs/10-security/mesh-test-report.md. Nothing is installed on the host, and the cluster is deleted at the end.
"""
import base64
import concurrent.futures
import json
import os
import subprocess
import sys
import tempfile
import time
import yaml

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from security_lib import Dumper, Model, render  # noqa: E402

K3S, ISTIO, WEB, NAME = "rancher/k3s:v1.36.8-k3s1", "1.32.2", "nginx:1.29-alpine", "fraud-mesh-test"
REPORT = "docs/10-security/mesh-test-report.md"
NGINX = """pid /tmp/nginx.pid; error_log /dev/stderr warn; events { worker_connections 512; }
http { access_log off; client_body_temp_path /tmp/a; proxy_temp_path /tmp/b; fastcgi_temp_path /tmp/c; uwsgi_temp_path /tmp/d; scgi_temp_path /tmp/e;
server { listen 9090; listen 8080; http2 on; location / { return 200 "reached\\n"; } } }"""


def sh(*cmd, text=None, check=True, timeout=600):
    r = subprocess.run(cmd, input=text, capture_output=True, text=True, timeout=timeout)
    if check and r.returncode:
        raise SystemExit(f"failed: {' '.join(cmd)[:200]}\n{r.stdout[-1500:]}\n{r.stderr[-3000:]}")
    return r.stdout


def kubectl(*args, **kw):
    return sh("docker", "exec", "-i", NAME, "kubectl", *args, **kw)


def apply(docs):
    return kubectl("apply", "-f", "-", text="---\n".join(yaml.dump(d, Dumper=Dumper, sort_keys=False) for d in docs))


def start_cluster():
    sh("docker", "rm", "-f", "-v", NAME, check=False)
    sh("docker", "run", "-d", "--privileged", "--name", NAME, "--memory", "6g", K3S, "server", "--disable=traefik,metrics-server,servicelb,local-storage")
    for _ in range(60):
        if "Ready" in sh("docker", "exec", NAME, "kubectl", "get", "nodes", "--no-headers", check=False) and "coredns" in kubectl("-n", "kube-system", "get", "deploy", check=False):
            break
        time.sleep(2)
    images = [f"istio/{i}:{ISTIO}" for i in ("pilot", "proxyv2", "install-cni")] + [WEB]
    for image in images:
        if subprocess.run(["docker", "image", "inspect", image], capture_output=True).returncode:
            sh("docker", "pull", "-q", image)
    save, load = subprocess.Popen(["docker", "save", *images], stdout=subprocess.PIPE), None
    load = subprocess.run(["docker", "exec", "-i", NAME, "ctr", "-n", "k8s.io", "images", "import", "-"], stdin=save.stdout, capture_output=True, text=True)
    if save.wait() or load.returncode:
        raise SystemExit("image import failed: " + load.stderr)


def install_istio(files, work):
    config = sh("docker", "exec", NAME, "cat", "/etc/rancher/k3s/k3s.yaml")
    open(f"{work}/kubeconfig", "w").write(config)
    open(f"{work}/install.yaml", "w").write(files["configs/istio/00-install.yaml"])
    os.chmod(f"{work}/kubeconfig", 0o644)
    sh("docker", "run", "--rm", "--network", f"container:{NAME}", "-v", f"{work}:/work:ro", f"istio/istioctl:{ISTIO}", "install", "-y", "--kubeconfig", "/work/kubeconfig", "-f", "/work/install.yaml",
       "--set", "hub=docker.io/istio", "--set", f"tag={ISTIO}", "--set", "values.global.platform=k3s")  # k3s keeps its CNI files in another place


def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


class Identity:
    """A small identity provider: one key, tokens with the scopes that a test asks for."""

    def __init__(self, work, jwt):
        self.key, self.jwt = f"{work}/jwt.pem", jwt
        sh("openssl", "genrsa", "-out", self.key, "2048")
        modulus = sh("openssl", "rsa", "-in", self.key, "-noout", "-modulus").strip().split("=")[1]
        self.jwks = json.dumps({"keys": [{"kty": "RSA", "kid": "test", "alg": "RS256", "use": "sig", "n": b64(bytes.fromhex(modulus)), "e": "AQAB"}]})

    def token(self, scopes):
        now = int(time.time())
        head = b64(json.dumps({"alg": "RS256", "kid": "test"}).encode())
        body = b64(json.dumps({"iss": self.jwt["issuer"], "aud": self.jwt["audience"], "sub": "test", "client_id": "test", "iat": now, "exp": now + 3600, "scope": " ".join(scopes), "markets": "IN"}).encode())
        sign = subprocess.run(["openssl", "dgst", "-sha256", "-sign", self.key], input=f"{head}.{body}".encode(), capture_output=True, check=True).stdout
        return f"{head}.{body}.{b64(sign)}"


def pod(name, namespace, account, labels, sidecar=True):
    security = {"allowPrivilegeEscalation": False, "capabilities": {"drop": ["ALL"]}, "runAsNonRoot": True, "runAsUser": 101}
    annotations = {"sidecar.istio.io/proxyCPU": "20m", "sidecar.istio.io/proxyMemory": "64Mi"}
    return [{"apiVersion": "v1", "kind": "ConfigMap", "metadata": {"name": f"{name}-web", "namespace": namespace}, "data": {"nginx.conf": NGINX}},
            {"apiVersion": "v1", "kind": "Pod", "metadata": {"name": name, "namespace": namespace, "labels": {**labels, "sidecar.istio.io/inject": str(sidecar).lower()}, "annotations": annotations}, "spec": {
                "serviceAccountName": account, "terminationGracePeriodSeconds": 1, "securityContext": {"seccompProfile": {"type": "RuntimeDefault"}},  # for the sidecar as well
                "containers": [{"name": "web", "image": WEB, "command": ["nginx", "-g", "daemon off;", "-c", "/etc/web/nginx.conf"], "securityContext": security,
                                "volumeMounts": [{"name": "web", "mountPath": "/etc/web"}, {"name": "tmp", "mountPath": "/tmp"}]}],
                "volumes": [{"name": "web", "configMap": {"name": f"{name}-web"}}, {"name": "tmp", "emptyDir": {}}]}}]


def try_calls(namespace, name, calls, timeout=4):
    """[(id, url, method, token)] -> {id: HTTP status, 0 when no answer came}."""
    script = "".join(f"printf '{i} '; curl -s -o /dev/null -m {timeout} --http2-prior-knowledge -X {method} {f'-H \"authorization: Bearer {token}\"' if token else ''} -w '%{{http_code}}\\n' {url} || true\n" for i, url, method, token in calls)
    out = kubectl("-n", namespace, "exec", "-i", name, "-c", "web", "--", "sh", text=script)
    return {line.split()[0]: int(line.split()[1]) for line in out.splitlines() if line.strip()}


def main():
    m, started = Model(), time.time()
    files, work = render(m), tempfile.mkdtemp(prefix="mesh-test-")
    docs = {p: [d for d in yaml.safe_load_all(t) if d] for p, t in files.items() if p.startswith(("configs/istio", "configs/kubernetes")) and "00-install" not in p}
    os.chmod(work, 0o755)
    failures, log = [], lambda *a: print(f"[{time.time() - started:4.0f} s]", *a, flush=True)
    start_cluster()
    log("cluster runs")
    install_istio(files, work)
    log("Istio runs")
    idp = Identity(work, m.mesh["istio"]["jwt"])
    apply(docs["configs/kubernetes/foundation.yaml"])
    istio = [d for p, ds in docs.items() if p.startswith("configs/istio") for d in ds]
    for d in istio:
        if d["kind"] == "RequestAuthentication":  # the only change: the key comes from the test, not from the internet
            rule = d["spec"]["jwtRules"][0]
            del rule["jwksUri"]
            rule["jwks"] = idp.jwks
    kubectl("create", "namespace", "istio-egress")
    later = [d for d in istio if d["kind"] == "Sidecar"]
    apply([d for d in istio if d not in later])
    pods = []
    for s, v in m.services.items():
        track = {"canary": {"track": "stable"}, "blue-green": {"track": "blue"}}.get(v.get("release"), {})
        pods += pod(s, m.namespace(s), s, {"app": s, **track})
    pods += pod("stranger", "default", "default", {"app": "stranger"})
    pods += pod("plain", "default", "default", {"app": "plain"}, sidecar=False)
    kubectl("label", "namespace", "default", "istio-injection=enabled", "--overwrite")
    apply(pods)
    everyone = {s: m.namespace(s) for s in m.services} | {"stranger": "default"}
    for name, ns in [*everyone.items(), ("plain", "default")]:
        kubectl("-n", ns, "wait", "--for=condition=Ready", f"pod/{name}", "--timeout=300s")
    log(f"{len(everyone) + 1} pods run")

    methods = [{"i": i, "callee": c, "path": p, "port": port, "method": method, "scope": scope, "url": f"http://{m.host(c)}:{m.port(port)}{p.replace('*', 'entries')}"}
               for i, (c, p, port, method, scope) in enumerate(sorted({(c["callee"], c["path"], c["port"], c["methods"][0], c["scope"]) for c in m.calls}, key=str))]
    wanted = {(c["caller"], c["callee"], c["path"]) for c in m.calls}
    scopes = {x["scope"] for x in methods if x["scope"]}
    full = idp.token(scopes)

    def matrix():
        with concurrent.futures.ThreadPoolExecutor(4) as pool:
            jobs = {who: pool.submit(try_calls, ns, who, [(x["i"], x["url"], x["method"], full) for x in methods]) for who, ns in everyone.items()}
            return {who: j.result() for who, j in jobs.items()}

    # ---- phase 1
    for attempt in range(10):  # policies reach the proxies within seconds
        result = matrix()
        wrong = [(who, x["callee"], x["path"], result[who][str(x["i"])]) for who in everyone for x in methods if result[who][str(x["i"])] != (200 if (who, x["callee"], x["path"]) in wanted else 403)]
        if not wrong:
            break
        time.sleep(3)
    failures += [f"phase 1: {w}" for w in wrong]
    tried = len(everyone) * len(methods)
    log(f"phase 1: {tried} calls, {len(wrong)} not as designed")
    scoped = [x for x in methods if x["scope"]]
    no_token = try_calls("fraud-edge", "api-gateway", [(x["i"], x["url"], x["method"], None) for x in scoped])
    other = try_calls("fraud-edge", "api-gateway", [(x["i"], x["url"], x["method"], idp.token(scopes - {x["scope"]})) for x in scoped])
    forged = try_calls("fraud-edge", "api-gateway", [(x["i"], x["url"], x["method"], full[:-8] + "AAAAAAAA") for x in scoped])
    plain = try_calls("default", "plain", [(x["i"], x["url"], x["method"], full) for x in methods])
    for label, got, want in (("no token", no_token, {403}), ("wrong scope", other, {403}), ("forged token", forged, {401}), ("plain text", plain, {0})):
        bad = {k: v for k, v in got.items() if v not in want}
        failures += [f"phase 1, {label}: {bad}"] if bad else []
        log(f"phase 1, {label}: {len(got)} calls, {len(bad)} accepted")

    # ---- phase 3 before the sidecar scope changes: the audit service takes the fewest requests
    url = next(x for x in methods if x["callee"] == "audit-compliance")
    limit = m.rate_limit("audit-compliance")
    count = limit * 4
    script = f"curl -s -Z --parallel-max 20 -o /dev/null --http2-prior-knowledge -H 'authorization: Bearer {full}' -w '%{{http_code}}\\n' '{url['url']}?n=[1-{count}]' | sort | uniq -c"
    burst = {int(x.split()[1]): int(x.split()[0]) for x in kubectl("-n", "fraud-edge", "exec", "-i", "api-gateway", "-c", "web", "--", "sh", text=script).splitlines()}
    if not burst.get(429) or burst.get(200, 0) < limit:
        failures.append(f"phase 3: {burst}")
    log(f"phase 3, {count} requests at once against a limit of {limit}/s: {burst}")

    # ---- phase 2
    network = [d for p, ds in docs.items() if "network-policies" in p for d in ds]
    apply(later + network)
    # A container with the labels of a service but without its proxy: what an attacker gets who can start pods.
    apply([d for d in pod("rogue", "fraud-business", "notification", {"app": "notification", "rogue": "true"}, sidecar=False)])
    kubectl("-n", "fraud-business", "wait", "--for=condition=Ready", "pod/rogue", "--timeout=120s")
    time.sleep(10)
    allowed = {who: [x for x in methods if (who, x["callee"], x["path"]) in wanted] for who in everyone}
    refused2 = []
    for attempt in range(10):
        with concurrent.futures.ThreadPoolExecutor(4) as pool:
            jobs = {who: pool.submit(try_calls, everyone[who], who, [(x["i"], x["url"], x["method"], full) for x in xs]) for who, xs in allowed.items() if xs}
            refused2 = [(who, code) for who, j in jobs.items() for code in j.result().values() if code != 200]
        if not refused2:
            break
        time.sleep(3)
    failures += [f"phase 2, allowed call refused: {x}" for x in refused2]
    log(f"phase 2: {len(wanted)} allowed calls, {len(refused2)} refused")
    # Straight to the pod address, so that neither the proxy nor the service address hides the result.
    ips = {s: kubectl("-n", m.namespace(s), "get", "pod", s, "-o", "jsonpath={.status.podIP}") for s in m.services}
    open_ports = {}
    for source, ns in (("rogue", "fraud-business"), ("plain", "default")):
        script = "".join(f"printf '{s}:{p} '; nc -z -w 1 {ips[s]} {p} && echo open || echo closed\n" for s in m.services for p in m.mesh["ports"].values())
        for line in kubectl("-n", ns, "exec", "-i", source, "-c", "web", "--", "sh", text=script).splitlines():
            if line.endswith("open"):
                open_ports.setdefault(source, []).append(line.split()[0])
    expected = {"rogue": [f"customer-profile:{m.port('grpc')}"]}  # notification may call it; there the proxy refuses plain text
    if open_ports != expected:
        failures.append(f"phase 2, reachable without a proxy: {open_ports}")
    behind = try_calls("fraud-business", "rogue", [(0, f"http://{ips['customer-profile']}:{m.port('grpc')}/fraud.services.v1.ContactResolutionService/ResolveContactPoints", "POST", None)])
    if behind["0"] != 0:
        failures.append(f"phase 2: a pod without a proxy got {behind['0']} from customer-profile")
    ports = 2 * len(m.services) * len(m.mesh["ports"])
    log(f"phase 2: {ports} ports tried without a proxy, open: {open_ports}, answers: {behind['0'] != 0}")

    version = kubectl("version", "-o", "json")
    lines = [
        "# Test of the policies in a cluster", "",
        f"Written by [mesh_test.py](../../samples/security/mesh_test.py). Kubernetes {json.loads(version)['serverVersion']['gitVersion']}, Istio {ISTIO}, one node in Docker on a laptop. The pods carry the real names, service accounts and generated policies. Each pod answers every request, so a refusal can only come from a policy.", "",
        f"**Result: {'passed' if not failures else 'FAILED'}.**", "",
        "| Phase | What was tried | Calls | Expected | Not as designed |", "|---|---|---|---|---|",
        f"| 1 | Every identity against every method, network open, valid token with all scopes | {tried} | {len(wanted)} allowed, {tried - len(wanted)} get 403 | {len(wrong)} |",
        f"| 1 | Gateway without a token | {len(no_token)} | 403 | {sum(v != 403 for v in no_token.values())} |",
        f"| 1 | Gateway with every scope except the right one | {len(other)} | 403 | {sum(v != 403 for v in other.values())} |",
        f"| 1 | Gateway with a changed signature | {len(forged)} | 401 | {sum(v != 401 for v in forged.values())} |",
        f"| 1 | Pod without a proxy, plain text | {len(plain)} | no answer | {sum(v != 0 for v in plain.values())} |",
        f"| 2 | Allowed calls with network policies and limited proxy view | {len(wanted)} | allowed | {len(refused2)} |",
        f"| 2 | Ports of all services from two pods without a proxy; one wears the label of notification | {ports} | closed, except customer-profile for the disguised one | {0 if open_ports == expected else 'see output'} |",
        f"| 2 | The disguised pod calls customer-profile over that open port | 1 | no answer: it has no certificate | {int(behind['0'] != 0)} |",
        f"| 3 | {count} requests at once to a pod with a limit of {limit} per second | {count} | some get 429 | {burst.get(200, 0)} passed, {burst.get(429, 0)} got 429 |", "",
        "## What each layer catches", "",
        "- **Istio** knows who calls and which method. It stops notification from calling the rule engine, the example on p.14.",
        "- **The network policy** knows only pods and ports. It still holds when a pod has no proxy. It cannot tell GetProfile from UpdateProfile.",
        "- The disguised pod shows why both are needed: the network lets it through to customer-profile, and the missing certificate stops it there.", "",
        "## Not tested", "",
        "- The exit gateway, because the partners do not exist. Its configuration is only checked by `istioctl analyze`.",
        "- Databases and Kafka in the cluster. Their network policies are checked by the matrix check, not by traffic.",
        "- Ejection of broken pods and the connection pools: chaos experiments of Day 14.",
        "- The tokens come from a test key. The address of the identity provider is replaced, nothing else.", ""]
    open(REPORT, "w").write("\n".join(lines))
    for f in failures:
        print("FAIL", f)
    if "--keep" not in sys.argv:
        sh("docker", "rm", "-f", "-v", NAME, check=False)
    log("failed" if failures else "passed")
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    try:
        main()
    except BaseException:
        if "--keep" not in sys.argv:
            subprocess.run(["docker", "rm", "-f", "-v", NAME], capture_output=True)
        raise
