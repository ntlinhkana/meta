import json
import os
import sys
import urllib.request


KEEP_COUNT = 3


def main() -> int:
    repo = os.environ["REPO_NAME"]
    tag = os.environ["TAG"]
    keep_name = os.environ["APK_NAME"]
    keep_celebi = os.environ.get("CELEBI_APK_NAME", "").strip()
    token = os.environ["GH_TOKEN"]

    req = urllib.request.Request(
        f"https://api.github.com/repos/{repo}/releases/tags/{tag}",
        headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {token}",
            "User-Agent": "meta-ota-prune",
        },
    )
    with urllib.request.urlopen(req, timeout=20) as resp:
        rel = json.loads(resp.read().decode("utf-8"))

    all_apks = [a for a in rel.get("assets", []) if a.get("name", "").endswith(".apk")]
    celebi_apks = [a for a in all_apks if a.get("name", "").endswith("_Celebi.apk")]
    base_apks = [a for a in all_apks if not a.get("name", "").endswith("_Celebi.apk")]

    base_apks.sort(key=lambda a: (a.get("name") == keep_name, a.get("updated_at", "")), reverse=True)
    celebi_apks.sort(key=lambda a: (a.get("name") == keep_celebi, a.get("updated_at", "")), reverse=True)

    stale_list = base_apks[KEEP_COUNT:] + celebi_apks[KEEP_COUNT:]
    pruned = 0
    for stale in stale_list:
        asset_id = stale["id"]
        del_req = urllib.request.Request(
            f"https://api.github.com/repos/{repo}/releases/assets/{asset_id}",
            method="DELETE",
            headers={
                "Accept": "application/vnd.github+json",
                "Authorization": f"Bearer {token}",
                "User-Agent": "meta-ota-prune",
            },
        )
        with urllib.request.urlopen(del_req, timeout=20):
            print(f"Pruned older rolling beta asset: {stale['name']}")
            pruned += 1

    print(
        f"Rolling beta assets retained: base={min(len(base_apks), KEEP_COUNT)}, "
        f"celebi={min(len(celebi_apks), KEEP_COUNT)} (pruned {pruned})"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
