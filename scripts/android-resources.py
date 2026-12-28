#!/usr/bin/env python3
"""Makes the Android app's words and symbols from the iPhone app's.

usage: scripts/android-resources.py <folder of the framework7-icons npm package>

- assets/strings/<language>.tsv from Localizable.xcstrings: the English text is
  the key, as it is in the Swift sources.
- assets/symbols.tsv from the asset catalog and, for the names the iPhone has
  from the system, from Framework7 Icons (MIT), which draws the same ones.
"""
import glob, json, os, re, sys

root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
out = os.path.join(root, "android/app/src/main/assets")
apple = os.path.join(root, "AppleApp")

# ---- Words -----------------------------------------------------------------

def clean(text):
    return text.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")

def forms(entry):
    """{'': text} or {'one': …, 'other': …}; None when there is nothing usable."""
    if "substitutions" in entry:
        whole = entry.get("stringUnit", {}).get("value", "")
        subs = entry["substitutions"]
        if len(subs) != 1: return None
        name, sub = next(iter(subs.items()))
        plural = sub.get("variations", {}).get("plural")
        if not plural: return None
        spec = "%" + str(sub.get("argNum", 1)) + "$" + sub.get("formatSpecifier", "lld")
        return {k: re.sub(r"%(\d+\$)?#@" + re.escape(name) + "@", lambda m: v["stringUnit"]["value"].replace("%arg", spec), whole)
                for k, v in plural.items() if "stringUnit" in v}
    if "variations" in entry:
        kinds = entry["variations"]
        if "plural" in kinds:
            return {k: v["stringUnit"]["value"] for k, v in kinds["plural"].items() if "stringUnit" in v}
        if "device" in kinds:
            device = kinds["device"]
            best = device.get("iphone") or device.get("other")
            return forms(best) if best else None
        return None
    value = entry.get("stringUnit", {}).get("value")
    return {"": value} if value is not None else None

catalog = json.load(open(os.path.join(apple, "Resources/Localization/Localizable.xcstrings")))["strings"]
languages = {}
for key, item in catalog.items():
    for language, entry in item.get("localizations", {}).items():
        found = forms(entry)
        if not found or (language != "en" and found == {"": key}): continue
        languages.setdefault(language, []).append((key, found))
os.makedirs(os.path.join(out, "strings"), exist_ok=True)
for old in glob.glob(os.path.join(out, "strings/*.tsv")): os.remove(old)
for language, rows in languages.items():
    with open(os.path.join(out, "strings", language + ".tsv"), "w") as f:
        for key, found in sorted(rows):
            f.write("\t".join([clean(key)] + [k + "=" + clean(v) for k, v in sorted(found.items())]) + "\n")

# ---- Symbols ---------------------------------------------------------------

# What the system calls something else than Framework7 does.
ALIASES = {
    "magnifyingglass": "search", "gearshape": "gear_alt", "gearshape.fill": "gear_alt_fill",
    "chevron.backward": "chevron_left", "chevron.forward": "chevron_right",
    "square.and.arrow.up": "square_arrow_up", "square.and.arrow.down": "square_arrow_down",
    "line.3.horizontal": "line_horizontal_3", "line.3.horizontal.decrease": "line_horizontal_3_decrease",
    "speaker.wave.1.fill": "speaker_1_fill", "speaker.wave.2": "speaker_2", "speaker.wave.2.fill": "speaker_2_fill",
    "speaker.wave.3.fill": "speaker_3_fill", "infinity": "infinite", "questionmark.circle": "question_circle",
    "questionmark.circle.fill": "question_circle_fill", "iphone": "device_phone_portrait",
    "iphone.radiowaves.left.and.right": "device_phone_portrait", "dot.radiowaves.left.and.right": "dot_radiowaves_left_right",
    "antenna.radiowaves.left.and.right": "antenna_radiowaves_left_right", "wand.and.stars": "wand_stars",
    "arrow.up.left.and.arrow.down.right": "arrow_up_left_arrow_down_right", "arrow.down.right.and.arrow.up.left": "arrow_down_right_arrow_up_left",
    "arrow.triangle.2.circlepath": "arrow_2_circlepath", "arrow.triangle.merge": "arrow_merge",
    "arrow.uturn.backward": "arrow_uturn_left", "clock.arrow.circlepath": "clock", "clock.badge.xmark": "clock",
    "doc.badge.plus": "doc_append", "doc.text.magnifyingglass": "doc_text_search", "guitars.fill": "guitars",
    "music.microphone": "music_mic", "music.note.house": "music_house", "person.2.slash": "person_2",
    "rectangle.portrait.and.arrow.forward": "square_arrow_right", "rectangle.portrait.and.arrow.right": "square_arrow_right",
    "video.fill": "videocam_fill", "video.badge.plus": "videocam_fill", "character.bubble": "text_bubble",
    "chart.line.uptrend.xyaxis": "graph_square", "circle.dotted": "circle", "exclamationmark.arrow.circlepath": "exclamationmark_circle",
    "gauge.with.needle": "gauge", "icloud.and.arrow.up": "cloud_upload", "internaldrive": "tray_full",
    "externaldrive.connected.to.line.below": "tray_2", "server.rack": "tray_2", "metronome.fill": "metronome",
    "homepod.fill": "hifispeaker_fill", "hand.tap": "hand_draw", "repeat.1.circle.fill": "repeat_1",
    "airplayaudio": "airplayaudio", "cable.connector": "link", "cpu": "gear_alt", "aspectratio": "rectangle_expand_vertical",
    "arrow.down.app": "square_arrow_down", "arrow.down.app.fill": "square_arrow_down_fill", "spatialaudio": "waveform_circle",
    "square.2.layers.3d": "square_stack_3d_down_right", "text.line.first.and.arrowtriangle.forward": "text_insert",
    "tv.and.hifispeaker.fill": "tv_music_note_fill", "pip.enter": "rectangle_on_rectangle", "pip.exit": "rectangle_on_rectangle",
    "airpods.pro": "headphones", "airpods.gen3": "headphones", "beats.headphones": "headphones", "key.icloud": "cloud",
    "platter.filled.top.iphone": "device_phone_portrait", "rectangle.portrait.rotate": "device_phone_landscape",
    "rectangle.landscape.rotate": "device_phone_portrait", "e.square.fill": "textformat_alt",
    "chevron.up.chevron.down": "chevron_up_chevron_down", "chevron.up": "chevron_up", "opticaldisc": "smallcircle_circle", "stethoscope": "waveform_path_ecg", "pianokeys": "piano", "trash": "trash", "person.crop.circle.fill": "person_crop_circle_fill",
}
kit = {}
if len(sys.argv) > 1:
    for path in glob.glob(os.path.join(sys.argv[1], "svg/*.svg")):
        kit[os.path.basename(path)[:-4]] = path

def attribute(tag, name, fallback=None):
    found = re.search(r'[\s"]' + name + r'="([^"]*)"', tag)
    return found[1] if found else fallback

def shapes(path):
    """name-less line: width, height, then kind~transform~stroke width~colour~path for each part."""
    svg = open(path).read()
    head = re.search(r"<svg[^>]*>", svg)[0]
    box = attribute(head, "viewBox")
    x, y, w, h = map(float, re.split(r"[ ,]+", box)) if box else (0, 0, float(attribute(head, "width")), float(attribute(head, "height")))
    parts, moved = [], []
    for close, tag, body in re.findall(r"<(/?)(\w+)([^>]*)>", svg):
        if tag == "g":
            if close: moved.pop() if moved else None
            elif not body.endswith("/"): moved.append(attribute(body, "transform", ""))
            continue
        if close or tag not in ("path", "circle", "polygon", "rect"): continue
        fill, stroke = attribute(body, "fill"), attribute(body, "stroke")
        if fill == "none" and not stroke: continue
        if tag == "path": d = attribute(body, "d")
        elif tag == "circle":
            cx, cy, r = (float(attribute(body, k)) for k in ("cx", "cy", "r"))
            d = f"M{cx - r},{cy}a{r},{r} 0 1 0 {2 * r},0a{r},{r} 0 1 0 {-2 * r},0Z"
        elif tag == "polygon": d = "M" + attribute(body, "points").strip().replace(" ", "L") + "Z"
        else:
            if attribute(body, "x") is None: continue
            rx, ry, rw, rh = (float(attribute(body, k, "0")) for k in ("x", "y", "width", "height"))
            d = f"M{rx},{ry}h{rw}v{rh}h{-rw}Z"
        kind = "s" if fill == "none" else "b" if stroke else "e" if attribute(body, "fill-rule") == "evenodd" else "f"
        colour = fill if fill and re.match(r"#[0-9A-Fa-f]{6}$", fill) and fill.lower() != "#ffffff" else ""
        transform = " ".join(filter(None, moved + [attribute(body, "transform", "")]))
        if x or y: transform = f"translate({-x} {-y}) " + transform
        parts.append("~".join([kind, transform.strip(), attribute(body, "stroke-width", ""), colour, re.sub(r"\s+", " ", d.strip())]))
    return "\t".join([f"{w:g}", f"{h:g}"] + parts)

lines, missing = {}, []
for path in glob.glob(os.path.join(apple, "Assets.xcassets/*.imageset/*.svg")):
    lines[os.path.basename(os.path.dirname(path)).removesuffix(".imageset")] = shapes(path)
if kit:
    swift = "".join(open(p).read() for p in glob.glob(os.path.join(apple, "Sources/**/*.swift"), recursive=True))
    kotlin = "".join(open(p).read() for p in glob.glob(os.path.join(root, "android/app/src/main/java/**/*.kt"), recursive=True))
    words = set(re.findall(r'"([a-z0-9]+(?:\.[a-z0-9]+)*)"', swift)) | set(re.findall(r'"([a-z0-9]+(?:\.[a-z0-9]+)*)"', kotlin))
    for name in sorted(words | set(ALIASES)):
        path = kit.get(ALIASES.get(name, name.replace(".", "_")))
        if path: lines[name] = shapes(path)
        elif name in ALIASES: missing.append(name + "→" + ALIASES[name])
    with open(os.path.join(out, "symbols.tsv"), "w") as f:
        for name in sorted(lines): f.write(name + "\t" + lines[name] + "\n")
print(len(languages), "languages,", len(lines), "symbols", "missing: " + ", ".join(missing) if missing else "")
