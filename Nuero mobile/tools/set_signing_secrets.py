"""Give GitHub the app's signing key, once. Run it yourself from the Nuero Ai folder:

    .venv\\Scripts\\python "Nuero mobile\\tools\\set_signing_secrets.py"

It reads the backup in Documents\\Nuero signing key and stores it as GitHub Secrets
(NUERO_KEYSTORE, NUERO_KEYSTORE_PASS, NUERO_KEY_ALIAS, NUERO_KEY_PASS). Nothing is printed.
"""
import base64
import re
import subprocess
from pathlib import Path

BACKUP = Path.home() / "OneDrive" / "Documents" / "Nuero signing key"


def main() -> None:
    keystore = (BACKUP / "nuero-release.p12").read_bytes()
    notes = (BACKUP / "README - keep this safe.txt").read_text(encoding="utf-8")
    password = re.search(r"^Keystore password: (.+)$", notes, re.M).group(1).strip()
    alias = re.search(r"^Key alias: (.+)$", notes, re.M).group(1).strip()
    values = {
        "NUERO_KEYSTORE": base64.b64encode(keystore).decode(),
        "NUERO_KEYSTORE_PASS": password,
        "NUERO_KEY_ALIAS": alias,
        "NUERO_KEY_PASS": password,
    }
    for name, value in values.items():
        subprocess.run(["gh", "secret", "set", name], input=value, text=True, check=True)
        print(f"{name}: saved in GitHub")


if __name__ == "__main__":
    main()
