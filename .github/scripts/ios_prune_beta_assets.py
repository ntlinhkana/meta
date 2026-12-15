import json
import os
import sys
import urllib.request

KEEP_COUNT = 3


def main() -> int:
    repo = os.environ["REPO_NAME"]
    tag = os.environ["TAG"]
    keep_name = os.environ["IPA_NAME"]
    token = os.environ["GH_TOKEN"]

    req = urllib.request.Request(
        f"https://api.github.com/repos/{repo}/releases/tags/{tag}",
        headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {token}",
            "User-Agent": "meta-ios-ota-prune",
        },
    )
    with urllib.request.urlopen(req, timeout=20) as resp:
        rel = json.loads(resp.read().decode("utf-8"))

    assets = [a for a in rel.get("assets", []) if a.get("name", "").endswith(".ipa")]
    assets.sort(key=lambda a: (a.get("name") == keep_name, a.get("updated_at", "")), reverse=True)

    pruned = 0
    for stale in assets[KEEP_COUNT:]:
        asset_id = stale["id"]
        del_req = urllib.request.Request(
            f"https://api.github.com/repos/{repo}/releases/assets/{asset_id}",
            method="DELETE",
            headers={
                "Accept": "application/vnd.github+json",
                "Authorization": f"Bearer {token}",
                "User-Agent": "meta-ios-ota-prune",
            },
        )
        with urllib.request.urlopen(del_req, timeout=20):
            print(f"Pruned older rolling iOS beta asset: {stale['name']}")
            pruned += 1

    print(f"Rolling iOS beta assets retained: {min(len(assets), KEEP_COUNT)} (pruned {pruned})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
