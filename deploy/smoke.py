"""Bounded deployment smoke; creates three simulated transactions and restarts the demo."""
import hashlib
import json
import os
from pathlib import Path
import secrets
import subprocess
import time
import urllib.error
import urllib.request
import uuid

COMPOSE = ["docker", "compose", "--env-file", ".env.demo"]


def check(condition, message):
    if not condition:
        raise RuntimeError(message)


def compose(*args, sql=None):
    return subprocess.run([*COMPOSE, *args], input=sql, text=True, check=True,
                          stdout=subprocess.PIPE).stdout.strip()


def sql_as(role, sql):
    password_name = {"ledgercore_migrator": "DEMO_MIGRATOR_PASSWORD",
                     "ledgercore_runtime": "DEMO_RUNTIME_PASSWORD"}[role]
    # Password comes from the DB container environment, never command arguments or output.
    return compose("exec", "-T", "db", "sh", "-c",
                   f'PGPASSWORD="${password_name}" exec psql -XAt -v ON_ERROR_STOP=1 '
                   f'-h 127.0.0.1 -U {role} -d ledgercore_demo', sql=sql)


def api(base, path, status=200, token=None, body=None, key=None):
    headers = {}
    if token:
        headers["Authorization"] = "Bearer " + token
    if key:
        headers["Idempotency-Key"] = key
    if body is not None:
        headers["Content-Type"] = "application/json"
    request = urllib.request.Request(base + path, headers=headers,
                                     data=None if body is None else json.dumps(body).encode())
    try:
        with urllib.request.urlopen(request, timeout=5) as response:
            actual, raw = response.status, response.read()
    except urllib.error.HTTPError as response:
        actual, raw = response.code, response.read()
    check(actual == status, f"{path}: expected HTTP {status}, received {actual}")
    return json.loads(raw) if raw else None


def wait_health(base):
    for _ in range(90):
        try:
            if api(base, "/actuator/health") == {"status": "UP"}:
                return
        except (OSError, RuntimeError):
            pass
        time.sleep(2)
    raise RuntimeError("Demo health did not become UP")


def exercise(base, provision, restart):
    wait_health(base)
    user, admin, other = (secrets.token_hex(32) for _ in range(3))
    for role, token in (("USER", user), ("ADMIN", admin), ("USER", other)):
        digest = hashlib.sha256(token.encode("ascii")).hexdigest()
        provision(f"INSERT INTO api_principal(id,role,token_hash) VALUES "
                  f"('{uuid.uuid4()}','{role}',decode('{digest}','hex'));")
    prefix = "/api/v1"
    api(base, prefix + "/accounts", 401)
    a = api(base, prefix + "/accounts", 201, user, {})["accountId"]
    b = api(base, prefix + "/accounts", 201, other, {})["accountId"]
    api(base, prefix + f"/accounts/{b}", 404, user)
    funding = {"destinationAccountId": a, "currency": "INR", "amountMinor": 100000}
    api(base, prefix + "/admin/funding", 403, user, funding, str(uuid.uuid4()))
    before = api(base, prefix + "/admin/reconciliation", token=admin)
    check(not before["discrepancies"], "Initial reconciliation failed")
    fund_key, transfer_key, reverse_key = (str(uuid.uuid4()) for _ in range(3))
    fund = api(base, prefix + "/admin/funding", 201, admin, funding, fund_key)
    transfer = {"sourceAccountId": a, "destinationAccountId": b,
                "currency": "INR", "amountMinor": 25000}
    posted = api(base, prefix + "/transfers", 201, user, transfer, transfer_key)
    check(api(base, prefix + "/transfers", 201, user, transfer, transfer_key) == posted,
          "Transfer replay changed")
    for token, account, expected in ((user, a, 75000), (other, b, 25000)):
        check(api(base, prefix + f"/accounts/{account}", token=token)["balanceMinor"] == expected,
              "Incorrect transfer balance")
    journal = api(base, prefix + f"/transactions/{posted['transactionId']}/journal", token=other)
    check(sorted((p["direction"], p["amountMinor"]) for p in journal["postings"]) ==
          [("CREDIT", 25000), ("DEBIT", 25000)], "Journal not balanced")
    reversal = {"originalTransactionId": posted["transactionId"]}
    reversed_receipt = api(base, prefix + "/admin/reversals", 201, admin, reversal, reverse_key)
    check(reversed_receipt["reversalOf"] == posted["transactionId"], "Wrong reversal link")
    ids = {r["transactionId"] for r in (fund, posted, reversed_receipt)}

    def verify():
        for token, account, expected in ((user, a, 100000), (other, b, 0)):
            check(api(base, prefix + f"/accounts/{account}", token=token)["balanceMinor"] == expected,
                  "Incorrect restored balance")
        report = api(base, prefix + "/admin/reconciliation", token=admin)
        check(not report["discrepancies"] and
              report["transactionsChecked"] == before["transactionsChecked"] + 3,
              "Reconciliation or unique commit count failed")
        for _ in range(45):
            events = api(base, prefix + "/admin/outbox/events?limit=100", token=admin)
            delivered = {event["eventId"] for event in events if event["state"] == "DELIVERED"}
            if ids <= delivered:
                return
            time.sleep(1)
        raise RuntimeError("Expected three local event deliveries")

    verify()
    restart()
    wait_health(base)
    check(api(base, prefix + "/admin/funding", 201, admin, funding, fund_key) == fund,
          "Funding receipt lost after restart")
    check(api(base, prefix + "/transfers", 201, user, transfer, transfer_key) == posted,
          "Transfer receipt lost after restart")
    check(api(base, prefix + "/admin/reversals", 201, admin, reversal, reverse_key) == reversed_receipt,
          "Reversal receipt lost after restart")
    verify()
    print("PASS: role isolation, funding, transfer, balanced journal, reversal, three deliveries, "
          "restart replay, restored balances and independent reconciliation.")


def main():
    # The generated file contains only ASCII key=value lines; no secrets are printed.
    env = dict(line.split("=", 1) for line in Path(".env.demo").read_text().splitlines()
               if line and not line.startswith("#"))
    base = "http://127.0.0.1:" + str(int(os.environ.get("DEMO_PORT", env.get("DEMO_PORT", "8080"))))
    wait_health(base)
    check(compose("exec", "-T", "app", "id", "-u") == "10001", "App must run non-root")
    sql_as("ledgercore_runtime", Path("deploy/privileges.sql").read_text())
    print("PASS: restricted database role and projection write denial.")

    def restart():
        compose("stop", "app")
        compose("restart", "db")
        compose("up", "-d", "--wait", "--wait-timeout", "120", "db")
        compose("run", "--rm", "--no-deps", "migrate")  # migration/grants idempotence
        compose("start", "app")

    exercise(base, lambda sql: sql_as("ledgercore_migrator", sql), restart)


if __name__ == "__main__":
    main()
