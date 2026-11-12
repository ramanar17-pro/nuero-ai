"""Set a new admin password for the tray menu (right-click the Nuero icon).

Run from the Nuero Ai folder:  .venv\\Scripts\\python tools\\set_admin_password.py
Typing is hidden. Only a salted hash is saved in admin.json.
"""
import getpass
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from nuero.admin import save_admin_password  # noqa: E402


def main() -> None:
    first = getpass.getpass("New admin password (hidden): ")
    if not first:
        raise SystemExit("Empty password - nothing changed.")
    if getpass.getpass("Type it again: ") != first:
        raise SystemExit("Did not match - nothing changed.")
    save_admin_password(first)
    print("Saved")


if __name__ == "__main__":
    main()
