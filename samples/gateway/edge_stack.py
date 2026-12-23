"""Starts gateways for tests: Envoy with the generated configuration, and gateway-guard next to it (Day 11).

Only addresses and certificates differ from configs/gateway/envoy.yaml. Used by gateway_test.py and by
samples/platform/smoke_test.py.
"""
import base64
import http.client
import http.server
import json
import os
import pathlib
import random
import socket
import ssl
import subprocess
import sys
import threading
import time
import urllib.request

import yaml

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "samples/gateway"))
from gateway_lib import Dumper, Gateway, envoy, secrets  # noqa: E402

HOST = "api.shieldpay.example"
ports = iter(random.sample(range(30000, 32000), 400))


def free_port():
    for port in ports:
        with socket.socket() as s:
            try:
                s.bind(("0.0.0.0", port))
                return port
            except OSError:
                continue
    raise SystemExit("no free port")


def sh(*cmd, **kw):
    r = subprocess.run([str(c) for c in cmd], capture_output=True, text=True, **kw)
    if r.returncode:
        raise SystemExit(f"failed: {' '.join(map(str, cmd))[:300]}\n{r.stdout[-1000:]}\n{r.stderr[-3000:]}")
    return r.stdout.strip()


def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


class Certificates:
    """One authority for the server and one for partners, as in production."""

    def __init__(self, work):
        self.dir = work / "tls"
        self.dir.mkdir()
        for ca in ("server-ca", "partners", "stranger-ca"):
            sh("openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", self.dir / f"{ca}.key", "-out", self.dir / f"{ca}.pem", "-days", "2", "-subj", f"/CN={ca}", "-addext", "keyUsage=critical,keyCertSign")
        self.issue("tls", "server-ca", HOST)
        self.issue("acquirer", "partners", "acquirer-large-1")
        self.issue("other-partner", "partners", "merchant-small-1")
        self.issue("stranger", "stranger-ca", "stranger")
        sh("openssl", "genrsa", "-out", self.dir / "token.key", "2048")
        sh("openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048", "-out", self.dir / "gateway-signing.key")
        for f in self.dir.iterdir():
            f.chmod(0o644)  # Envoy runs as another user in its container; the keys live as long as the test
        self.dir.chmod(0o755)

    def issue(self, name, ca, cn):
        request, ext = self.dir / f"{name}.csr", self.dir / f"{name}.ext"
        ext.write_text(f"subjectAltName=DNS:{cn}\nextendedKeyUsage=serverAuth,clientAuth\nauthorityKeyIdentifier=keyid\nsubjectKeyIdentifier=hash\n")
        sh("openssl", "req", "-newkey", "rsa:2048", "-nodes", "-keyout", self.dir / f"{name}.key", "-out", request, "-subj", f"/CN={cn}")
        sh("openssl", "x509", "-req", "-in", request, "-CA", self.dir / f"{ca}.pem", "-CAkey", self.dir / f"{ca}.key", "-CAcreateserial", "-days", "2", "-extfile", ext, "-out", self.dir / f"{name}.crt")

    def thumbprint(self, name):
        der = subprocess.run(["openssl", "x509", "-in", self.dir / f"{name}.crt", "-outform", "DER"], capture_output=True, check=True).stdout
        import hashlib
        return b64(hashlib.sha256(der).digest())


class IdentityProvider:
    """Public keys and a token endpoint. Signs whatever a test asks for."""

    def __init__(self, certificates, jwt):
        self.key, self.jwt, self.issued = certificates.dir / "token.key", jwt, []
        modulus = sh("openssl", "rsa", "-in", self.key, "-noout", "-modulus").split("=")[1]
        jwks = json.dumps({"keys": [{"kty": "RSA", "kid": "k1", "alg": "RS256", "use": "sig", "n": b64(bytes.fromhex(modulus)), "e": "AQAB"}]}).encode()
        outer = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def answer(self, body):
                self.send_response(200)
                self.send_header("content-type", "application/json")
                self.send_header("content-length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def do_GET(self):
                self.answer(jwks)

            def do_POST(self):
                form = dict(p.split("=", 1) for p in self.rfile.read(int(self.headers["content-length"])).decode().split("&"))
                outer.issued.append(form)
                self.answer(json.dumps({"access_token": outer.token(form["client_id"], "transactions:submit"), "expires_in": 900, "token_type": "Bearer"}).encode())

            def log_message(self, *args):
                pass

        self.port = free_port()
        server = http.server.ThreadingHTTPServer(("0.0.0.0", self.port), Handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()

    def token(self, client, scope, alg="RS256", kid="k1", roles=None, certificate=None, **changes):
        now = int(time.time())
        claims = {"iss": self.jwt["issuer"], "aud": self.jwt["audience"], "sub": client, "iat": now, "exp": now + 900, "scope": scope, "markets": "IN", **({"roles": roles} if roles else {"client_id": client})}
        if certificate:
            claims["cnf"] = {"x5t#S256": certificate}
        claims = {k: v for k, v in {**claims, **changes}.items() if v is not None}
        text = b64(json.dumps({"alg": alg, "kid": kid, "typ": "JWT"}).encode()) + "." + b64(json.dumps(claims).encode())
        if alg == "none":
            return text + "."
        if alg == "HS256":  # signed with the public key, the classic confusion attack
            import hashlib
            import hmac
            public = subprocess.run(["openssl", "rsa", "-in", self.key, "-pubout"], capture_output=True, check=True).stdout
            return text + "." + b64(hmac.new(public, text.encode(), hashlib.sha256).digest())
        return text + "." + b64(subprocess.run(["openssl", "dgst", "-sha256", "-sign", self.key], input=text.encode(), capture_output=True, check=True).stdout)


class Edge:
    """One gateway: Envoy in a container and the guard as a Java process."""

    def __init__(self, work, name, certificates, idp, redis, upstreams, clients=None, java_options=(), guard_env=None, network=None):
        """upstreams: cluster name to a port on this machine (the services), or to (container, port) on the Docker network
        given (otel-collector when traces are wanted). A port published on 127.0.0.1 is reached through host.docker.internal
        on Docker Desktop, but not on Linux, where that name is the bridge; containers therefore talk on their network."""
        self.name, self.log_file = name, work / f"guard-{name}.log"
        self.port, self.stats, self.grpc, self.http = free_port(), free_port(), free_port(), free_port()
        config = envoy(Gateway(ROOT))
        for c in config["static_resources"]["clusters"]:
            where = c["load_assignment"]["endpoints"][0]["lb_endpoints"][0]["endpoint"]["address"]["socket_address"]
            if c["name"] == "identity-provider":
                where.update(address="host.docker.internal", port_value=idp.port)
                del c["transport_socket"]
            elif c["name"] == "guard":
                c["type"] = "STRICT_DNS"
                where.update(address="host.docker.internal", port_value=self.grpc)
            elif c["name"] in upstreams:
                target = upstreams[c["name"]]
                host, port = target if isinstance(target, tuple) else ("host.docker.internal", target)
                where.update(address=host, port_value=port)
            if c["type"] in ("STRICT_DNS", "LOGICAL_DNS"):
                c["dns_lookup_family"] = "V4_ONLY"
        folder = work / f"envoy-{name}"
        folder.mkdir()
        folder.chmod(0o755)
        files = {"envoy": config, **{f"secret-{n}": d for n, d in secrets(Gateway(ROOT)).items()}}
        for file, content in files.items():
            (folder / f"{file}.yaml").write_text(yaml.dump(content, Dumper=Dumper, sort_keys=False))
        sh(sys.executable, "-m", "grpc_tools.protoc", f"-I{ROOT / 'api-specs/protobuf'}", "--include_imports", f"--descriptor_set_out={folder / 'api.desc'}", *(ROOT / "api-specs/protobuf/fraud").rglob("*.proto"))
        jar = next((ROOT / "samples/platform/gateway-guard/target").glob("gateway-guard-*.jar"))
        self.guard = subprocess.Popen([os.environ.get("JAVA", "java"), "--enable-native-access=ALL-UNNAMED", *java_options, "-jar", str(jar)], stdout=open(self.log_file, "w"), stderr=subprocess.STDOUT, env={
            **os.environ, "HTTP_PORT": str(self.http), "GRPC_PORT": str(self.grpc), "CONFIG_DIR": str(ROOT / "configs"), "OPENAPI_FILE": str(ROOT / "api-specs/openapi/fraud-api.v1.yaml"), "REDIS_URI": f"redis://{redis}",
            "TOKEN_ENDPOINT": f"http://127.0.0.1:{idp.port}/oauth2/token", "SIGNING_KEY_FILE": str(certificates.dir / "gateway-signing.key"), **({"CLIENTS_FILE": str(clients)} if clients else {}), **(guard_env or {})})
        self.container = sh("docker", "run", "-d", "--rm", *(("--network", network) if network else ()), "--add-host", "host.docker.internal:host-gateway", "-p", f"127.0.0.1:{self.port}:8443", "-p", f"127.0.0.1:{self.stats}:8082",
                            *(x for f in [*(f"{n}.yaml" for n in files), "api.desc"] for x in ("-v", f"{folder / f}:/etc/envoy/{f}:ro")), "-v", f"{certificates.dir}:/etc/envoy/tls", f"envoyproxy/envoy:v{Gateway(ROOT).edge['envoy']['version']}")

    def wait(self):
        deadline = time.monotonic() + 90
        for url in (f"http://127.0.0.1:{self.http}/actuator/health/readiness", f"http://127.0.0.1:{self.stats}/ready"):
            while True:
                try:
                    with urllib.request.urlopen(url, timeout=2) as r:
                        if r.status == 200:
                            break
                except OSError:
                    pass
                if time.monotonic() > deadline or self.guard.poll() is not None:
                    raise SystemExit(f"gateway {self.name} did not start\n{self.log_file.read_text()[-3000:]}\n{self.logs()[-2000:]}")
                time.sleep(0.2)

    def logs(self):
        r = subprocess.run(["docker", "logs", self.container], capture_output=True, text=True)
        return r.stdout + r.stderr

    def access_log(self):
        return [json.loads(line) for line in self.logs().splitlines() if line.startswith("{")]

    def metric(self, name):
        with urllib.request.urlopen(f"http://127.0.0.1:{self.http}/actuator/prometheus", timeout=5) as r:
            return sum(float(line.rsplit(" ", 1)[1]) for line in r.read().decode().splitlines() if line.startswith(name))

    def stop(self):
        self.guard.terminate()
        subprocess.run(["docker", "rm", "-f", self.container], capture_output=True)


class Client:
    """One connection to one gateway."""

    def __init__(self, edge, certificates, certificate=None, timeout=10, version=None):
        context = ssl.create_default_context(cafile=str(certificates.dir / "server-ca.pem"))
        if certificate:
            context.load_cert_chain(certificates.dir / f"{certificate}.crt", certificates.dir / f"{certificate}.key")
        if version:
            context.maximum_version = version
        self.args = (edge.port, context, timeout)
        self.connect()

    def connect(self):
        port, context, timeout = self.args
        self.http = http.client.HTTPSConnection(HOST, port, timeout=timeout, context=context)
        raw = socket.create_connection(("127.0.0.1", port), timeout=timeout)
        raw.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        self.http.sock = context.wrap_socket(raw, server_hostname=HOST)

    def send(self, method, path, token=None, body=None, **headers):
        """(status, headers, JSON or text)"""
        h = {k.replace("_", "-"): v for k, v in headers.items()}
        if token:
            h["authorization"] = f"Bearer {token}"
        data = json.dumps(body) if isinstance(body, (dict, list)) else body
        if data is not None:
            h.setdefault("content-type", "application/json")
        if self.http.sock is None:
            self.connect()
        try:
            self.http.request(method, path, data, h)
            r = self.http.getresponse()
        except (http.client.RemoteDisconnected, ConnectionError):  # the gateway closed an idle connection
            self.connect()
            self.http.request(method, path, data, h)
            r = self.http.getresponse()
        text = r.read().decode()
        if r.will_close:
            self.http.close()
            self.http.sock = None
        try:
            return r.status, {k.lower(): v for k, v in r.getheaders()}, json.loads(text) if text else None
        except ValueError:
            return r.status, {k.lower(): v for k, v in r.getheaders()}, text


def order(reference, pan=None, token="4000000000000002"[:6] + "tok", **changes):
    """The smallest payment that the contract accepts."""
    now = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    return {"channelReference": reference, **({"pan": pan} if pan else {"networkToken": token}), "amount": {"amountMinor": "90000", "currency": "INR"}, "channel": "CHANNEL_ECOMMERCE",
            "merchant": {"merchantId": "m-1", "mcc": "5411", "country": "IN"}, "transactionTime": now, "market": "IN", "deviceFingerprintId": "device-1", "ipAddress": "203.0.113.9", **changes}
