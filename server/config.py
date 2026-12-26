"""What is about YOUR server rather than about Karu Music: a name, the time zone, addresses, folders.

Read once, at start, from config.json next to the server folder (install.sh makes it), or from the file named in
KARU_CONFIG. Anything left out keeps the default below. Restart after a change. Secrets are never in here: each has its
own file in the data folder. (Inside Karu, the house assistant, its own config.py is used in place of this one.)
"""
import json, os, sys
from zoneinfo import ZoneInfo

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))   # the folder that holds server/, data/, android/

DEFAULTS = {
    "name": "Alex",                       # yours: the owner's profile. Friends get theirs from the page /friends
    "timezone": "Etc/UTC",
    "never_picked": [],                   # styles never chosen on their own, e.g. ["rap", "dance"]: asking by name still works
    "server": {
        "public_url": "",                       # only if you put /lite/ on the internet: see docs/INTERNET.md
        "proxies": ["127.0.0.1", "::1"],        # addresses your reverse proxy connects from
        "home_networks": ["100.64.0.0/10"],     # who counts as home behind the proxy (Tailscale; add your LAN, "192.168.1.0/24", if the proxy serves it)
    },
    "services": {
        "navidrome": "http://127.0.0.1:4533/music",   # its address, with its base path if it has one
        "ollama": "http://127.0.0.1:11434",           # optional: playlists from a sentence, and mixes by style
    },
    "paths": {
        "data": "data",                   # (relative ones are inside this folder)
        "music": "~/music",
        "music_uploads": "~/music-uploads",
        "navidrome_db": "~/navidrome/data/navidrome.db",
    },
}


def _merge(a, b):
    out = dict(a)
    for k, v in (b or {}).items():
        out[k] = _merge(a[k], v) if isinstance(a.get(k), dict) and isinstance(v, dict) else v
    return out


def _load():
    path = os.environ.get("KARU_CONFIG") or os.path.join(ROOT, "config.json")
    try:
        with open(path, encoding="utf-8") as f: return _merge(DEFAULTS, json.load(f))
    except FileNotFoundError: return _merge(DEFAULTS, {})
    except ValueError as e: sys.exit(f"{path} isn't valid JSON: {e}")


C = _load()


def path(name):
    """One of "paths" above, as a full path."""
    p = os.path.expanduser(C["paths"][name])
    return p if os.path.isabs(p) else os.path.join(ROOT, p)


def data(*parts): return os.path.join(path("data"), *parts)
def service(name): return C["services"][name].rstrip("/")


os.makedirs(path("data"), mode=0o700, exist_ok=True)

OWNER = C["name"]
TZ = ZoneInfo(C["timezone"])
PUBLIC_URL, PROXIES = C["server"]["public_url"].rstrip("/"), tuple(C["server"]["proxies"])


def name(): return "Karu"
def all_names(): return ["Karu"]
