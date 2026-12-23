"""Sends real alerts through Prometheus and Alertmanager to stand-ins for PagerDuty, Slack, mail and the gateway (Day 12).

  page with metrics -> Prometheus (generated rules) -> Alertmanager (generated routes) -> stand-ins that write down what arrives

The rules, routes, groups, inhibition and time windows are the generated ones. Only waiting times are shortened: "group_wait",
"group_interval" and "repeat_interval" are divided by 30, "for" is 10 to 30 seconds, and everything is read and evaluated every 2 seconds.
So this test shows WHO is told WHAT, and not how fast. Needs Docker. About 3 minutes.
Usage (repository root): python samples/monitoring/alerting_test.py   Writes docs/12-observability/alerting-test-report.md.
"""
import datetime
import http.server
import json
import pathlib
import re
import secrets
import socket
import socketserver
import subprocess
import sys
import tempfile
import threading
import time

import yaml

from monitoring_lib import Monitoring, alert_groups, alertmanager, recording_rule, seconds

PROMETHEUS, ALERTMANAGER = "prom/prometheus:v3.13.7", "prom/alertmanager:v0.35.1"
FASTER, HOST = 30, "host.docker.internal"
REPORT = pathlib.Path("docs/12-observability/alerting-test-report.md")
received, rates, values, lock = [], {}, {}, threading.Lock()  # received: (time, channel, content)
counters, results, started = {}, [], time.time()


def check(what, ok, detail=""):
    results.append((what, bool(ok), str(detail)))
    print(f"[{time.time() - started:4.0f} s] {'ok  ' if ok else 'FAIL'}  {what}" + (f"  {detail}" if detail or not ok else ""), flush=True)


def wait_for(condition, limit=60):
    end = time.time() + limit
    while time.time() < end:
        if (found := condition()):
            return found
        time.sleep(0.2)
    return None


def got(channel, text="", since=0.0):
    with lock:
        return [c for t, ch, c in received if ch == channel and t >= since and text in json.dumps(c)]


class Web(http.server.BaseHTTPRequestHandler):
    """GET gives the metrics of a job, POST is a message of Alertmanager."""

    def do_GET(self):
        job = self.path.strip("/")
        with lock:
            lines = [f"{series} {v}" for (j, series), v in [*counters.items(), *values.items()] if j == job]
        self.answer(200, "\n".join(lines) + "\n", "text/plain; version=0.0.4")

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        with lock:
            received.append((time.time(), self.path.strip("/"), body))
        self.answer(202, '{"status":"success","dedup_key":"x","message":"ok"}', "application/json")

    def answer(self, status, text, kind):
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(text)))
        self.end_headers()
        self.wfile.write(text.encode())

    def log_message(self, *args):
        pass


class Mail(socketserver.StreamRequestHandler):
    """As much SMTP as a mail needs."""

    def handle(self):
        say = lambda t: self.wfile.write((t + "\r\n").encode())  # noqa: E731
        say("220 test")
        while line := self.rfile.readline().decode(errors="replace").strip():
            word = line.split()[0].upper()
            if word == "DATA":
                say("354 go on")
                text = ""
                while (part := self.rfile.readline().decode(errors="replace")) not in (".\r\n", ""):
                    text += part
                with lock:
                    received.append((time.time(), "mail", re.sub(r"=\r?\n", "", text)))
            elif word == "QUIT":
                say("221 bye")
                return
            say("250 ok")


def tick():
    last = time.time()
    while True:
        time.sleep(0.5)
        now = time.time()
        with lock:
            for k, r in rates.items():
                counters[k] = counters.get(k, 0) + r * (now - last)
        last = now


def faster(text):
    return f"{max(1, seconds(text) // FASTER)}s"


def patience(text):
    """At least three readings, so that the start of Prometheus is not an alert; at most half a minute."""
    return f"{min(30, max(10, seconds(text) // FASTER))}s"


def free_port():
    with socket.socket() as s:
        s.bind(("", 0))
        return s.getsockname()[1]


def prometheus_files(m, folder, web, am):
    rules = {"groups": [{**g, "interval": "2s", "rules": [recording_rule(r) for r in g["rules"]]} for g in m.recording] + alert_groups(m, False)["groups"]}
    extra = alert_groups(m, True)["groups"]  # the planned ones too: their metrics come from the stand-in
    for g in extra:
        g["name"] += "-planned"
    rules["groups"] += extra
    for g in rules["groups"]:
        g["interval"] = "2s"
        for r in g["rules"]:
            if "for" in r:
                r["for"] = patience(r["for"])
    # Shortened, 1m and 1m15s both become 10 s. A hidden alert still waits one evaluation (2 s) longer than its cause, as
    # check_monitoring.py demands of the real values; otherwise the order of the two would be chance again.
    waits = {r["alert"]: r for g in rules["groups"] for r in g["rules"] if "alert" in r}
    for _ in m.alerts:  # enough rounds for the longest chain; inhibition has no circle (check_monitoring.py)
        for a in m.alerts:
            for t in a["hides"]:
                if a["name"] in waits and t in waits:
                    least = seconds(waits[a["name"]].get("for", "0s")) + 2
                    if seconds(waits[t].get("for", "0s")) < least:
                        waits[t]["for"] = f"{least}s"
    (folder / "rules.yml").write_text(yaml.safe_dump(rules, width=100000))
    jobs = sorted({j for j, _ in [*rates, *values]} - {"nobody"})
    (folder / "prometheus.yml").write_text(yaml.safe_dump({"global": {"scrape_interval": "2s", "evaluation_interval": "2s"}, "rule_files": ["rules.yml"], "alerting": {"alertmanagers": [{"static_configs": [{"targets": [f"{HOST}:{am}"]}]}]},
                                                           "scrape_configs": [{"job_name": j, "metrics_path": f"/{j}", "static_configs": [{"targets": [f"{HOST}:{web}"]}]} for j in jobs]}))


def alertmanager_file(m, folder, web, smtp):
    c = yaml.safe_load(alertmanager(m))
    for r in [c["route"], *c["route"]["routes"]]:
        wait = seconds(r.get("group_wait", "0s"))  # as in production
        for k in ("group_wait", "group_interval", "repeat_interval"):
            if k in r:
                r[k] = faster(r[k])
        # Inhibition needs the cause in Alertmanager before its consequence is sent. Divided by 30, group_wait (1 s) would be
        # shorter than one evaluation (2 s); production waits 10 s against 15 s evaluations. At least two evaluations here.
        if wait > 0:
            r["group_wait"] = f"{max(4, wait // FASTER)}s"
    c["global"] = {"smtp_from": c["global"]["smtp_from"], "smtp_smarthost": f"{HOST}:{smtp}", "smtp_require_tls": False}
    (folder / "secrets").mkdir()
    for r in c["receivers"]:
        for p in r.get("pagerduty_configs", []):
            (folder / "secrets" / pathlib.Path(p["routing_key_file"]).name).write_text(secrets.token_hex(16))
            p["url"] = f"http://{HOST}:{web}/{r['name']}"
        for w in r.get("webhook_configs", []):
            w["url"] = f"http://{HOST}:{web}/{r['name']}"
    (folder / "secrets" / "slack-webhook").write_text(f"http://{HOST}:{web}/slack")
    now = datetime.datetime.now(datetime.UTC)  # the daily window is open now, the weekly one is not
    windows = {"daily-digest": [{}], "weekly-review": [{"weekdays": [(now + datetime.timedelta(days=3)).strftime("%A").lower()]}]}
    c["time_intervals"] = [{"name": t["name"], "time_intervals": windows[t["name"]]} for t in c["time_intervals"]]
    (folder / "alertmanager.yml").write_text(yaml.safe_dump(c, width=100000))


def main():
    m, containers = Monitoring(), []
    e = 'envoy_cluster_upstream_rq_xx{envoy_cluster_name="transaction-ingestion",envoy_response_code_class="%s"}'
    healthy = {("api-gateway", e % 2): 100, ("api-gateway", e % 5): 0, ("api-gateway", 'envoy_cluster_ext_authz_error{envoy_cluster_name="transaction-ingestion"}'): 0,
               ("transaction-ingestion", 'submission_seconds_count{result="AUTO_APPROVE"}'): 100, ("transaction-ingestion", 'submission_seconds_count{result="UNAVAILABLE"}'): 0,
               ("transaction-ingestion", 'service_calls_failed_total{call="ComputeScore",reason="UNAVAILABLE"}'): 0,
               ("gateway-guard", 'client_decisions_total{client_id="acquirer-large-1",action="AUTO_APPROVE"}'): 60, ("gateway-guard", 'client_decisions_total{client_id="acquirer-large-1",action="AUTO_DECLINE"}'): 1,
               ("gateway-guard", 'client_decisions_total{client_id="acquirer-2",action="AUTO_APPROVE"}'): 40, ("gateway-guard", 'gateway_check_seconds_count{route="submit-transaction",outcome="UNAUTHENTICATED"}'): 0}
    rates.update(healthy)
    values.update({("risk-scoring", 'circuit_breaker_open{call="Score"}'): 0, ("terminal-correlation", 'terminal_incident_stores{incident="7",signature="s"}'): 0,
                   ("terminal-correlation", 'terminal_incident_terminals{incident="7",signature="s"}'): 0, ("vault", "vault_core_unsealed"): 1, ("platform", "platform_cost_month_to_date"): 1, ("platform", "platform_cost_budget"): 1e9})
    class Server(http.server.ThreadingHTTPServer):
        request_queue_size = 64
    web, smtp = Server(("0.0.0.0", 0), Web), socketserver.ThreadingTCPServer(("0.0.0.0", 0), Mail)
    for target in (web.serve_forever, smtp.serve_forever, tick):
        threading.Thread(target=target, daemon=True).start()
    work = pathlib.Path(tempfile.mkdtemp(prefix="alerting-test-")).resolve()
    am_port, prom_port = free_port(), free_port()
    prometheus_files(m, work, web.server_port, am_port)
    alertmanager_file(m, work, web.server_port, smtp.server_address[1])
    subprocess.run(["chmod", "-R", "a+rX", str(work)], check=True)

    def run(image, port, inside, *args):
        containers.append(subprocess.run(["docker", "run", "-d", "--rm", "-p", f"{port}:{inside}", "--add-host", f"{HOST}:host-gateway", "-v", f"{work}:/etc/{args[0]}:ro", image, *args[1:]], check=True, capture_output=True, text=True).stdout.strip())

    try:
        run(ALERTMANAGER, am_port, 9093, "alertmanager", "--config.file=/etc/alertmanager/alertmanager.yml", "--storage.path=/alertmanager", "--cluster.listen-address=")
        run(PROMETHEUS, prom_port, 9090, "prometheus", "--config.file=/etc/prometheus/prometheus.yml", "--storage.tsdb.path=/prometheus", "--rules.alert.resend-delay=2s")  # an alert is valid for 4 times this value after the last sign of life; the default is 1 minute

        # 1. a quiet platform
        check("the heartbeat arrives", wait_for(lambda: len(got("heartbeat")) >= 2, 90))
        def ask(query):
            out = subprocess.run(["curl", "-s", "-G", f"http://127.0.0.1:{prom_port}/api/v1/query", "--data-urlencode", f"query={query}"], capture_output=True, text=True).stdout
            return json.loads(out)["data"]["result"]
        jobs = len({j for j, _ in [*rates, *values]})
        check("Prometheus reads every source", wait_for(lambda: len(ask("up == 1")) == jobs and not ask('ALERTS{severity="P1"}'), 60))
        quiet = time.time()
        time.sleep(15)  # nothing is expected, so there is nothing to wait for
        noise = [c for t, ch, c in received if t > quiet and ch.startswith("page") and c["event_action"] == "trigger"]
        check("a healthy platform pages nobody", not noise, noise[:1])

        # 2. risk-scoring fails for 5% of the payments
        mark = time.time()
        rates.update({("api-gateway", e % 5): 5, ("api-gateway", e % 2): 95, ("transaction-ingestion", 'submission_seconds_count{result="UNAVAILABLE"}'): 5, ("transaction-ingestion", 'submission_seconds_count{result="AUTO_APPROVE"}'): 95,
                      ("transaction-ingestion", 'service_calls_failed_total{call="ComputeScore",reason="UNAVAILABLE"}'): 5})
        page = wait_for(lambda: got("page-operations", "RiskScoringUnavailable", mark))
        check("P1 goes to PagerDuty with high urgency", page and page[0]["event_action"] == "trigger" and page[0]["payload"]["severity"] == "critical", page and page[0]["payload"]["summary"])
        check("the page has a link to its runbook", page and "/RiskScoringUnavailable" in json.dumps(page[0]["payload"]["custom_details"]))

        check("its consequence IngestionUnavailable fires as well", wait_for(lambda: ask('ALERTS{alertname="IngestionUnavailable",alertstate="firing"}')))
        time.sleep(10)
        early = got("page-operations", "IngestionUnavailable", mark)
        check("and is hidden behind the cause", not early, f"{len(early)} pages about it")
        check("a P1 is not repeated in Slack", not got("slack", "RiskScoringUnavailable"))

        # 3. repaired
        rates.update(healthy)
        check("PagerDuty hears when it is over", wait_for(lambda: [c for c in got("page-operations", "RiskScoringUnavailable", mark) if c["event_action"] == "resolve"] or [c for c in got("page-operations", since=mark) if c["event_action"] == "resolve"], 120))

        # 4. a card test at one client
        mark = time.time()
        rates[("gateway-guard", 'client_decisions_total{client_id="acquirer-large-1",action="AUTO_DECLINE"}')] = 40
        hook = wait_for(lambda: got("gateway-guard", "ClientFraudRateHigh", mark), 90)
        labels = hook and hook[0]["alerts"][0]["labels"]
        check("the gateway is told which client is attacked", hook and hook[0]["alerts"][0]["status"] == "firing" and (labels["alertname"], labels["client_id"]) == ("ClientFraudRateHigh", "acquirer-large-1"), labels)
        check("people are told too: Slack, and PagerDuty with low urgency", wait_for(lambda: got("slack", "acquirer-large-1", mark) and [c for c in got("follow-up-security", since=mark) if c["payload"]["severity"] == "warning"]))
        check("the gateway hears it again and again, because it forgets after 10 minutes", wait_for(lambda: len(got("gateway-guard", since=mark)) >= 3, 60))
        check("the other client is left alone", not got("gateway-guard", "acquirer-2"))
        rates.update(healthy)

        # 5. the Target case
        mark = time.time()
        values[("terminal-correlation", 'terminal_incident_stores{incident="7",signature="s"}')] = 1
        values[("terminal-correlation", 'terminal_incident_terminals{incident="7",signature="s"}')] = 3
        check("two or more terminals in one store page the security team", wait_for(lambda: got("page-security", "TerminalIncidentOpen", mark)))
        values[("terminal-correlation", 'terminal_incident_stores{incident="7",signature="s"}')] = 4
        check("the fourth store pages again, as a campaign", wait_for(lambda: got("page-security", "TerminalIncidentSpreads", mark)))
        check("the operations team is not woken up for it", not got("page-operations", "Terminal"))

        # 6. mails
        values[("risk-scoring", 'circuit_breaker_open{call="Score"}')] = 1
        rates[("gateway-guard", 'gateway_check_seconds_count{route="submit-transaction",outcome="UNAUTHENTICATED"}')] = 50
        values[("platform", "platform_cost_month_to_date")] = 2e9
        # CredentialGuessing reads rate(...[5m]), which divides by the whole 5 minutes: a counter that has just started needs
        # about 60 s at 50 per second to pass 10, then its wait and one group_interval. About 100 s on a quiet laptop.
        mail = wait_for(lambda: [c for c in got("mail") if "CircuitOpen" in c and "CredentialGuessing" in c], 240)
        check("P3 alerts arrive together in one mail", mail, mail and re.search(r"Subject: (.*)", mail[-1])[1].strip())
        waiting = lambda: json.loads(subprocess.run(["curl", "-s", "-G", f"http://127.0.0.1:{am_port}/api/v2/alerts", "--data-urlencode", 'filter=alertname="CostOverBudget"'], capture_output=True, text=True).stdout)  # noqa: E731
        check("the weekly P4 alert reaches Alertmanager", wait_for(waiting, 60))
        time.sleep(10)
        check("but its mail waits for Monday", not [c for c in got("mail") if "CostOverBudget" in c])

        # 7. Prometheus dies
        subprocess.run(["docker", "kill", containers[-1]], check=True, capture_output=True)
        stopped = wait_for(lambda: time.time() - max(t for t, ch, _ in received if ch == "heartbeat") > 20, 90)
        check("without Prometheus the heartbeat stops, which is the alarm of the outside service", stopped)
    finally:
        for c in containers:
            subprocess.run(["docker", "rm", "-f", c], capture_output=True)
    ok = sum(r[1] for r in results)
    lines = ["# Alerting test", "", "Written by [alerting_test.py](../../samples/monitoring/alerting_test.py). Do not edit.", "",
             f"Real {PROMETHEUS} and {ALERTMANAGER} with the generated rules, routes, groups and inhibition. PagerDuty, Slack, mail and the gateway are stand-ins that write down what arrives. "
             f"Waiting times are about {FASTER} times shorter, so the test shows who is told what, and not how fast. The escalation after 5 and 30 minutes happens at PagerDuty and cannot be tested here.", "", f"{ok} of {len(results)} checks passed.", "",
             "| Check | Result |", "|---|---|", *(f"| {w} | {'passed' if o else 'FAILED'} |" for w, o, _ in results), ""]
    REPORT.write_text("\n".join(lines), encoding="utf-8")
    print(f"{ok} of {len(results)} checks passed")
    sys.exit(ok != len(results))


if __name__ == "__main__":
    main()
