#!/usr/bin/env python3
"""
Safely injects CI environment variables into .env for Gradle Secrets Plugin
without committing credentials to source control.
"""
import os
from pathlib import Path

ENV_KEYS = [
    "GEMINI_API_KEY",
    "SIGNALING_URL",
]


def main() -> None:
    lines = []
    for key in ENV_KEYS:
        val = os.environ.get(key, "").strip()
        if val:
            lines.append(f"{key}={val}")

    target = Path(".env")
    target.write_text("\n".join(lines) + ("\n" if lines else ""), encoding="utf-8")
    print(f"Injected {len(lines)} environment key(s) into {target}")


if __name__ == "__main__":
    main()
