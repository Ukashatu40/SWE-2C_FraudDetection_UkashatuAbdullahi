"""Loads the generated Vault policies into a real Vault and tries what each identity may do (Day 10).

Every service is tried against every path that any service has, so a policy that opens too much is found as well as one
that opens too little. Then the work with the card key is done once: first version, rotation, read by the service.

Usage (repository root): python samples/security/vault_test.py   Needs Docker; about 15 seconds.
"""
import base64
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from security_lib import Model, render, vault_rules  # noqa: E402

IMAGE, NAME, ROOT = "hashicorp/vault:2.2.2", "fraud-vault-test", "test-root"  # a throwaway server in memory


class Vault:
    def __init__(self, address):
        self.address = address

    def call(self, token, method, path, body=None):
        """(status, answer)"""
        kind = "application/merge-patch+json" if method == "PATCH" else "application/json"
        request = urllib.request.Request(f"{self.address}/v1/{path}", method=method, data=None if body is None else json.dumps(body).encode(), headers={"X-Vault-Token": token, "Content-Type": kind})
        try:
            with urllib.request.urlopen(request, timeout=10) as r:
                text = r.read()
                return r.status, json.loads(text) if text else {}
        except urllib.error.HTTPError as e:
            return e.code, {}

    def root(self, method, path, body=None):
        status, answer = self.call(ROOT, method, path, body)
        if status >= 400:
            raise SystemExit(f"setup failed: {method} {path}: {status}")
        return answer

    def token(self, policy):
        return self.root("POST", "auth/token/create", {"policies": [policy], "no_default_policy": True})["auth"]["client_token"]

    def capabilities(self, token, paths):
        answer = self.root("POST", "sys/capabilities", {"token": token, "paths": paths})
        return {p: set(answer[p]) - {"deny"} for p in paths}


def start():
    subprocess.run(["docker", "rm", "-f", NAME], capture_output=True)
    subprocess.run(["docker", "run", "-d", "--name", NAME, "--cap-add", "IPC_LOCK", "-p", "127.0.0.1::8200", "-e", f"VAULT_DEV_ROOT_TOKEN_ID={ROOT}", IMAGE], check=True, capture_output=True)
    port = subprocess.run(["docker", "port", NAME, "8200"], check=True, capture_output=True, text=True).stdout.split(":")[-1].strip()
    vault = Vault(f"http://127.0.0.1:{port}")
    for _ in range(60):
        try:
            if vault.call(ROOT, "GET", "sys/health")[0] == 200:
                return vault
        except OSError:
            pass
        time.sleep(0.5)
    raise SystemExit("Vault does not start")


def test(vault, m):
    errors = []

    def expect(what, got, want):
        if got != want:
            errors.append(f"{what}: {got} instead of {want}")

    files = render(m)
    for path, text in files.items():
        if path.startswith("configs/vault/policies/"):
            vault.root("PUT", f"sys/policies/acl/{os.path.basename(path)[:-4]}", {"policy": text})

    # ---- every service against every path
    wanted = {s: {path.replace("/*", "/sha2-256"): set(caps) for path, caps, _ in vault_rules(m, s)} for s in m.services}
    paths = sorted({p for rules in wanted.values() for p in rules})
    for s, rules in wanted.items():
        for path, got in vault.capabilities(vault.token(s), paths).items():
            expect(f"{s} on {path}", sorted(got), sorted(rules.get(path, set())))

    # ---- the life of a key
    vault.root("POST", "sys/mounts/transit", {"type": "transit"})
    vault.root("POST", "transit/keys/audit-tokens")
    vault.root("POST", "transit/keys/audit-signing", {"type": "ecdsa-p256"})
    rotator, custodian, ingestion, audit = (vault.token(p) for p in ("key-rotator", "key-custodian", "transaction-ingestion", "audit-compliance"))
    card, key = "secret/data/identity/card", lambda b: base64.b64encode(bytes([b]) * 32).decode()
    expect("the job creates version 1", vault.call(rotator, "POST", card, {"data": {"current": 1, "keys": {"1": key(1)}}})[0], 200)
    expect("the job adds version 2", vault.call(rotator, "PATCH", card, {"data": {"keys": {"2": key(2)}}})[0], 200)
    expect("the job makes version 2 the current one", vault.call(rotator, "PATCH", card, {"data": {"current": 2}})[0], 200)
    expect("the job replaces the document", vault.call(rotator, "POST", card, {"data": {"keys": {"3": key(3)}}})[0], 403)
    expect("the job reads", vault.call(rotator, "GET", card)[0], 403)
    status, answer = vault.call(ingestion, "GET", card)
    expect("ingestion reads both versions", (status, answer.get("data", {}).get("data")), (200, {"current": 2, "keys": {"1": key(1), "2": key(2)}}))
    expect("ingestion writes", vault.call(ingestion, "POST", card, {"data": {}})[0], 403)
    expect("another service reads the card key", vault.call(audit, "GET", card)[0], 403)
    expect("the custodian sees the dates", vault.call(custodian, "GET", "secret/metadata/identity/card")[0], 200)
    expect("the custodian reads the card key", vault.call(custodian, "GET", card)[0], 403)
    text = base64.b64encode(b"a contact").decode()
    status, sealed = vault.call(audit, "POST", "transit/encrypt/audit-tokens", {"plaintext": text})
    expect("audit encrypts", status, 200)
    expect("the custodian rotates", vault.call(custodian, "POST", "transit/keys/audit-tokens/rotate")[0], 200)
    expect("the custodian decrypts", vault.call(custodian, "POST", "transit/decrypt/audit-tokens", sealed["data"])[0], 403)
    expect("the custodian exports", vault.call(custodian, "GET", "transit/export/encryption-key/audit-tokens")[0], 403)
    expect("audit still decrypts after the rotation", vault.call(audit, "POST", "transit/decrypt/audit-tokens", {"ciphertext": sealed["data"]["ciphertext"]})[1].get("data", {}).get("plaintext"), text)
    expect("audit signs", vault.call(audit, "POST", "transit/sign/audit-signing/sha2-256", {"input": text})[0], 200)
    expect("ingestion signs for audit", vault.call(ingestion, "POST", "transit/sign/audit-signing/sha2-256", {"input": text})[0], 403)
    return errors, len(m.services) * len(paths)


def main():
    if subprocess.run(["docker", "info"], capture_output=True).returncode:
        print("SKIPPED: Docker does not run")
        return 0
    try:
        errors, tried = test(start(), Model())
    finally:
        subprocess.run(["docker", "rm", "-f", NAME], capture_output=True)
    for e in errors:
        print("FAIL", e)
    print(f"Vault: {tried} combinations of service and path and 16 steps with keys, {len(errors)} not as designed")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
