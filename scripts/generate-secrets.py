#!/usr/bin/env python3
"""Generate k8s/secrets.yaml from the repository .env file.

The resulting Secret is consumed with `envFrom` by every Deployment.
It is git-ignored: never commit a populated copy.

Usage:
    python3 scripts/generate-secrets.py
    kubectl apply -f k8s/secrets.yaml
"""
from __future__ import annotations

import sys
from pathlib import Path

try:
    import yaml
except ImportError:  # pragma: no cover
    sys.exit("PyYAML is required: pip install pyyaml")

ROOT = Path(__file__).resolve().parent.parent
ENV_FILE = ROOT / ".env"
OUT_FILE = ROOT / "k8s" / "secrets.yaml"


def parse_env(text: str) -> dict[str, str]:
    values: dict[str, str] = {}
    for raw in text.splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("export "):
            line = line[len("export "):].strip()
        if "=" not in line:
            continue
        key, value = line.split("=", 1)
        key = key.strip()
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in ("'", '"'):
            quote = value[0]
            value = value[1:-1]
            if quote == '"':
                value = (
                    value.replace("\\n", "\n")
                    .replace("\\r", "\r")
                    .replace('\\"', '"')
                    .replace("\\\\", "\\")
                )
        values[key] = value
    return values


def main() -> None:
    if not ENV_FILE.exists():
        sys.exit(f"{ENV_FILE} not found; copy .env.example to .env first")
    data = parse_env(ENV_FILE.read_text(encoding="utf-8"))
    manifest = {
        "apiVersion": "v1",
        "kind": "Secret",
        "metadata": {
            "name": "serviya-secrets",
            "namespace": "serviya",
        },
        "type": "Opaque",
        "stringData": data,
    }
    OUT_FILE.write_text(
        yaml.safe_dump(manifest, sort_keys=False, default_flow_style=False, width=4096),
        encoding="utf-8",
    )
    print(f"wrote {OUT_FILE} with {len(data)} keys")


if __name__ == "__main__":
    main()
