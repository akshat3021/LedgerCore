"""Generate distinct local passwords; never overwrite an existing volume's credentials."""
from pathlib import Path
import os
import secrets

path = Path(".env.demo")
with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w", encoding="ascii") as out:
    for name in ("DEMO_DB_ADMIN_PASSWORD", "DEMO_MIGRATOR_PASSWORD", "DEMO_RUNTIME_PASSWORD"):
        out.write(f"{name}={secrets.token_hex(32)}\n")
    out.write("DEMO_PORT=8080\n")
print("Created .env.demo. Keep it private and retain it with the demo volume.")
