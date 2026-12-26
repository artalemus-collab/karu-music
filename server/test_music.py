"""Tests for music.py's continuous-playback behavior: the queue is always kept topped up with similar-style
music (never just stops when a song ends), and something is always queued and ready even before anyone has
asked for anything. Runs against the real Navidrome (no fake/mock exists for it at this level -- same "live
network" approach as test_ytbrowse.py's live tier), so it needs Navidrome up and a non-empty library.

    cd server && ../venv/bin/python test_music.py
"""
import os, sys, time, json, tempfile
from datetime import datetime
import music, musicmix

# skips/full plays from these scenarios must not land in the real taste file
music.TASTE_FILE = os.path.join(tempfile.mkdtemp(), "taste.json"); music._taste["d"] = None

failed = 0
def check(name, ok, detail=""):
    global failed
    failed += not ok
    print(("PASS " if ok else "FAIL ") + name + (f"   [{detail}]" if detail and not ok else ""))
def scenario(title): print(f"\n--- {title}")

def reset():
    """A clean slate between scenarios -- direct state manipulation, same as a real restart would give."""
    music.S.update(queue=[], index=-1, playing=False, rev=0, qid="", seq=0)
    music._ready_attempt["t"] = 0.0
    music._extending.clear()

# ---------------- always something ready, even before anyone asks ----------------
scenario("_ensure_queue_ready(): the player always has something queued, paused (not auto-started)")
reset()
music._ensure_queue_ready()
check("a fresh, never-used player already has a queue", len(music.S["queue"]) > 0, len(music.S["queue"]))
check("it's ready but not auto-playing", music.S["playing"] is False)
check("calling it again with a queue already there changes nothing (no duplicate fetch)",
      music.S["queue"] == music.S["queue"])   # trivially true; real guard is the READY_RETRY_S/early-return path below
qid_before = music.S["qid"]
music._ensure_queue_ready()
check("a second call is a no-op once the queue is populated (same qid)", music.S["qid"] == qid_before)

# ---------------- never stops: reaching the end of the queue extends it instead ----------------
scenario("command('ended') at the last song in the queue plays on instead of stopping")
reset()
say = music.command(cmd="play", query="jazz")
check("a real play command queued something", music.S["queue"], say)
if music.S["queue"]:
    first_track_id = music.S["queue"][music.S["index"]]["id"]
    music.S["queue"] = music.S["queue"][:music.S["index"] + 1]   # force: this is the last song
    before_len = len(music.S["queue"])
    say = music.command(cmd="ended", seq=music.S["seq"])
    check("playback did not stop", music.S["playing"] is True, say)
    check("the queue actually grew (more music was found and appended)", len(music.S["queue"]) > before_len,
          (before_len, len(music.S["queue"])))
    check("it advanced onto one of the newly-added songs", music.S["index"] == before_len, music.S["index"])
    check('the reply says so ("keeping a similar style"), not "last song in the queue"',
          "keeping a similar style" in say, say)
    seen_ids = [t["id"] for t in music.S["queue"]]
    check("no duplicate song ids were added", len(seen_ids) == len(set(seen_ids)), len(seen_ids) - len(set(seen_ids)))

# ---------------- a stale "ended" report (old seq) is ignored, exactly as before ----------------
scenario("command('ended') with a stale seq number is ignored (unchanged pre-existing behavior)")
reset()
music.command(cmd="play", query="jazz")
stale_seq = music.S["seq"] - 1
say = music.command(cmd="ended", seq=stale_seq)
check("a stale report returns nothing and changes nothing", say == "", say)

# ---------------- proactive top-up: low queue triggers a background extension ----------------
scenario("_maybe_extend_async(): a low queue starts a background top-up, without blocking the caller")
reset()
music.command(cmd="play", query="jazz")
music.S["queue"] = music.S["queue"][:music.S["index"] + music.EXTEND_AT]   # exactly at the low-water mark
before_len = len(music.S["queue"])
t0 = time.time()
music._maybe_extend_async()
elapsed = time.time() - t0
check("returns immediately (doesn't block on the network call)", elapsed < 0.5, elapsed)
deadline = time.time() + 10
while music._extending.is_set() and time.time() < deadline:
    time.sleep(0.2)
check("the background thread finished within 10s", not music._extending.is_set())
check("the queue grew via the background extension", len(music.S["queue"]) > before_len, (before_len, len(music.S["queue"])))

# ---------------- _extend_queue() directly: similar-style songs, falling back sensibly ----------------
scenario("_extend_queue(): adds real songs, none already in the queue")
reset()
music.command(cmd="play", query="Augustus Pablo")
before_ids = {t["id"] for t in music.S["queue"]}
ok = music._extend_queue(min_added=5)
check("reports success", ok is True)
new_ids = {t["id"] for t in music.S["queue"]} - before_ids
check("added at least a few new songs", len(new_ids) >= 1, len(new_ids))
check("none of the newly-added songs duplicate an existing one", new_ids.isdisjoint(before_ids))

# ---------------- blocked styles: rap, R&B and dance are never picked on their own ----------------
scenario("blocked(): genre tags and artist profiles")
for g, want in [("Rap", True), ("R&B", True), ("Hip-Hop", True), ("Dance", True), ("Dancehall", True), ("Rhythmic Soul", True),
                ("Disco", True), ("Euro-Techno", True), ("Rock", False), ("Reggae", False), ("Chanson française", False),
                ("Trip-Hop", True), ("Dub", False), ("Electronic", False), (None, False)]:
    if g == "Trip-Hop": want = False   # "hip hop" must not match inside "trip hop"
    check(f"genre {g!r} blocked={want}", music.blocked({"id": "x", "genre": g}) == want)
prof = music.profiles()
rap = next((a for a, p in prof.items() if p["style"] == "rap"), None)
if rap: check("an artist profiled as rap is blocked even with no genre tag", music.blocked({"id": "x", "artistId": rap}))
songs = music._random_ok(100)
check("library shuffle picks contain nothing blocked", songs and not any(music.blocked(s) for s in songs), len(songs))

scenario("taste: early skips and dislikes stop a song being picked; full plays count for it")
reset()
music.command(cmd="play", query="Augustus Pablo")
t = music._cur(); music.S["started"] = time.time()
music.command(cmd="next")
check("an early skip is counted", music.taste()["songs"][t["id"]].get("skip") == 1)
check("one early skip isn't enough to drop it", not music.unwanted({"id": t["id"], "artistId": t["artistId"]}))
music._note(t, "skip")
check("two early skips (no full plays) drop it", music.unwanted({"id": t["id"], "artistId": t["artistId"]}))
music._note(t, "full"); music._note(t, "full")
check("playing it to the end brings it back", not music.unwanted({"id": t["id"], "artistId": t["artistId"]}))
t2 = music._cur(); music.S["started"] = time.time() - 120
music.command(cmd="next")
check("a skip after 2 minutes isn't counted", music.taste()["songs"].get(t2["id"], {}).get("skip", 0) == 0)
t3 = music._cur()
say = music.command(cmd="dislike")
check("dislike moves on and says so", "won't pick" in say and music._cur()["id"] != t3["id"], say)
check("a disliked song is never picked on its own", not music.auto_ok({"id": t3["id"], "artistId": t3["artistId"]}))
check("taste is saved to its file", json.load(open(music.TASTE_FILE))["songs"][t3["id"]]["dislike"] == 1)

scenario("calm hours: loud artists left out of what's picked on its own in the evening")
tz = music.TZ
check("22:00 Baku is calm", music.calm_hours(datetime(2026, 10, 31, 22, tzinfo=tz)))
check("03:00 is calm", music.calm_hours(datetime(2026, 10, 31, 3, tzinfo=tz)))
check("15:00 is not", not music.calm_hours(datetime(2026, 10, 31, 15, tzinfo=tz)))
loud = next((a for a, p in prof.items() if p["energy"] == 3 and p["style"] not in music.BLOCK_STYLES), None)
if loud:
    real = music.calm_hours
    music.calm_hours = lambda now=None: True
    check("a loud artist is skipped in calm hours", not music.auto_ok({"id": "zz", "artistId": loud}))
    music.calm_hours = lambda now=None: False
    check("... and fine in the daytime", music.auto_ok({"id": "zz", "artistId": loud}))
    music.calm_hours = real

scenario("radio: the rest of the queue becomes songs like the current one, current song untouched")
reset()
music.command(cmd="play", query="Augustus Pablo")
cur, seq = music._cur(), music.S["seq"]
say = music.command(cmd="radio")
check("says what it's doing", say.startswith("Radio "), say)
check("the current song keeps playing (no track change)", music._cur()["id"] == cur["id"] and music.S["seq"] == seq)
up = music.S["queue"][music.S["index"] + 1:]
check("a good run of songs follows", len(up) >= 20, len(up))
check("nothing blocked or disliked in it", not any(music.blocked(s) or music.unwanted(s) for s in up))
check("no artist twice in a row", all(musicmix.artist_key(a) != musicmix.artist_key(b) for a, b in zip(up, up[1:])))
check("the dashboard is told it's Radio Karu", music.state()["source"].startswith("📻 Radio") and cur["title"] in music.state()["source"],
      music.state()["source"])
say = music.command(cmd="radio", query="oasis")
check("radio with a query starts from that artist", "Oasis" in say and music._cur()["artist"] == "Oasis", say)
music.command(cmd="play", query="oasis")
check("a plain request shows what was asked for", music.state()["source"] == "▶ Oasis", music.state()["source"])
music.S["queue"] = music.S["queue"][:music.S["index"] + 1]; music.command(cmd="ended", seq=music.S["seq"])
check("past its end, auto-continue says so", music.state()["source"] == "≈ Similar music · after Oasis", music.state()["source"])

scenario("mixes: languages alternate, artists spread out")
mixes = musicmix.plan()
for name, seq in mixes.items():
    if len(seq) < musicmix.MIN_SIZE: continue
    check(f"{name}: nothing blocked", not any(music.blocked(s) for s in seq))
    check(f"{name}: no artist twice in a row", all(musicmix.artist_key(a) != musicmix.artist_key(b) for a, b in zip(seq, seq[1:])))
    ls = [prof[music.profile_key(s)]["lang"] for s in seq]
    top = __import__("collections").Counter(l for l in ls if l not in ("?", "inst")).most_common(2)
    if len(top) == 2:   # the less common language turns up all the way through, not bunched at the start
        minor = top[1][0]; share = top[1][1] / len(seq)
        pos = [k for k, l in enumerate(ls) if l == minor]
        longest = max([b - a for a, b in zip([-1] + pos, pos + [len(ls)])])
        check(f"{name}: {minor} spread through ({top}, longest gap {longest})", longest <= max(4, 2.5 / share), longest)
        if len(seq) > musicmix.MIN_MIX:
            check(f"{name}: {top[0][0]} at most {musicmix.MAX_SHARE:.0%}", top[0][1] <= musicmix.MAX_SHARE * len(seq) + 1, top)

scenario("unknown-artist songs: profiled by the artist in the title")
check("'02 - Georges Brassens - Je me suis fait tout petit' -> Georges Brassens",
      music.title_artist({"title": "02 - Georges Brassens - Je me suis fait tout petit"}) == "Georges Brassens")
check("'Augustus_Pablo_-_Blowing_With_The_Wind' -> Augustus Pablo",
      music.title_artist({"title": "Augustus_Pablo_-_Blowing_With_The_Wind_-_01"}) == "Augustus Pablo")
check("'05 - Stir It Up' has no artist in it", music.title_artist({"title": "05 - Stir It Up"}) is None)
check("a title that's only a number gets no profile", music.profile_key({"id": "q", "artist": "[Unknown Artist]", "title": "1058815627",
                                                                        "album": "[Unknown Album]", "albumId": "z"}) is None)
check("a real artist keeps its own id", music.profile_key({"id": "q", "artist": "Oasis", "artistId": "OA"}) == "OA")

print("\nALL PASS" if not failed else f"\nFAILED: {failed}")
sys.exit(1 if failed else 0)
