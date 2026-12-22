"""Works out a song's details ONCE and saves them next to it as "<song>.details.json":
length, silences, loudness, rough tempo, every sung word with its time, and (when the lyrics are
given) the exact lyric lines with start/end times.

    python -I -X utf8 song_details.py SONG [--lang mr|hi|en|auto] [--lyrics FILE.txt] [--force]

Lyrics are also picked up from "<song>.lyrics.txt". If the words were already recognised, a new run
with lyrics only re-matches the lines, which takes seconds. Needs: pip install faster-whisper
"""
import argparse
import datetime
import json
import os
import re
import sys
import time
import unicodedata

VERSION = 1
SR = 16000
STEP, WINDOW = 28, 30  # seconds; short windows, because Whisper skips sung parts of long audio

HOW_TO_USE = (
    "Made once from the song so nobody has to transcribe it again. Use lines[] for subtitles and scene cuts "
    "(times in seconds from the start of the song file). text is the real lyric when lyrics_source is 'given'; "
    "when it is 'recognised' the spelling is the speech tool's guess. match is 0..1; a line with estimated=true "
    "was not heard clearly, so check its time by ear. words[] is what the tool heard, [start, end, word]. "
    "gaps[] are stretches between lines (music, or repeats that are not in the lyrics).")


def say(msg):
    print(msg, flush=True)


def base(path):
    return os.path.splitext(path)[0]


# ---- lyrics --------------------------------------------------------------------------------------

HEADING = re.compile(r"^(\[.*\]|\(.*\)|(मुखडा|कडवे|कडवं|अंतरा|शेवटचा मुखडा|ध्रुवपद|गाण्याचे नाव|मुखड़ा|"
                     r"verse|chorus|bridge|intro|outro|hook|title)(?![\w\u0900-\u097F]).*)$", re.I)


def read_lyrics(path):
    """[(section, line)], leaving out headings such as "कडवे १ – ..." and "[Chorus]"."""
    out, section = [], None
    with open(path, encoding="utf-8-sig") as f:
        for raw in f:
            line = raw.strip()
            bare = "".join(c for c in line if unicodedata.category(c) not in ("So", "Cs", "Cn")).replace("️", "").strip()
            if not bare:
                continue
            if line[0] in "🎵🎶#" or HEADING.match(bare):
                section = bare.strip("[]# ")
            else:
                out.append((section, bare))
    return out


FOLD = str.maketrans({"ी": "ि", "ू": "ु", "ण": "न", "ळ": "ल", "ष": "स", "श": "स", "ड": "द", "ढ": "ध", "ठ": "थ",
                      "ट": "त", "ै": "े", "ौ": "ो", "ॉ": "ो", "ॅ": "े", "ँ": "ं"})


def fold(text):
    """Letters only, with look-alike sounds made equal, so 'खेडायला' still matches 'खेळायला'."""
    text = unicodedata.normalize("NFD", text.lower()).replace("़", "").replace("्", "")
    return "".join(c for c in text.translate(FOLD) if unicodedata.category(c)[0] in "LMN")


def align(lyrics, words):
    """Global alignment of the lyric letters with the heard letters; returns timed lines."""
    import numpy as np
    a, line_of = [], []
    for i, (_, t) in enumerate(lyrics):
        f = fold(t)
        a += f
        line_of += [i] * len(f)
    b, when = [], []
    for s, e, w in words:
        f = fold(w)
        for k, c in enumerate(f):
            b.append(c)
            when.append(s + (e - s) * k / len(f))
    hits = [[] for _ in lyrics]
    sizes = [max(1, len(fold(t))) for _, t in lyrics]
    if a and b:
        n, m = len(a), len(b)
        bb = np.array([ord(c) for c in b])
        gap, cols = 1, np.arange(m + 1)
        score = -gap * cols
        back = np.zeros((n + 1, m + 1), np.int8)  # 0 diagonal, 1 up, 2 left
        back[0, 1:] = 2
        for i in range(1, n + 1):
            diag = score[:-1] + np.where(bb == ord(a[i - 1]), 3, -2)
            up = score - gap
            best = up.copy()
            best[1:] = np.maximum(diag, up[1:])
            new = np.maximum.accumulate(best + gap * cols) - gap * cols
            back[i] = np.where(new > best, 2, 1)
            back[i, 1:][(new[1:] == best[1:]) & (diag >= up[1:])] = 0
            score = new
        i, j = n, m
        while i > 0 and j > 0:
            d = back[i, j]
            if d == 0:
                if a[i - 1] == b[j - 1]:
                    first = line_of.index(line_of[i - 1])
                    hits[line_of[i - 1]].append((i - 1 - first, when[j - 1]))
                i, j = i - 1, j - 1
            elif d == 1:
                i -= 1
            else:
                j -= 1

    lines = []
    for (section, text), h, size in zip(lyrics, hits, sizes):
        h.sort()
        # a few letters matched far away from the rest are chance hits: keep those near the middle one
        if h:
            mid = h[len(h) // 2][1]
            h = [x for x in h if abs(x[1] - mid) < 8]
        match = len(h) / size
        row = {"start": None, "end": None, "text": text, "section": section, "match": round(match, 2)}
        if match >= 0.4 and len(h) >= 3:
            rate = min(0.35, max(0.04, (h[-1][1] - h[0][1]) / max(1, h[-1][0] - h[0][0])))
            row["start"] = h[0][1] - min(1.0, h[0][0] * rate)
            row["end"] = h[-1][1] + min(1.2, (size - h[-1][0]) * rate)
        lines.append(row)
    fill_missing(lines, words[-1][1] if words else 0)
    return lines


def fill_missing(lines, last):
    """Lines that were not heard: at the start or end they take a normal line length next to the first or
    last heard line; in the middle they share the free time between their neighbours."""
    known = [r["end"] - r["start"] for r in lines if r["start"] is not None]
    typical = sorted(known)[len(known) // 2] if known else 2.0
    i = 0
    while i < len(lines):
        if lines[i]["start"] is not None:
            i += 1
            continue
        j = i
        while j < len(lines) and lines[j]["start"] is None:
            j += 1
        lo = lines[i - 1]["end"] if i else None
        hi = lines[j]["start"] if j < len(lines) else None
        if lo is None and hi is None:
            lo, hi = 0, last
        elif lo is None:
            lo = max(0, hi - typical * (j - i))
        elif hi is None:
            hi = lo + typical * (j - i)
        hi = max(lo, hi)
        for k in range(i, j):
            lines[k].update(start=lo + (hi - lo) * (k - i) / (j - i), end=lo + (hi - lo) * (k - i + 1) / (j - i), estimated=True)
        i = j
    for k, r in enumerate(lines):
        if k and r["start"] < lines[k - 1]["end"]:
            lines[k - 1]["end"] = r["start"] = max(lines[k - 1]["start"], (r["start"] + lines[k - 1]["end"]) / 2)
        r["end"] = max(r["end"], r["start"])
    for r in lines:
        r["start"], r["end"] = round(r["start"], 2), round(r["end"], 2)


def lines_from_words(words):
    """No lyrics given: a new line at each pause of 0.6 s, or after 7 s."""
    lines, cur = [], []
    for w in words:
        if cur and (w[0] - cur[-1][1] > 0.6 or w[1] - cur[0][0] > 7):
            lines.append(cur)
            cur = []
        cur.append(w)
    if cur:
        lines.append(cur)
    return [{"start": c[0][0], "end": c[-1][1], "text": " ".join(w[2] for w in c)} for c in lines]


def find_gaps(lines, words, duration, least=3.0):
    gaps, prev = [], 0.0
    for start, end in [(r["start"], r["end"]) for r in lines] + [(duration, duration)]:
        if start - prev >= least:
            heard = " ".join(w[2] for w in words if prev <= w[0] < start - 0.2)
            gaps.append({"start": round(prev, 2), "end": round(start, 2), "heard": heard})
        prev = max(prev, end)
    return gaps


# ---- sound ---------------------------------------------------------------------------------------

def read_audio(path):
    """16 kHz mono floats. Not faster_whisper.decode_audio: it fails with newer PyAV versions."""
    import av
    import numpy as np
    out = []
    with av.open(path) as c:
        rs = av.AudioResampler(format="s16", layout="mono", rate=SR)
        for frame in c.decode(audio=0):
            out += [f.to_ndarray().reshape(-1) for f in rs.resample(frame)]
        out += [f.to_ndarray().reshape(-1) for f in rs.resample(None)]
    return np.concatenate(out).astype(np.float32) / 32768


def sound_facts(a):
    import numpy as np
    hop = SR // 100  # 10 ms
    f = a[: len(a) // hop * hop].reshape(-1, hop)
    rms = np.sqrt((f ** 2).mean(axis=1) + 1e-12)
    db = 20 * np.log10(rms)
    quiet = np.concatenate([[0], (db < -45).astype(int), [0]])
    edge = np.flatnonzero(np.diff(quiet))
    silences = [[round(s / 100, 2), round(e / 100, 2)] for s, e in zip(edge[::2], edge[1::2]) if e - s >= 30]
    per_sec = [int(round(20 * np.log10(np.sqrt((a[i:i + SR] ** 2).mean() + 1e-12)))) for i in range(0, len(a), SR)]
    # tempo: strongest repeat in the loudness rises, looked for between 60 and 180 beats a minute
    rise = np.maximum(0, np.diff(np.log(rms + 1e-4)))
    rise = rise - rise.mean()
    bpm = None
    if len(rise) > 800:
        size = 2 ** int(np.ceil(np.log2(2 * len(rise))))
        ac = np.fft.irfft(np.abs(np.fft.rfft(rise, size)) ** 2)[:101]
        lag = np.arange(33, 101)
        weight = np.exp(-0.5 * (np.log2(6000 / lag / 110) / 0.7) ** 2)
        bpm = int(round(6000 / lag[np.argmax(ac[33:101] * weight)]))
    return silences, per_sec, bpm


def recognise(a, lang, prompt):
    from faster_whisper import WhisperModel
    say("STEP Loading the speech tool")
    model = WhisperModel("small", device="cpu", compute_type="int8")
    if lang == "auto":
        lang = model.detect_language(a[: 90 * SR], language_detection_segments=3)[0]
        say("STEP Language: " + lang)
    words, total = [], len(a) / SR
    for o in range(0, max(1, int(total)), STEP):
        say("PROGRESS %d" % min(99, 100 * o / total))
        part = a[o * SR:(o + WINDOW) * SR]
        if len(part) < SR or abs(part).max() < 0.01:
            continue
        # One retry at most. By default Whisper retries an unsure piece up to 5 more times, and it is
        # unsure about most singing: that turned minutes of work into ten or more.
        # The lyric hint helps a lot with sung words. When it is echoed back as words that were never sung,
        # they come out stamped at one instant and drop_collapsed() removes them. beam_size 1 was tried
        # (22 Dec 2026): twice as fast, but it lost half the words and produced junk.
        segs, _ = model.transcribe(part, language=lang, word_timestamps=True, initial_prompt=prompt or None,
                                   condition_on_previous_text=False, beam_size=5, best_of=1, temperature=[0.0, 0.4])
        for s in segs:
            for w in s.words or []:
                if w.start < STEP and w.word.strip():
                    words.append([round(w.start + o, 2), round(min(w.end + o, total), 2), w.word.strip()])
    words.sort(key=lambda w: w[0])
    return lang, words


def drop_collapsed(words):
    """Several words stamped at the same instant were made up (often the hint text echoed back)."""
    keep, i = [], 0
    while i < len(words):
        j = i
        while j + 1 < len(words) and words[j + 1][0] - words[j][0] < 0.05:
            j += 1
        if j - i + 1 < 3:
            keep += words[i:j + 1]
        i = j + 1
    return keep


# ---- main ----------------------------------------------------------------------------------------

def load_existing(song, size):
    """This song's details, also when the song was renamed after they were made (same size in bytes)."""
    folder = os.path.dirname(os.path.abspath(song))
    own = base(os.path.basename(song)) + ".details.json"
    for name in [own] + sorted(n for n in os.listdir(folder) if n.endswith(".details.json") and n != own):
        try:
            with open(os.path.join(folder, name), encoding="utf-8") as f:
                d = json.load(f)
            if d["version"] == VERSION and d["size_bytes"] == size:
                return d
        except (OSError, ValueError, KeyError):
            pass
    return None


def main():
    p = argparse.ArgumentParser()
    p.add_argument("song")
    p.add_argument("--lang", default="auto")
    p.add_argument("--lyrics")
    p.add_argument("--force", action="store_true", help="recognise the words again")
    p.add_argument("--max-minutes", type=float, help="do nothing for longer recordings (talk, not songs)")
    o = p.parse_args()
    began = time.time()
    if os.name == "nt":  # stay out of the way of recording and other work
        import ctypes
        k = ctypes.windll.kernel32
        k.GetCurrentProcess.restype = ctypes.c_void_p
        k.SetPriorityClass(ctypes.c_void_p(k.GetCurrentProcess()), 0x4000)

    size = os.path.getsize(o.song)
    lyrics_file = o.lyrics or base(o.song) + ".lyrics.txt"
    lyrics = read_lyrics(lyrics_file) if os.path.exists(lyrics_file) else []
    if o.lyrics and not lyrics:
        sys.exit("No lyric lines found in " + o.lyrics)
    d = None if o.force else load_existing(o.song, size)
    if d is None:
        say("STEP Reading the song")
        a = read_audio(o.song)
        if o.max_minutes and len(a) / SR > o.max_minutes * 60:
            say("SKIP longer than %g minutes" % o.max_minutes)
            return
        silences, loud, bpm = sound_facts(a)
        lang, words = recognise(a, o.lang, " ".join(t for _, t in lyrics[:6]))
        d = {"version": VERSION, "how_to_use": HOW_TO_USE, "song": "", "size_bytes": size,
             "duration": round(len(a) / SR, 2), "language": lang, "tempo_bpm_estimate": bpm,
             "silences": silences, "loudness_db_per_second": loud, "words": words}
    d["words"] = drop_collapsed(d["words"])
    d["song"] = os.path.basename(o.song)
    d["made"] = datetime.datetime.now().isoformat(timespec="seconds")
    if lyrics:
        d["lyrics_source"], d["lines"] = "given", align(lyrics, d["words"])
    elif d.get("lyrics_source") != "given":
        d["lyrics_source"], d["lines"] = "recognised", lines_from_words(d["words"])
    d["gaps"] = find_gaps(d["lines"], d["words"], d["duration"])

    order = ["version", "how_to_use", "song", "size_bytes", "made", "duration", "language", "tempo_bpm_estimate",
             "lyrics_source", "lines", "gaps", "silences", "loudness_db_per_second", "words"]
    # one line per entry: easy to read, and small
    parts = []
    for key in order:
        v = d[key]
        if key in ("lines", "gaps") and v:
            text = "[\n  " + ",\n  ".join(json.dumps(x, ensure_ascii=False) for x in v) + "\n ]"
        else:
            text = json.dumps(v, ensure_ascii=False)
        parts.append(' "%s": %s' % (key, text))
    out = base(o.song) + ".details.json"
    with open(out + ".tmp", "w", encoding="utf-8") as f:
        f.write("{\n" + ",\n".join(parts) + "\n}\n")
    os.replace(out + ".tmp", out)
    unsure = sum(1 for r in d["lines"] if r.get("estimated"))
    say("DONE %d lines, %d unsure, %d s: %s" % (len(d["lines"]), unsure, time.time() - began, out))


if __name__ == "__main__":
    main()
