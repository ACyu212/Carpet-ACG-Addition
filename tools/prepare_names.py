"""Generate the private build input from a locally installed Minecraft asset index."""
import argparse
import hashlib
import json
import re
from pathlib import Path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("assets", type=Path, help="Minecraft assets directory containing indexes/29.json")
    args = parser.parse_args()
    index = json.loads((args.assets / "indexes/29.json").read_bytes())
    key = index["objects"]["minecraft/lang/zh_cn.json"]["hash"]
    if not re.fullmatch("[0-9a-f]{40}", key):
        parser.error("Unexpected asset identifier")
    language = json.loads((args.assets / "objects" / key[:2] / key).read_bytes())
    names = { "minecraft:" + k.split(".", 2)[2]: v
              for group in ("block", "item") for k, v in language.items()
              if k.startswith(group + ".minecraft.") }
    data = json.dumps(names, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode()
    if hashlib.sha256(data).hexdigest() != "88a2a23285f672936027be68a1fa38c57828f024336196baaf07e7f44a872e96":
        parser.error("Language data differs from the 1.21.11 reference. Check asset index 29.")
    target = Path(__file__).resolve().parents[1] / "_multiver/local/zh_cn.json"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(data)
    print(f"Prepared {len(names)} names for local builds.")


if __name__ == "__main__":
    main()
