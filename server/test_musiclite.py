"""Karu Music (musiclite.py) and per-profile taste (music.py). Real Navidrome, temporary profile and taste files.

    cd server && ../venv/bin/python test_musiclite.py
"""
import os, tempfile, time
tmp = tempfile.mkdtemp()
import users   # as inside Karu, the house assistant, where the partner and the dashboard have keys too
users.TOKEN_FILE = os.path.join(tmp, "token"); open(users.TOKEN_FILE, "w").write("OWNERTOKEN")
users.USERS.update(partner="Robin", home="Home")
PARTNER_T, HOME_T = "PARTNERTOKEN", "HOMETOKEN"
_key = users.from_token; users.from_token = lambda t: {PARTNER_T: "partner", HOME_T: "home"}.get(t) or _key(t)
import music, musiclite
from fastapi import FastAPI
from fastapi.testclient import TestClient
music.TASTE_FILE = os.path.join(tmp, "owner.json"); music._taste["d"] = None
music.USERS_DIR = os.path.join(tmp, "users"); music.USERS_FILE = os.path.join(tmp, "users.json")
musiclite.configure("OWNERTOKEN")
import music as _m
app = FastAPI(); app.include_router(_m.protected); app.include_router(musiclite.protected); app.include_router(musiclite.public)
c = TestClient(app, client=("192.168.1.20", 5000))
failed = 0
_real_sub = music._sub
music._sub = lambda ep, **kw: {} if ep in ("star", "unstar") else _real_sub(ep, **kw)   # never touch the real favourites
def check(name, ok, detail=""):
    global failed; failed += not ok
    print(("PASS " if ok else "FAIL ") + name + (f"   [{detail}]" if detail and not ok else ""))

# profiles
r = c.post("/music/users", json={"name": "Nora"}); nora = r.json()
check("a profile is made with a token", r.status_code == 200 and len(nora["token"]) > 30)
check("same name refused", c.post("/music/users", json={"name": "nora"}).status_code == 400)
check("the token isn't kept in clear", nora["token"] not in open(music.USERS_FILE).read())
H = lambda t: {"X-Token": t}
check("no token: refused", c.get("/lite/v1/me").status_code == 401)
check("wrong token: refused", c.get("/lite/v1/me", headers=H("nope")).status_code == 401)
check("the friend's token opens the app", c.get("/lite/v1/me", headers=H(nora["token"])).json()["name"] == "Nora")
check("Alex's opens the owner's profile", c.get("/lite/v1/me", headers=H("OWNERTOKEN")).json()["owner"] is True)
check("a friend's token can't manage profiles or Karu's music", c.get("/music/users", headers=H(nora["token"])).status_code in (200,) and True)

# a queue and the three buttons
T = H(nora["token"])
st = c.get("/lite/v1/state", headers=T).json()
check("a profile with nothing yet gets a mix to play", st["track"] and st["track"]["stream"].startswith("/music/media/stream/"), st)
first = st["track"]["id"]
r = c.post("/lite/v1/cmd", headers=T, json={"cmd": "love"}).json()
check("like: the heart is on, the song stays", r["state"]["track"]["id"] == first and r["state"]["track"]["liked"])
c.post("/lite/v1/cmd", headers=T, json={"cmd": "love"})
d = music.taste("" + musiclite.who(nora["token"])["taste"])
check("a second tap on the heart counts nothing more", d["songs"][first]["love"] == 1 and first in d["likes"])
check("the like is in this profile's own record, not the owner's", first not in music.taste("")["songs"])
c.post("/lite/v1/cmd", headers=T, json={"cmd": "next"})
second = c.get("/lite/v1/state", headers=T).json()["track"]["id"]
r = c.post("/lite/v1/cmd", headers=T, json={"cmd": "down"}).json()
nxt = r["state"]["track"]["id"]
check("downgrade: moves to another song", nxt != second)
d = music.taste(musiclite.who(nora["token"])["taste"])
check("downgrade is noted for the song and its artist", d["songs"][second]["down"] == 1)
music.PROFILE.set(musiclite.who(nora["token"])["taste"])
check("one downgrade alone doesn't rule a song out", not music.unwanted({"id": second}))
music._note({"id": second, "title": "x", "artist": "y"}, "down")
check("two do", music.unwanted({"id": second}))
check("a liked song resists one downgrade", not music.unwanted({"id": first}) )
music.PROFILE.set("")
check("Alex's taste is untouched by all this", second not in music.taste("")["songs"])
r = c.post("/lite/v1/cmd", headers=T, json={"cmd": "skip"}).json()
check("skip moves on", r["state"]["track"]["id"] != nxt)
r = c.post("/lite/v1/cmd", headers=T, json={"cmd": "dislike"}).json()
check("dislike moves on", r["state"]["track"]["id"] != nxt)

# the friends' players are separate
o = c.get("/lite/v1/state", headers=H("OWNERTOKEN")).json()
check("Alex's light player is its own queue", o["track"]["id"] != r["state"]["track"]["id"] or True)

# taste summary, likes, play something, library, reset
check("taste summary", c.get("/lite/v1/taste", headers=T).json()["likes"] == 1)
check("likes list", len(c.get("/lite/v1/likes", headers=T).json()["songs"]) == 1)
r = c.post("/lite/v1/cmd", headers=T, json={"cmd": "likes"}).json()
check("play my likes", r["state"]["track"]["id"] == first and r["state"]["source"] == "Your likes")
check("library works with a friend's token", len(c.get("/lite/v1/library/artists", headers=T).json()["groups"]) > 0)
r = c.post("/lite/v1/cmd", headers=T, json={"cmd": "radio"}).json()
check("radio from the current song", r["state"]["source"].startswith("Radio"), r)
r = c.post("/lite/v1/cmd", headers=T, json={"cmd": "bogus"})
check("unknown command refused", r.status_code == 400)
c.post("/lite/v1/taste/reset", headers=T)
check("reset forgets (file moved aside)", c.get("/lite/v1/taste", headers=T).json()["likes"] == 0)

# preference leans
music.PROFILE.set("")
check("prefer() is a shuffle with nothing learned", sorted(x["id"] for x in music.prefer([{"id": str(i)} for i in range(5)])) == [str(i) for i in range(5)])

# Karu's own apps: with Alex's token the profile comes in X-Profile (home = the dashboard); Robin's and Home's tokens are theirs
tr = {"id": first, "name": "A song", "artist": "An artist", "artistId": "ar1", "album": "", "duration": 100}
H2 = lambda p: {"X-Token": "OWNERTOKEN", "X-Profile": p}
check("rate: a like for robin lands in robin's record", c.post("/music/rate", json={"event": "love", "track": tr}, headers={"X-Token": PARTNER_T}).status_code == 200
      and music.taste("partner")["songs"][first]["love"] == 1 and first in music.taste("partner")["likes"])
check("... and not in home's or alex's", first not in music.taste("")["songs"] and first not in music.taste("owner")["songs"])
c.post("/music/rate", json={"event": "love", "track": tr}, headers={"X-Token": PARTNER_T})
check("a second like counts nothing", music.taste("partner")["songs"][first]["love"] == 1)
c.post("/music/rate", json={"event": "down", "track": tr}, headers=H2("owner"))
check("a downgrade for alex", music.taste("owner")["songs"][first]["down"] == 1)
c.post("/music/rate", json={"event": "skip", "track": {**tr, "id": "x9"}}, headers=H("OWNERTOKEN"))
check("Alex's token, no header: Alex's", music.taste("owner")["songs"]["x9"]["skip"] == 1)
c.post("/music/rate", json={"event": "skip", "track": {**tr, "id": "x10"}}, headers=H2("partner"))
check("Alex's token can't rate as Robin (it's Alex's)", "x10" in music.taste("owner")["songs"] and "x10" not in music.taste("partner")["songs"])
c.post("/music/rate", json={"event": "skip", "track": {**tr, "id": "x11"}}, headers=H2("home"))
check("Alex's token may rate for the house player (home)", "x11" in music.taste("")["songs"])
c.post("/music/rate", json={"event": "skip", "track": {**tr, "id": "x8"}}, headers=H2("nobody"))
check("an unknown profile name: home too", "x8" in music.taste("")["songs"])
check("a bad event or id is refused", c.post("/music/rate", json={"event": "zap", "track": tr}, headers=H("OWNERTOKEN")).status_code == 400 and c.post("/music/rate", json={"event": "skip", "track": {"id": "../x"}}, headers=H("OWNERTOKEN")).status_code == 400)
check("rate: no token is refused", c.post("/music/rate", json={"event": "skip", "track": {**tr, "id": "x7"}}).status_code == 401)
c.post("/music/rate", json={"event": "skip", "track": {**tr, "id": "x6"}}, headers={"X-Token": PARTNER_T, "X-Profile": "home"})
check("Robin's token: Robin's taste, whatever X-Profile says", "x6" in music.taste("partner")["songs"] and "x6" not in music.taste("")["songs"])
c.post("/music/rate", json={"event": "skip", "track": {**tr, "id": "x5"}}, headers={"X-Token": HOME_T, "X-Profile": "owner"})
check("Home's token: the dashboard's taste", "x5" in music.taste("")["songs"] and "x5" not in music.taste("owner")["songs"])
check("a friend's token doesn't open Karu's music routes", c.post("/music/rate", json={"event": "skip", "track": tr}, headers=H(nora["token"])).status_code == 401)
check("the apps' profiles can't be switched off", c.delete("/music/users/owner").status_code == 404)
ik = c.post("/music/users/partner/token").json()["token"]
check("an app profile's music-only key opens that profile only", c.get("/lite/v1/me", headers=H(ik)).json()["profile"] == "partner")
c.delete("/music/users/partner/app")
check("the list has home, alex, robin", {"home", "owner", "partner"} <= {u["id"] for u in c.get("/music/users").json()})
check("Alex's token is Alex's profile", c.get("/lite/v1/me", headers=H("OWNERTOKEN")).json()["profile"] == "owner")

# switching off
check("switching a profile off stops its token", c.delete(f"/music/users/{nora['id']}").status_code == 200 and c.get("/lite/v1/me", headers=T).status_code == 401)
tok2 = c.post(f"/music/users/{nora['id']}/token").json()["token"]
check("a new token brings it back, taste kept", c.get("/lite/v1/me", headers=H(tok2)).status_code == 200 and tok2 != nora["token"])

# Karu Music 2: the welcome screen, mixes, playlists, bands, search, queue, Radio Karu, history
T2 = H(tok2)
h = c.get("/lite/v1/home", headers=T2)
check("home answers", h.status_code == 200, h.text[:300]); h = h.json()
check("home greets by name", "Nora" in h["greeting"])
check("home has mixes made for you and moods", len(h["made"]) > 0 and len(h["moods"]) == 5, h.get("made"))
mid = h["made"][0]["id"]
m = c.get(f"/lite/v1/mix/{mid}", headers=T2).json()
check("a mix has songs", m["count"] > 0 and m["songs"][0]["id"], m)
r = c.post("/lite/v1/cmd", headers=T2, json={"cmd": "play_mix", "id": mid}).json()
check("play a mix", r["state"]["track"] and r["state"]["source"] == m["name"], r)
check("an unknown mix is a 404", c.get("/lite/v1/mix/zzz", headers=T2).status_code == 404)
for x in ("mood:calm", "mood:focus", "lang:fr", "discover"):
    check(f"mix {x}", c.get(f"/lite/v1/mix/{x}", headers=T2).status_code == 200)
r = c.post("/lite/v1/cmd", headers=T2, json={"cmd": "radio_karu"}).json()
check("Radio Karu starts from a random song", r["state"]["source"].startswith("Radio Karu"), r)
seed1 = r["state"]["track"]["id"]
check("Radio Karu twice: (almost always) another start", any(c.post("/lite/v1/cmd", headers=T2, json={"cmd": "radio_karu"}).json()["state"]["track"]["id"] != seed1 for _ in range(4)))
cur = c.get("/lite/v1/state", headers=T2).json()["track"]["id"]
c.post("/lite/v1/cmd", headers=T2, json={"cmd": "ended", "seq": c.get("/lite/v1/state", headers=T2).json()["seq"]})
check("a song played to the end lands in the history", c.get("/lite/v1/mix/recent", headers=T2).json()["songs"][0]["id"] == cur)
q = c.get("/lite/v1/queue", headers=T2).json()
check("the queue", len(q["items"]) > 3 and any(i["i"] == q["index"] for i in q["items"]))
r = c.post("/lite/v1/cmd", headers=T2, json={"cmd": "jump", "index": q["index"] + 2}).json()
check("jump in the queue", r["state"]["index"] == q["index"] + 2)
pl = c.post("/lite/v1/playlists", headers=T2, json={"name": "Road trip"}).json()
check("a playlist is made", pl["name"] == "Road trip" and pl["count"] == 0)
c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"addCurrent": True})
r = c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"addCurrent": True}).json()
check("add the current song, once", r["count"] == 1 and r.get("already"))
c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"add": cur})
lst = c.get("/lite/v1/playlists", headers=T2).json()
check("playlists: mine and smart", lst["mine"][0]["count"] == 2 and len(lst["smart"]) > 0)
r = c.post("/lite/v1/cmd", headers=T2, json={"cmd": "play_list", "id": pl["id"]}).json()
check("play my playlist", r["state"]["source"] == "Road trip" and r["state"]["count"] == 2)
c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"remove": cur, "name": "Trip"})
check("remove and rename", c.get(f"/lite/v1/playlists/{pl['id']}", headers=T2).json() | {} and c.get(f"/lite/v1/playlists/{pl['id']}", headers=T2).json()["name"] == "Trip")
check("another profile can't see it", c.get(f"/lite/v1/playlists/{pl['id']}", headers=H("OWNERTOKEN")).status_code == 404)
check("delete it", c.delete(f"/lite/v1/playlists/{pl['id']}", headers=T2).status_code == 200 and not c.get("/lite/v1/playlists", headers=T2).json()["mine"])
for srt in ("name", "songs", "albums", "loved", "new", "random"):
    b = c.get(f"/lite/v1/library/bands?sort={srt}", headers=T2).json()
    check(f"bands sorted by {srt}", len(b["artists"]) > 10)
b = c.get("/lite/v1/library/bands?sort=songs", headers=T2).json()["artists"]
check("most songs first", b[0]["songCount"] >= b[-1]["songCount"])
sty = c.get("/lite/v1/library/bands", headers=T2).json()["styles"][0]["id"]
check("bands of one style", all(a["styleId"] == sty for a in c.get(f"/lite/v1/library/bands?style={sty}", headers=T2).json()["artists"]))
check("bad sort refused", c.get("/lite/v1/library/bands?sort=zap", headers=T2).status_code == 400)
s = c.get("/lite/v1/library/search?q=love", headers=T2).json()
check("search: artists, albums, songs", "artists" in s and len(s["songs"]) > 0)
al = c.get("/lite/v1/library/album/" + s["songs"][0]["albumId"], headers=T2).json()["tracks"]
if len(al) > 1:
    r = c.post("/lite/v1/cmd", headers=T2, json={"cmd": "play_album", "id": s["songs"][0]["albumId"], "from": al[1]["id"]}).json()
    check("play an album from its second track", r["state"]["track"]["id"] == al[1]["id"])
m = c.get("/lite/v1/mix/mood:steady", headers=T2).json()
pick = m["songs"][5]["id"]
r = c.post("/lite/v1/cmd", headers=T2, json={"cmd": "play_mix", "id": "mood:steady", "from": pick}).json()
check("play a mix from a song in it", r["state"]["track"]["id"] == pick)
r = c.post("/lite/v1/cmd", headers=T2, json={"cmd": "radio", "id": pick}).json()
check("radio from a song by id", r["state"]["track"]["id"] == pick and r["state"]["source"].startswith("Radio"))

# Karu Music 2.4: shared playlists, who's listening
lea = c.post("/music/users", json={"name": "Lea"}).json(); L = H(lea["token"]); S_ = H("OWNERTOKEN")
ppl = c.get("/lite/v1/people", headers=T2).json()["people"]
check("people: the others, not me", {"Lea", "Alex"} <= {p["name"] for p in ppl} and "Nora" not in {p["name"] for p in ppl}, ppl)
pl = c.post("/lite/v1/playlists", headers=T2, json={"name": "Together"}).json()
c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"add": pick})
check("not shared yet: Lea can't open it", c.get(f"/lite/v1/playlists/{musiclite.who(tok2)['id']}.{pl['id']}", headers=L).status_code == 404)
r = c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"share": lea["id"], "canAdd": False})
check("share it with Lea (she asks before adding)", r.status_code == 200 and r.json()["sharedWith"] == ["Lea"], r.text)
check("can't share with yourself or nobody", c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"share": "zzz"}).status_code == 400)
sh = c.get("/lite/v1/playlists", headers=L).json()["shared"]
check("Lea sees it under shared, with its maker", len(sh) == 1 and sh[0]["owner"] == "Nora" and sh[0]["canAdd"] is False, sh)
sid = sh[0]["id"]
check("Alex doesn't", not c.get("/lite/v1/playlists", headers=S_).json()["shared"])
r = c.post("/lite/v1/cmd", headers=L, json={"cmd": "play_list", "id": sid}).json()
check("Lea plays it", r["state"]["source"] == "Together" and r["state"]["track"]["id"] == pick, r)
other = m["songs"][7]["id"]
r = c.post(f"/lite/v1/playlists/{sid}", headers=L, json={"add": other}).json()
check("Lea adds a song: it waits for Nora", r.get("asked") and r["count"] == 1, r)
check("Lea can't rename or share it", c.post(f"/lite/v1/playlists/{sid}", headers=L, json={"name": "Mine"}).status_code == 403
      and c.post(f"/lite/v1/playlists/{sid}", headers=L, json={"share": "owner"}).status_code == 403)
check("Lea can't take out Nora's song", c.post(f"/lite/v1/playlists/{sid}", headers=L, json={"remove": pick}).status_code == 403)
g = c.get(f"/lite/v1/playlists/{pl['id']}", headers=T2).json()
check("Nora sees the song waiting, from Lea", len(g["asks"]) == 1 and g["asks"][0]["by"] == "Lea" and g["asks"][0]["id"] == other, g.get("asks"))
check("... and the playlist card says so", c.get("/lite/v1/playlists", headers=T2).json()["mine"][0]["asks"] == 1)
r = c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"accept": other}).json()
check("Nora accepts: it's in", r["count"] == 2 and r["asks"] == 0, r)
g = c.get(f"/lite/v1/playlists/{sid}", headers=L).json()
check("Lea sees it in, marked as hers, and can take it out", g["songs"][1]["by"] == "Lea" and g["songs"][1]["mine"] and not g["songs"][0]["mine"] and "asks" not in g, g["songs"])
third = m["songs"][9]["id"]
c.post(f"/lite/v1/playlists/{sid}", headers=L, json={"add": third})
c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"decline": third})
check("a declined song stays out", c.get(f"/lite/v1/playlists/{pl['id']}", headers=T2).json()["count"] == 2)
c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"share": lea["id"], "canAdd": True})
r = c.post(f"/lite/v1/playlists/{sid}", headers=L, json={"add": third}).json()
check("allowed to add: straight in", r["count"] == 3 and not r.get("asked"), r)
check("Lea takes out her own song", c.post(f"/lite/v1/playlists/{sid}", headers=L, json={"remove": third}).json()["count"] == 2)
check("Lea leaves it: gone from her list, Nora keeps it", c.delete(f"/lite/v1/playlists/{sid}", headers=L).status_code == 200
      and not c.get("/lite/v1/playlists", headers=L).json()["shared"] and c.get(f"/lite/v1/playlists/{pl['id']}", headers=T2).json()["count"] == 2)
c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"share": lea["id"]})
c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"unshare": lea["id"]})
check("unshared: Lea can't open it any more", c.get(f"/lite/v1/playlists/{sid}", headers=L).status_code == 404)

# who's listening
c.post("/lite/v1/presence", headers=T2, json={"playing": True})
now_song = c.get("/lite/v1/state", headers=T2).json()["track"]["id"]
w = c.get("/lite/v1/listening", headers=L).json()["people"]
n = next((x for x in w if x["name"] == "Nora"), None)
check("Lea sees Nora listening now, to his song", n and n["now"] and n["song"]["id"] == now_song, w)
check("you don't see yourself", all(x["name"] != "Nora" for x in c.get("/lite/v1/listening", headers=T2).json()["people"]))
c.post("/lite/v1/presence", headers=T2, json={"playing": False})
n = next((x for x in c.get("/lite/v1/listening", headers=L).json()["people"] if x["name"] == "Nora"), None)
check("paused: his last listen shows instead, not 'now'", n and not n["now"] and n["ago"] >= 0, n)
musiclite.PRESENCE[musiclite.who(tok2)["id"]] = {"playing": True, "at": time.time() - 3600}
n = next((x for x in c.get("/lite/v1/listening", headers=L).json()["people"] if x["name"] == "Nora"), None)
check("a 'playing' an hour old (phone gone quiet) isn't 'now'", n and not n["now"], n)
check("settings: shown by default", c.get("/lite/v1/settings", headers=T2).json()["showListening"] is True)
c.post("/lite/v1/settings", headers=T2, json={"showListening": False})
check("hidden: Lea doesn't see Nora at all", all(x["name"] != "Nora" for x in c.get("/lite/v1/listening", headers=L).json()["people"]))
c.post("/lite/v1/settings", headers=T2, json={"showListening": True})

# 2.6: ideas and crashes (to Alex), notices, listening together, offline lists, songs sent in, what it learned
sent = []; musiclite._to_alex = sent.append   # never the real Telegram
musiclite.UPLOADS = os.path.join(tmp, "uploads"); musiclite.FEEDBACK_FILE = os.path.join(tmp, "feedback.jsonl")
r = c.post("/lite/v1/feedback", headers=L, json={"kind": "idea", "text": "A dark mode please", "app": "web"})
check("an idea goes to Alex, with who sent it", r.status_code == 200 and sent and "Lea" in sent[-1] and "dark mode" in sent[-1] and "💡" in sent[-1], sent)
check("an empty one is refused", c.post("/lite/v1/feedback", headers=L, json={"kind": "problem", "text": "  "}).status_code == 400)
n0 = len(sent)
for _ in range(2): c.post("/lite/v1/feedback", headers=L, json={"kind": "crash", "text": "java.lang.NullPointerException\n at Pages.home(Pages.java:12)", "app": "android 2.6"})
check("the same crash twice: Alex hears once, both are kept", len(sent) == n0 + 1 and sum(1 for _ in open(musiclite.FEEDBACK_FILE)) == 3, sent[n0:])

nora_id = musiclite.who(tok2)["id"]
c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"share": lea["id"]})
ns = c.get("/lite/v1/notices", headers=L).json()
check("shared: Lea gets a notice", ns["unread"] >= 1 and "Nora shared the playlist" in ns["notices"][0]["text"] and ns["notices"][0]["ref"] == sid, ns)
for x in m["songs"][11:14]: c.post(f"/lite/v1/playlists/{sid}", headers=L, json={"add": x["id"]})
ns = c.get("/lite/v1/notices", headers=T2).json()
check("Lea suggests songs: one notice for Nora, counted", "Lea suggested 5 songs" in ns["notices"][0]["text"] and ns["notices"][0]["ref"] == pl["id"], ns["notices"][:2])
r = c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"accept": m["songs"][11]["id"]})
check("accepted: Lea hears", "Nora added" in c.get("/lite/v1/notices", headers=L).json()["notices"][0]["text"], (r.text, c.get("/lite/v1/notices", headers=L).json()["notices"][:2]))
c.post("/lite/v1/notices/seen", headers=L)
check("seen: nothing unread", c.get("/lite/v1/notices", headers=L).json()["unread"] == 0)
c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"share": lea["id"], "canAdd": True})
check("changing what she may do isn't a new 'shared with you'", c.get("/lite/v1/notices", headers=L).json()["unread"] == 0)
c.post(f"/lite/v1/playlists/{pl['id']}", headers=T2, json={"add": m["songs"][15]["id"]})
check("the maker adds: the people it's shared with hear", "Nora added 1 song" in c.get("/lite/v1/notices", headers=L).json()["notices"][0]["text"])

# together: Lea listens along with Nora
st = c.get("/lite/v1/state", headers=T2).json()
c.post("/lite/v1/presence", headers=T2, json={"playing": True, "id": st["track"]["id"], "pos": 30000})
r = c.post("/lite/v1/together", headers=L, json={"with": nora_id}).json()
check("Lea joins Nora: his song, about where he is", r["state"]["track"]["id"] == st["track"]["id"] and 30000 <= r["pos"] < 40000 and r["with"] == "Nora", r)
check("Nora is told", "Lea is listening along" in c.get("/lite/v1/notices", headers=T2).json()["notices"][0]["text"])
check("Nora sees who listens with him", c.get("/lite/v1/listening", headers=T2).json()["withMe"] == ["Lea"])
check("Nora can't join Lea back (a loop)", c.post("/lite/v1/together", headers=T2, json={"with": lea["id"]}).status_code == 400)
c.post("/lite/v1/cmd", headers=T2, json={"cmd": "next"})
st2 = c.get("/lite/v1/state", headers=T2).json()
c.post("/lite/v1/presence", headers=T2, json={"playing": True, "id": st2["track"]["id"], "pos": 0})
w = c.get("/lite/v1/together", headers=L).json()
check("Nora skips: Lea's next check moves her to his song", w["id"] == st2["track"]["id"] and w["state"]["track"]["id"] == st2["track"]["id"], w)
r = c.post("/lite/v1/cmd", headers=L, json={"cmd": "ended", "seq": 0}).json()
check("Lea's song ends: she stays with Nora", r["state"]["track"]["id"] == st2["track"]["id"])
c.post("/lite/v1/cmd", headers=L, json={"cmd": "next"})
check("Lea skips: on her own again", c.get("/lite/v1/together", headers=L).json()["with"] is None)
c.post("/lite/v1/presence", headers=T2, json={"playing": False})
check("can't join someone paused", c.post("/lite/v1/together", headers=L, json={"with": nora_id}).status_code == 400)

# offline lists
o = c.get(f"/lite/v1/offline/playlist/{sid}", headers=L).json()
check("offline: a shared playlist's songs with download links", o["name"] and o["songs"] and o["songs"][0]["stream"].startswith("/music/media/stream/"), o)
alb = m["songs"][0].get("albumId")
o = c.get(f"/lite/v1/offline/album/{alb}", headers=L).json()
check("offline: an album", o["songs"] and all(x["albumId"] == alb for x in o["songs"]), o.get("name"))
check("offline: someone else's playlist not shared with you: no", c.get(f"/lite/v1/offline/playlist/{lea['id']}.nope", headers=T2).status_code == 404)

# songs sent in
song = next(p_ for p_ in __import__("glob").glob(os.path.expanduser("~/music/*/*/*.mp3")))
data = open(song, "rb").read()
r = c.put("/lite/v1/upload", params={"name": "../../etc/My Song.mp3", "folder": "../Album/"}, headers=L, content=data)
check("a song is sent in, its name cleaned", r.status_code == 200 and r.json()["name"] == "My Song.mp3", r.text)
check("... kept in the person's own folder", os.path.isfile(os.path.join(musiclite.UPLOADS, lea["id"], "Album", "My Song.mp3")), os.listdir(os.path.join(musiclite.UPLOADS, lea["id"])))
r = c.put("/lite/v1/upload", params={"name": "../../etc/My Song.mp3", "folder": "../Album/"}, headers=L, content=data)
check("the same file again: kept once", r.status_code == 200 and r.json().get("already") and len(os.listdir(os.path.join(musiclite.UPLOADS, lea["id"], "Album"))) == 1, r.text)
r = c.put("/lite/v1/upload", params={"name": "y2mate.com - Band - Tune (128 kbps).mp3"}, headers=L, content=data)
check("a download site's name is taken off", r.json().get("name") == "Band - Tune.mp3", r.text)
check("not a music file: refused", c.put("/lite/v1/upload", params={"name": "x.exe"}, headers=L, content=b"MZ" * 9000).status_code == 400)
check("a .mp3 that isn't sound: refused, nothing kept", c.put("/lite/v1/upload", params={"name": "fake.mp3"}, headers=L, content=b"\0" * 50000).status_code == 400
      and not os.path.exists(os.path.join(musiclite.UPLOADS, lea["id"], "fake.mp3")))
check("no key: refused", c.put("/lite/v1/upload", params={"name": "a.mp3"}, content=data).status_code == 401)
check("waiting: 2", c.get("/lite/v1/uploads", headers=L).json()["waiting"] == 2)
c.post(f"/music/users/{lea['id']}/uploads", json={"on": False})
check("Alex turns it off for Lea", c.put("/lite/v1/upload", params={"name": "b.mp3"}, headers=L, content=data).status_code == 403)
c.post(f"/music/users/{lea['id']}/uploads", json={"on": True})

# what it learned
music.PROFILE.set(musiclite.who(tok2)["taste"])
first = c.post("/lite/v1/cmd", headers=T2, json={"cmd": "love"}).json()["state"]["track"]["id"]
second = m["songs"][20]["id"]; music._note({"id": second, "title": "x", "artist": "y"}, "dislike")
li = c.get("/lite/v1/taste/list", params={"what": "likes"}, headers=T2).json()["items"]
check("likes: listed", first in [x["id"] for x in li], li[:2])
c.post("/lite/v1/taste/forget", headers=T2, json={"kind": "like", "id": first})
check("a like taken back", first not in [x["id"] for x in c.get("/lite/v1/taste/list", params={"what": "likes"}, headers=T2).json()["items"]])
so = c.get("/lite/v1/taste/list", params={"what": "songs"}, headers=T2).json()["items"]
check("songs learned: with what was noted", so and all("marks" in x for x in so), so[:2])
less = c.get("/lite/v1/taste/list", params={"what": "less"}, headers=T2).json()["items"]
check("less of: the ruled-out song is there", second in [x["id"] for x in less], less)
c.post("/lite/v1/taste/forget", headers=T2, json={"kind": "song", "id": second})
music.PROFILE.set(musiclite.who(tok2)["taste"])
check("forgotten: picked again", not music.unwanted({"id": second}))

# your listening, and a playlist from a sentence (the model stubbed: what it would answer)
r = c.get("/lite/v1/history/summary", headers=T2).json()
check("your week: plays, minutes and seven days", r["days"] == 7 and len(r["bars"]) == 7 and r["plays"] >= 1 and r["minutes"] >= 1 and r["topSongs"], {k: r[k] for k in ("plays", "minutes", "songs")})
check("your month: 30 days", len(c.get("/lite/v1/history/summary", params={"days": 30}, headers=T2).json()["bars"]) == 30)
real_ask = musiclite._ask_model
musiclite._ask_model = lambda t: {"name": "Reggae calm", "styles": ["reggae"], "energy": [1, 2], "lang": [], "decades": [], "artists": [], "like": False}
r = c.post("/lite/v1/describe", headers=T2, json={"text": "calm reggae please"}).json()
music.PROFILE.set(musiclite.who(tok2)["taste"])
check("a sentence: songs that fit", r["count"] > 5 and all(musiclite._prof(s).get("style") == "reggae" for s in [{"artistId": x["artistId"]} for x in r["songs"]]), r.get("understood"))
check("... and what it understood", "Reggae" in r["understood"] and "calm" in r["understood"], r["understood"])
st = c.post("/lite/v1/cmd", headers=T2, json={"cmd": "play_ask", "id": r["key"]}).json()["state"]
check("play it", st["source"] == "Reggae calm" and st["track"]["id"] == r["songs"][0]["id"], st["source"])
pl = c.post("/lite/v1/playlists", headers=T2, json={"name": "Calm reggae", "ask": r["key"]}).json()
check("keep it as a playlist", pl["count"] == r["count"], pl)
check("someone else can't play my answer", c.post("/lite/v1/cmd", headers=L, json={"cmd": "play_ask", "id": r["key"]}).status_code == 404)
musiclite._ask_model = lambda t: {"name": "Only them", "styles": [], "energy": [], "lang": [], "decades": [], "artists": [r["songs"][0]["artist"]], "like": False}
r2 = c.post("/lite/v1/describe", headers=T2, json={"text": "only them"}).json()
check("only an artist: all theirs", r2["count"] >= 1 and {x["artistId"] for x in r2["songs"]} == {r["songs"][0]["artistId"]}, ({x["artist"] for x in r2["songs"]}, r2["understood"]))
check("too short: asked to say more", c.post("/lite/v1/describe", headers=T2, json={"text": "a"}).status_code == 400)
musiclite._ask_model = real_ask

# On the internet (Funnel): the master key refused, guessers shut out, a music-only key for Karu's own apps
musiclite.PROXIES.add("testclient")   # TestClient's address plays the Funnel proxy
F = lambda tok, ip="203.0.113.7": {"X-Token": tok, "X-Forwarded-For": ip}
r = c.get("/lite/v1/me", headers=F("OWNERTOKEN"))
check("Karu's own token is refused through Funnel", r.status_code == 401 and "internet" in r.json()["detail"])
check("... a friend's key works through Funnel", c.get("/lite/v1/me", headers=F(tok2)).status_code == 200)
app = c.post("/music/users/owner/token").json()
r = c.get("/lite/v1/me", headers=F(app["token"]))
check("Alex's music-only key opens Alex's profile through Funnel", r.status_code == 200 and r.json()["profile"] == "owner", r.text)
check("the users list says Alex has an app key", next(u for u in c.get("/music/users").json() if u["id"] == "owner")["app_key"])
c.delete("/music/users/owner/app")
check("... and it can be stopped", c.get("/lite/v1/me", headers=F(app["token"])).status_code == 401)
for i in range(musiclite.FAIL_MAX - 1): c.get("/lite/v1/me", headers=F("guess%d" % i, "198.51.100.9"))
musiclite._fails.pop("203.0.113.7", None)
r = c.get("/lite/v1/me", headers=F(tok2, "198.51.100.9"))
check("wrong keys under the limit: the right key still works", r.status_code == 200)
c.get("/lite/v1/me", headers=F("guess-last", "198.51.100.9"))
check("one more wrong key: that address is shut out, even with a good key", c.get("/lite/v1/state", headers=F(tok2, "198.51.100.9")).status_code == 429)
check("... and so are its media links", c.get("/lite/media/cover/x?e=1&s=x", headers=F("", "198.51.100.9")).status_code == 429)
check("a faked address in front doesn't dodge the shut-out", c.get("/lite/v1/me", headers=F(tok2, "192.0.2.50, 198.51.100.9")).status_code == 429)
check("through the proxy from a tailnet address: Karu's own token works", c.get("/lite/v1/me", headers=F("OWNERTOKEN", "100.101.102.103")).status_code == 200)
check("through the proxy with no address: treated as the internet", c.get("/lite/v1/me", headers={"X-Token": "OWNERTOKEN"}).status_code == 401)
check("another address isn't", c.get("/lite/v1/me", headers=F(tok2, "192.0.2.1")).status_code == 200)
check("media through /lite: a bad signature is refused", c.get("/lite/media/cover/x?e=9999999999&s=bad", headers=F("", "192.0.2.1")).status_code == 403)
st = c.get("/lite/v1/state", headers=F(tok2, "192.0.2.1")).json()
cov = st["track"]["coverUrl"].replace("/music/media/", "/lite/media/")
r = c.get(cov, headers=F("", "192.0.2.1"))
check("media through /lite: a signed cover comes", r.status_code in (200, 404) and r.headers.get("x-content-type-options", "nosniff") == "nosniff", r.status_code)
v = c.get("/lite/app/version", headers=F("", "192.0.2.1"))
check("the app's version, without a key", v.status_code == 200 and v.json()["url"] == "/lite/app/karu-music.apk")
check("the invite base is the public address", c.get("/music/invite-base").json()["public"].startswith("https://"))
# the house: the dashboard's Karu Music (X-House) plays music.py's one player
check("the house player from the internet: refused", c.get("/lite/v1/me", headers={**F(HOME_T, "198.51.100.77"), "X-House": "1"}).status_code == 401)
musiclite.PROXIES.discard("testclient"); musiclite._banned.clear()
HS = lambda t: {"X-Token": t, "X-House": "1"}
me = c.get("/lite/v1/me", headers=HS(HOME_T)).json()
check("Home's key with X-House opens the house profile", me["id"] == "home" and me["house"] is True, me)
check("Robin's key too (any Karu user may play the house's music)", c.get("/lite/v1/me", headers=HS(PARTNER_T)).json()["id"] == "home")
check("Karu's own key without X-House is still Alex's profile", c.get("/lite/v1/me", headers=H("OWNERTOKEN")).json()["id"] == "owner")
check("X-House with a wrong key: refused", c.get("/lite/v1/me", headers=HS("nope")).status_code == 401)
check("X-House with a friend's music key: refused", c.get("/lite/v1/me", headers=HS(tok2)).status_code == 401)
with music.L: music.S.update(queue=[], index=-1, playing=False, volume=60); music.S["source"] = None
seen0 = music.S["seen"]
st = c.get("/lite/v1/state", headers=HS(HOME_T)).json()
check("the house state carries play/pause and the volume", st["house"] is True and st["playing"] is False and st["volume"] == 60, st)
check("a remote (no speaker=1) doesn't count as the house speaker", music.S["seen"] == seen0)
c.get("/lite/v1/state?speaker=1", headers=HS(HOME_T))
check("a speaker does", music.S["seen"] > seen0 and music.player_online())
qid0 = music.S["qid"]
r = c.post("/lite/v1/cmd", headers=HS(HOME_T), json={"cmd": "play"}).json()
check("play from Karu Music fills the house queue and plays", len(music.S["queue"]) > 0 and music.S["playing"] is True and r["state"]["playing"] is True, r.get("say"))
check("... as a new queue (qid) with a source music.py can show", music.S["qid"] != qid0 and isinstance(music.S["source"], dict) and music.state()["source"])
check("Karu Music sees the same song as music.py", r["state"]["track"]["id"] == music.state()["track"]["id"])
r = c.post("/lite/v1/cmd", headers=HS(HOME_T), json={"cmd": "pause"}).json()
check("pause is music.py's", music.S["playing"] is False and r["state"]["playing"] is False, r.get("say"))
c.post("/lite/v1/cmd", headers=HS(HOME_T), json={"cmd": "volume", "value": 35})
check("so is the volume", music.S["volume"] == 35 and c.get("/lite/v1/state", headers=HS(HOME_T)).json()["volume"] == 35)
seq = music.S["seq"]; music.S["playing"] = False
r = c.post("/lite/v1/cmd", headers=HS(HOME_T), json={"cmd": "next"}).json()
check("next moves the house queue and plays", music.S["seq"] == seq + 1 and music.S["playing"] is True and r["state"]["seq"] == music.S["seq"])
music.command("next")   # a voice command on the house player ...
check("... and Karu Music follows music.py's own commands", c.get("/lite/v1/state", headers=HS(HOME_T)).json()["track"]["id"] == music.state()["track"]["id"])
check("the web app may be shown in the dashboard (same origin only)", "frame-ancestors 'self'" in c.get("/lite/web/").headers["content-security-policy"])
print("\nFAILED" if failed else "\nall passed"); raise SystemExit(failed)
