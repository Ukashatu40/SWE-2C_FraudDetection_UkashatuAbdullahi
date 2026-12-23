"""The tracing back end for tests on the laptop (Day 13): the Collector with configs/otel/laptop-collector.yaml and Jaeger in
memory, on their own Docker network, with the pinned versions of configs/observability/tracing.yaml.

`java(service)` gives the options and environment that put the OpenTelemetry agent into a Java service.
"""
import datetime
import json
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request

from observability_lib import Observability


def _docker(*args):
    return subprocess.run(["docker", *args], check=True, capture_output=True, text=True).stdout.strip()


class TraceStack:
    def __init__(self, root, name):
        o = Observability(root)
        self.root, self.name, self.settings = root, name, o.tracing
        versions = o.tracing["versions"]
        self.decision_wait_s = o.tracing["sampling"]["decision_wait_s_laptop"]
        self.containers = []
        _docker("network", "create", name)
        self.network = name
        self.query_port = self._start(f"jaegertracing/jaeger:{versions['jaeger']}", f"{name}-jaeger", 16686, "--network-alias", "jaeger")
        self.otlp_port = self._start(f"otel/opentelemetry-collector-contrib:{versions['collector']}", f"{name}-collector", 4317,
                                     "-v", f"{root}/configs/otel/laptop-collector.yaml:/etc/otel.yaml:ro", command=["--config=/etc/otel.yaml"])
        self.collector = (f"{name}-collector", 4317)  # for containers on self.network; processes use 127.0.0.1:otlp_port
        self.agent = next((root / "samples/platform/observability/target/otel").glob("opentelemetry-javaagent.jar"))

    def _start(self, image, name, port, *options, command=()):
        _docker("run", "-d", "--rm", "--name", name, "--network", self.network, "-p", f"127.0.0.1::{port}", *options, image, *command)
        self.containers.append(name)
        deadline = time.monotonic() + 60
        while "Everything is ready" not in (logs := subprocess.run(["docker", "logs", name], capture_output=True, text=True)).stdout + logs.stderr:
            if time.monotonic() > deadline:
                raise SystemExit(f"{image} did not start:\n{(logs.stdout + logs.stderr)[-2000:]}")
            time.sleep(0.2)
        return int(_docker("port", name, str(port)).split()[0].rsplit(":", 1)[1])

    def java(self, service):
        """(JVM options, environment) for one service."""
        env = {**self.settings["agent"]["env"], "OTEL_SERVICE_NAME": service, "OTEL_EXPORTER_OTLP_ENDPOINT": f"http://127.0.0.1:{self.otlp_port}",
               "OTEL_RESOURCE_ATTRIBUTES": "deployment.environment.name=laptop"}
        # -Xshare:off as in the images: their jlink runtime has no CDS archive. A full JDK has one, and with the agent on
        # the boot class path it prints a VM warning that is not JSON (seen on the Linux machines of GitHub).
        return ["-Xshare:off", f"-javaagent:{self.agent}"], env

    def _get(self, path, **query):
        url = f"http://127.0.0.1:{self.query_port}{path}" + (f"?{urllib.parse.urlencode(query)}" if query else "")
        try:
            # A search of up to 10,000 traces in the in-memory Jaeger took more than 60 s once on a busy laptop (Day 14)
            with urllib.request.urlopen(url, timeout=180) as r:
                return json.loads(r.read())
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return {"data": []}
            raise

    def trace(self, trace_id):
        data = self._get(f"/api/traces/{trace_id}").get("data") or []
        return data[0] if data else None

    def search(self, service, attributes=None, limit=10000):
        """Ids of the stored traces with a span of the service that carries the attributes. Jaeger 2.23 answers
        the search of its old API (/api/traces?service=) with nothing, the API v3 works, with at most 10,000 traces per search; the trace itself comes from trace()."""
        now = datetime.datetime.now(datetime.timezone.utc)
        query = {"query.service_name": service, "query.search_depth": limit,
                 "query.start_time_min": (now - datetime.timedelta(hours=2)).isoformat().replace("+00:00", "Z"), "query.start_time_max": now.isoformat().replace("+00:00", "Z")}
        if attributes:
            query["query.attributes"] = json.dumps(attributes)
        found = self._get("/api/v3/traces", **query).get("result", {}).get("resourceSpans", [])
        return sorted({span["traceId"] for r in found for scope in r.get("scopeSpans", []) for span in scope.get("spans", [])})

    @staticmethod
    def services(trace):
        return {p["serviceName"] for p in trace["processes"].values()}

    @staticmethod
    def spans(trace, service=None, kind=None):
        names = {k: p["serviceName"] for k, p in trace["processes"].items()}
        return [s for s in trace["spans"] if (service is None or names[s["processID"]] == service)
                and (kind is None or any(t["key"] == "span.kind" and t["value"] == kind for t in s["tags"]))]

    def stop(self):
        if self.containers:
            subprocess.run(["docker", "rm", "-f", *self.containers], capture_output=True)
        subprocess.run(["docker", "network", "rm", self.network], capture_output=True)
