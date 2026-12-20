"""Generate the publication draft from the bundled policy, or check it is current."""
import argparse
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parent.parent
HEADER = """# SafeShake privacy policy — publication draft

The bundled policy is the canonical source: `app/src/main/assets/privacy_policy.txt`.
Run `python tools/sync-privacy-policy.py` after editing it.
Publisher: **realbon labs**. Privacy/support: **realbonlabs@gmail.com**.
Public URL and actual hosting/provider retention must be finalized before publication.

---

"""

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    body = (ROOT / "app/src/main/assets/privacy_policy.txt").read_text(encoding="utf-8").strip() + "\n"
    destination = ROOT / "play-store/PRIVACY_POLICY.md"
    expected = HEADER + body
    if args.check:
        if not destination.exists() or destination.read_text(encoding="utf-8") != expected:
            print("VERDICT: FAIL -- publication policy is out of sync; run python tools/sync-privacy-policy.py", file=sys.stderr)
            sys.exit(1)
        print("VERDICT: PASS -- bundled and publication privacy policies match")
    else:
        destination.write_text(expected, encoding="utf-8", newline="\n")
        print("Updated play-store/PRIVACY_POLICY.md from the canonical bundled policy")
