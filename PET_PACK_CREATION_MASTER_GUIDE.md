# Master Specification: Creating a 100% Built-in-Quality Custom Pet `.zip` Pack

This guide is a **zero-ambiguity, production-grade specification** for an AI agent or artist to design, animate, validate, and package a custom **Picture Pet `.zip` pack** for **AntiGem Pet Companion** so that it matches the **8 built-in vector pets** (`Gemmy`, `Kitsu`, `Frost`, `Beep`, `Mochi`, `Cinder`, `Mist`, `Lotl`) in every single feature, mood, dance, living behaviour, motion reaction, Buddy Mode interaction, and speech personality.

---

## 0. Scope & Engine Boundary (Important for AI Agents)

**All engine logic already lives inside the Android app** — a `.zip` pack **never** contains code or runtime logic:
- **What the Android App Engine ALREADY Provides Automatically:**
  - Audio beat detection & choreography (`DanceChoreographyEngine`, `MusicAudioDspAnalyzer`)
  - 2-Pet Buddy Mode ecosystem (`BuddyEcosystemController`: talking, football, catch, yarn, racing, play-fighting, dancing/climbing together, loving)
  - Living Pet & Bathroom logic (`LivingPetController`: pee stream & puddle/poop overlays, cleaning, hunger, daily habits)
  - Motion Sense 2.0 (`MotionSensorEngine`: tilt, shake, rotation, upside-down, compound gestures)
  - Walking, Edge-Climbing & Edge-Jumping (`PetSim`: `90°`/`180°`/`-90°` wall/ceiling rotation & parabolic jumps)
  - Chaos & Superpowers (`ChaosEngineController`: trampolines, portals, arcade targets/beams, aura, bubble trap, trails)
  - Dedicated Pet Sound Ecosystem (`PetSoundEngine`)
- **What the `.zip` Pack Author / AI Agent MUST Do:**
  - Supply **high-quality transparent PNG/WebP sprite sheets** (with genuinely distinct frames for every behaviour) and **`pack.json` mappings** (`states`, `roam`, `reactions`, `antigem.moves`, `antigem.lines`, `antigem.motion`).
- **What the `.zip` Pack Author / AI Agent MUST NOT Do:**
  - Do **not** attempt to implement beat detection, Buddy Mode AI, physics, or Kotlin/Python runtime code inside the `.zip` — only `pack.json` and sprite sheets belong in the `.zip`.

---

## 1. Strict Quality Contract (No Shortcuts)

To achieve true built-in quality, **never** ship static placeholders or map 10 different behaviours to the same 2-frame loop:
1. **Dedicated Transparent Sprite Sheets:** Every behaviour group must have its own crisp RGBA `.png` (or `.webp`) sprite sheet with **100% transparent background** (no white/checkerboard/solid boxes, no clipped ears/tails/props).
2. **Multiple Genuinely Different Frames per Animation:**
   - **Looping motions** (`idle`, `walk`, `dance`, `bounce`, `sleeping`, `working`, `thinking`, `happy`, `love`, `dizzy`, `angry`, `pee`, `poop`, `groom`, `shiver`, `tilt_left`, `tilt_right`, `upside_down`): **4–8 genuinely distinct frames** showing real limb, ear/tail, eye, and body motion.
   - **One-shot actions** (`hop`, `jump`, `spin`, `special`, `celebrate`, `eat`, `wave`, `yawn`, `look`, `surprised`, `waking`, `stretch`, `clean`, `stumble`, `fall`, `recover`, `tapLeft`, `tapRight`, `tickle`, `annoyed`): **3–6 distinct keyframe poses** (anticipation → peak action → follow-through).
3. **Consistent Geometry & Baseline:**
   - Every frame in an animation has identical `frameW × frameH` pixels.
   - Keep the character's center horizontally aligned to `anchor.x` (`canvas.w / 2`) and feet planted on `anchor.baseline` (e.g. `58` on a `64×64` logical canvas) so walking, edge climbing, jumping, and standing never jitter.
   - Leave ~10–15% breathing margin inside the cell so ears, tails, hats, and jump arcs never clip at cell borders.

---

## 2. How Imported `.zip` Pets Work in the App

When imported via **Settings → Pets & Store → Import a pack** (or **Pet Store → Get**):
1. `PackImport.fromZip` accepts `pack.json` + sprite sheets at the **root** of `<pet-id>.zip` (or inside one top-level folder).
2. `PackParser.parse` validates `schema: 1`, `canvas`, `animations`, `states`, `reactions`, `roam`, and `antigem` (`moves`, `lines`, `motion`, `special_anim`).
3. `PackBaker` bakes the sheets into a low-RAM binary atlas.
4. The pet appears in **Tab 1 → Picture Pets** and in **Tab 2 → 2-Pet Buddy → Choose buddy pet**, and `SpritePetArt` + `PetPackAnimationMapper` drive it across **all** app systems.

### Hard Technical Limits (`PackLimits`)
- **`id`**: `^[a-z0-9]+(-[a-z0-9]+)*$` (lowercase letters, digits, hyphens only).
- **`pack.json`**: max `512 KB`.
- **`.zip` file**: max `64 MB` compressed, max `96 MB` expanded, max `512` entries.
- **Sprite sheet filenames**: flat `.png` or `.webp` filenames only (no `/`, `\`, `:`, or leading `.`), max `12 MB` per sheet, max `256` sheets, max `4096 × 4096 px` per sheet.
- **Total animations**: max `256` animations, max `4096` total frames.
- **Art Scaling**:
  - **Pixel Art:** `"pixelArt": true`, `"scale": 1`, `"canvas": {"w": 64, "h": 64}`, `frameW = 64`, `frameH = 64`.
  - **Smooth HD Art:** `"pixelArt": false`, `"scale": 3`, `"canvas": {"w": 64, "h": 64}`, `frameW = 192`, `frameH = 192`.

---

## 3. Complete Sprite Sheet & Animation Blueprint

Organize your pack into clean, dedicated sprite sheets (for example `core.png`, `moods.png`, `touch.png`, `dance.png`, `living.png`, `motion.png`, `special.png`) and define **every** animation below:

### A. Core States (`states` + `roam`) — 12 States
| State / Anim | Frames | `ms`/frame | `loop` | Visual Design Requirement |
| --- | --- | --- | --- | --- |
| `idle` | 4–6 | 200–280 | `true` | Gentle breathing + 1–2 blink frames + subtle ear/tail sway |
| `idle_blink` (optional `idlePool`) | 3 | 120–160 | `false` | Half-closed → closed → open eye blink |
| `walk` (`states.roam` & `roam.anim`) | 4–6 | 110–140 | `true` | Full alternating leg/foot stride; `roam.faces` set to `"left"`, `"right"`, or `"front"` |
| `thinking` | 4 | 220–260 | `true` | Curious upward/side glance, paw on chin or glowing antenna |
| `working` | 4 | 180–220 | `true` | Focused concentrating expression (glasses/spark/typing/busy pose) |
| `juggling` | 4 | 140–170 | `true` | Energetic playful rhythm loop |
| `sweeping` | 4 | 150–180 | `true` | Busy tidying/sweeping motion |
| `notification` | 4 | 140–170 | `false` | Alert perk-up with raised paw / bell / exclamation pose |
| `attention` | 4 | 140–170 | `false` | Waving both paws excitedly to get user attention |
| `error` | 4 | 130–160 | `false` | Dramatic shock/sweat-drop alert pose |
| `carrying` | 4 | 160–200 | `true` | Holding a tiny prop/parcel while bobbing |
| `sleeping` | 4 | 380–480 | `true` | Curled up, closed peaceful eyes, slow chest rise/fall |
| `waking` | 4 | 160–200 | `false` | Stretching arms, yawning, rubbing eyes open |

### B. All 8 Built-in Moods (`antigem.moves`)
| Mood Key | Frames | `ms`/frame | `loop` | Visual Design Requirement |
| --- | --- | --- | --- | --- |
| `happy` | 4 | 150–190 | `true` | Curved `^ ^` eyes, wide smile, cheerful bounce |
| `love` | 4 | 170–210 | `true` | Rosy blush cheeks, heart/sparkle eyes, warm cuddle pose |
| `surprised` | 3 | 120–180 | `false` | Wide `O` eyes, `o` mouth, ears/hair flared up |
| `dizzy` | 4 | 120–150 | `true` | Spiral `@ @` or `X` eyes, wobbly side-to-side head sway |
| `angry` | 4 | 130–160 | `true` | Furrowed brows, puffed cheeks, grumpy frown, clenched paws |
| `sad` | 4 | 240–300 | `true` | Droopy ears/eyes, slumped posture (used for Low Battery) |

### C. All Touch & Drag Interactions (`reactions`)
| Reaction Key | Frames | `ms`/frame | `loop` | Visual Design Requirement |
| --- | --- | --- | --- | --- |
| `tapLeft` | 3–4 | 110–140 | `false` | Flinches/leans slightly right and waves/smiles toward left tap |
| `tapRight` | 3–4 | 110–140 | `false` | Flinches/leans slightly left and waves/smiles toward right tap |
| `tickle` | 4 | 100–130 | `false` | Giggling squirm, closed happy eyes, wiggling paws |
| `tickle2` (variant) | 4 | 100–130 | `false` | Rolling laugh / belly-rub kick variant |
| `annoyed` | 4 | 110–140 | `false` | Crossed arms / grumpy huff when poked repeatedly |
| `drag` | 4 | 140–170 | `true` | Dangling legs/arms in mid-air while held by the scruff/body |

### D. Dedicated Music Dance & Beat Sequences (`antigem.moves`)
| Move Key | Frames | `ms`/frame | `loop` | Visual Design Requirement |
| --- | --- | --- | --- | --- |
| `dance` | 6–8 | 105–135 | `true` | Full rhythmic side-to-side groove, arm pumps, foot taps |
| `bounce` | 4 | 95–120 | `true` | Deep beat-synced squash-and-bounce |
| `jump` | 4 | 95–125 | `false` | High energetic leap with tucked legs |
| `hop` | 4 | 95–120 | `false` | Quick playful hop (also used on Edge Jumps & Football kicks) |
| `spin` | 4–6 | 80–105 | `false` | Full 360° turn-around frames (front → side → back → side → front) |
| `special` | 5–8 | 100–140 | `false` | Signature move (also set `"antigem.special_anim": "special"`) |
| `celebrate` | 4–6 | 110–140 | `false` | Victory leap / arms raised (Goal, Focus done, Full charge) |

### E. Complete Living, Bathroom, Cleaning & Grooming Behaviours (`antigem.moves`)
| Move Key | Frames | `ms`/frame | `loop` | Visual Design Requirement |
| --- | --- | --- | --- | --- |
| `pee` | 4 | 180–220 | `true` | Embarrassed blushing squat pose (engine overlays the stream + puddle) |
| `poop` | 4 | 180–220 | `true` | Straining/squeezed-eyes squat pose |
| `bathroom` | 4 | 180–220 | `true` | General bathroom pose fallback |
| `clean` | 4 | 120–150 | `false` | Sparkling refreshed happy shake after user cleans a mess |
| `stretch` | 4–5 | 150–190 | `false` | Long front-and-back limb stretch |
| `groom` | 4–6 | 140–170 | `true` | Licking paw / brushing ear / tidying self |
| `scratch` | 4 | 110–140 | `true` | Cute hind-leg or ear scratch |
| `eat` | 4–5 | 130–160 | `false` | Open mouth bite → chewing cheeks → happy swallow |
| `wave` | 4 | 130–160 | `false` | Friendly paw wave |
| `yawn` | 4 | 180–230 | `false` | Big sleepy yawn with paw over mouth |
| `look` | 4 | 170–220 | `false` | Looking left → right curiously (used for App-Context Reading peek) |
| `stumble` | 4 | 110–140 | `false` | Tripping forward clumsily |
| `fall` | 3 | 110–140 | `false` | Tumbling down |
| `recover` | 3 | 120–150 | `false` | Dusting off & standing back up |

### F. Unique Motion-Sensor & Atmosphere Reactions (`antigem.moves`)
| Move Key | Frames | `ms`/frame | `loop` | Visual Design Requirement |
| --- | --- | --- | --- | --- |
| `tilt_left` | 3 | 150–190 | `true` | Leaning left with outstretched balancing arms |
| `tilt_right` | 3 | 150–190 | `true` | Leaning right with outstretched balancing arms |
| `lean` | 3 | 150–190 | `true` | General balancing lean |
| `balance` | 4 | 150–180 | `true` | Arms-wide tightrope balance |
| `upside_down` | 4 | 150–190 | `true` | Hanging/dizzy upside-down reaction |
| `rotate` | 4 | 110–140 | `false` | Rotational spin follow-through |
| `shiver` | 4 | 85–110 | `true` | Arms hugged tight, shivering teeth/body (Cold/Rain atmosphere) |
| `umbrella` | 4 | 160–200 | `true` | Holding a cute umbrella or shielding head (Rainfall atmosphere) |

### G. Full 2-Pet Buddy Mode & Chaos Coverage
In **2-Pet Buddy Mode** and **Chaos & Powers**, the engine automatically combines your pack's `roam` (`walk`), `hop`, `dance`, `celebrate`, `eat`, `love`, `happy`, `angry`, `dizzy`, `surprised`, `wave`, `spin`, and `special` animations with `PetSim` physics (edge-climbing rotation, soccer ball kicking, play-fighting bumps, tornado spin, giant/tiny scale, bubble trap, and aura!). Providing **all** keys in Sections A–F guarantees 100% seamless Buddy Mode & Chaos parity.

---

## 4. Exact Timing, `anchor`, `hitBoxes`, `idlePool` & `antigem.motion`

### `timings` & `sleep`
```json
"timings": {
  "minDisplay": { "attention": 5200, "error": 4800, "notification": 3200, "working": 1000, "thinking": 1000 },
  "autoReturn": { "attention": 5200, "error": 4800 },
  "wakeMs": 900
},
"sleep": { "afterMs": 50000 }
```

### `antigem.motion` (Procedural Polish on Top of Sprites)
```json
"motion": {
  "bob": 0.55,
  "breathe": 0.75,
  "squash": 0.70,
  "tilt": 1.0,
  "spin": true,
  "shadow": 0.85,
  "size": 1.0
}
```
- Keep `bob` (`0.4–0.8`) and `squash` (`0.6–0.9`) enabled so jumps, football kicks, and landings feel springy and physical like the 8 built-in pets.

### All 18 `antigem.lines` Keys (Provide 2–5 Unique Lines Each)
`"hello"`, `"name"`, `"tap"`, `"work"`, `"done"`, `"waiting"`, `"error"`, `"wake"`, `"grab"`, `"fling"`, `"ouch"`, `"dizzy"`, `"angry"`, `"dance"`, `"eat"`, `"special"`, `"nap"`, `"bye"`.

---

## 5. Automated Pre-Import Validation Script (`validate_pack.py`)

Run this Python 3 script on your `.zip` file before importing into the app — it mirrors `PackImport.kt`, `PackManifest.kt`, and `PetPackAnimationMapper.kt` checks:

```python
#!/usr/bin/env python3
import json, re, sys, zipfile
from pathlib import Path

ID_RE = re.compile(r"^[a-z0-9]+(-[a-z0-9]+)*$")
REQUIRED_STATES = {"idle", "sleeping", "waking", "roam"}
RECOMMENDED_MOVES = {
    "dance", "bounce", "jump", "hop", "spin", "special", "celebrate",
    "eat", "wave", "yawn", "look", "love", "happy", "surprised", "dizzy", "angry", "sad",
    "pee", "poop", "bathroom", "clean", "stretch", "groom", "scratch", "stumble", "fall", "recover",
    "tilt_left", "tilt_right", "lean", "balance", "upside_down", "rotate", "shiver", "umbrella"
}
RECOMMENDED_REACTIONS = {"tapLeft", "tapRight", "tickle", "annoyed", "drag"}
RECOMMENDED_LINES = {
    "hello", "name", "tap", "work", "done", "waiting", "error", "wake",
    "grab", "fling", "ouch", "dizzy", "angry", "dance", "eat", "special", "nap", "bye"
}

def validate(zip_path: Path):
    assert zip_path.exists(), f"Missing {zip_path}"
    assert zip_path.stat().st_size <= 64 * 1024 * 1024, "Zip > 64 MB"
    with zipfile.ZipFile(zip_path) as z:
        names = [n for n in z.namelist() if not n.endswith("/") and not n.startswith("__MACOSX/")]
        packs = [n for n in names if n == "pack.json" or (n.count("/") == 1 and n.endswith("/pack.json"))]
        assert len(packs) == 1, f"Expected 1 pack.json at root or 1-level folder, found: {packs}"
        prefix = packs[0][:-len("pack.json")]
        data = json.loads(z.read(packs[0]).decode("utf-8-sig"))

        assert data.get("schema") == 1, "schema must be 1"
        assert ID_RE.match(data.get("id", "")), f"Invalid id: {data.get('id')}"
        canvas = data.get("canvas")
        assert isinstance(canvas, dict) and canvas.get("w", 0) > 0 and canvas.get("h", 0) > 0, "Invalid canvas"
        anims = data.get("animations", {})
        assert anims, "animations is empty"
        total_frames = 0
        for aname, a in anims.items():
            sheet = a["sheet"]
            assert "/" not in sheet and "\\" not in sheet, f"Sheet must be flat filename: {sheet}"
            assert (prefix + sheet) in names, f"Missing sheet in zip: {prefix + sheet}"
            box = a.get("box")
            assert isinstance(box, dict) and all(k in box for k in ("x", "y", "w", "h")), f"Missing/invalid animations.{aname}.box"
            assert box["w"] > 0 and box["h"] > 0, f"animations.{aname}.box: w and h must be > 0"
            assert len(a["frames"]) > 0, f"Empty frames in {aname}"
            total_frames += len(a["frames"])
        assert total_frames <= 4096, f"Too many frames: {total_frames}"

        states = data.get("states", {})
        missing_states = REQUIRED_STATES - set(states.keys())
        assert not missing_states, f"Missing required states: {missing_states}"

        ag = data.get("antigem", {})
        moves = set(ag.get("moves", {}).keys())
        reactions = set(data.get("reactions", {}).keys())
        lines = set(ag.get("lines", {}).keys())

        print(f"OK: {data['id']} ({len(anims)} anims, {total_frames} frames)")
        if RECOMMENDED_MOVES - moves:
            print("WARN missing recommended antigem.moves:", sorted(RECOMMENDED_MOVES - moves))
        if RECOMMENDED_REACTIONS - reactions:
            print("WARN missing recommended reactions:", sorted(RECOMMENDED_REACTIONS - reactions))
        if RECOMMENDED_LINES - lines:
            print("WARN missing recommended antigem.lines:", sorted(RECOMMENDED_LINES - lines))

if __name__ == "__main__":
    validate(Path(sys.argv[1]))
```

---

## 6. Authoritative Source-Verified Contract (No Repo Upload Needed)

If you are an AI agent building a `.zip` pack, **you do NOT need the AntiGem Android source project** — below are the **exact, verbatim parser & lookup tables** from `PackManifest.kt`, `SpritePetArt.kt`, `PackImport.kt`, and `PetPackAnimationMapper.kt`:

### A. `PackParser.parse(...)` Exact Required & Optional Schema (`PackManifest.kt`)
- **Required top-level fields:**
  - `"schema": 1` (must be integer `1`)
  - `"id": "..."` (non-empty string, `^[a-z0-9]+(-[a-z0-9]+)*$`)
  - `"canvas": { "w": <float > 0>, "h": <float > 0> }`
  - `"animations": { "<name>": { "sheet": "<flat.png|.webp>", "frameW": <1..4096>, "frameH": <1..4096>, "cols": <1..4096>, "box": { "x": <float>, "y": <float>, "w": <float > 0>, "h": <float > 0> }, "loop": <bool>, "frames": [ {"i": <int >= 0>, "ms": <1..3600000>}, ... ] } }`
  - `"states": { "idle": ["<anim>", ...], ... }` (**`states.idle` is mandatory**)

> [!CAUTION]
> **Common Import Error — `pack-schema : animations.<name>.box`:**
> `PackParser.parse` **requires** `"box": { "x": ..., "y": ..., "w": ..., "h": ... }` (with `w > 0` and `h > 0`, in logical `canvas` coordinates, e.g. `{"x": 0, "y": 0, "w": 64, "h": 64}`) on **every** animation object inside `"animations"`. Never omit `"box"` or leave it `null`, or the importer will reject the pack with `pack-schema : animations.idle.box`.
- **Optional top-level fields:**
  - `"name"`, `"author"`, `"license"`, `"source"`, `"pixelArt"` (bool, default `true`), `"scale"` (int, default `1`), `"anchor": {"x": <float>, "baseline": <float>}`, `"contentBox"`, `"tiers"`, `"timings": {"minDisplay": {...}, "autoReturn": {...}, "playMs": {...}, "wakeMs": <long>}`, `"reactions"`, `"roam": {"anim": "...", "faces": "left|right|front"}`, `"sleep": {"afterMs": <long>}`, `"hitBoxes"`, `"idlePool"`, `"bonus"`, `"antigem"`.

### B. Exact `PackStates` & `SpritePetArt` Lookup Chains
- **`PackStates.ALL`:** `["idle", "thinking", "working", "juggling", "sweeping", "notification", "attention", "error", "carrying", "sleeping", "waking"]`
- **`PackStates.REACTIONS`:** `["tapLeft", "tapRight", "tickle", "annoyed", "drag"]` (numbered variants like `tickle2`, `tickle3` automatically merge into `tickle`!)
- **`SpritePetArt` exact Trick → Move/State resolution:**
  - `Trick.DANCE` → `antigem.moves.dance` → `states.juggling` → `states.attention`
  - `Trick.SPECIAL` → `animations[antigem.special_anim]` → `antigem.moves.special` → `reactions.tickle`
  - `Trick.EAT` → `antigem.moves.eat` → `states.attention`
  - `Trick.SPIN` → `antigem.moves.spin` → `reactions.tickle`
  - `Trick.WAVE` → `antigem.moves.wave`
  - `Trick.HOP` → `antigem.moves.hop`
  - `Trick.YAWN` → `antigem.moves.yawn`
  - `Trick.LOOK_AROUND` → `antigem.moves.look`
  - `Trick.BATHROOM_PEE` → `antigem.moves.pee` → `bathroom` → `yawn`
  - `Trick.BATHROOM_POOP` → `antigem.moves.poop` → `bathroom` → `angry`
  - `Trick.STRETCH` → `antigem.moves.stretch` → `wake` → `happy`
  - `Trick.GROOM` → `antigem.moves.groom` → `scratch` → `happy`
  - `Trick.CLEAN_REACT` → `antigem.moves.clean` → `happy` → `states.attention`
  - `Trick.STUMBLE` → `antigem.moves.stumble` → `fall` → `surprised`
  - `Trick.HICCUP / SNEEZE / SHIVER` → `antigem.moves.surprised` → `yawn`
  - `Mood.LOVE` → `antigem.moves.love`
  - `Mood.SURPRISED` → `antigem.moves.surprised`
  - `Mood.HAPPY` → `antigem.moves.happy`
  - `Mood.DIZZY` (`CUE_DIZZY`) → `antigem.moves.dizzy` → `states.error`
  - `Mood.ANGRY` (`CUE_ANNOYED`) → `antigem.moves.angry` → `reactions.annoyed` → `states.error`

### C. Exact `PetPackAnimationMapper.UtilityAnimKey` Candidate Lists
- `NORMAL_CHARGING`: `["happy", "idle"]`
- `FULL_CHARGE`: `["celebrate", "attention", "happy"]`
- `CHARGING_REMINDER`: `["attention", "working", "thinking"]`
- `LOW_BATTERY`: `["sad", "dizzy", "yawn", "thinking"]`
- `CRITICAL_BATTERY`: `["angry", "annoyed", "error", "attention"]`
- `OVERHEATING`: `["dizzy", "angry", "annoyed", "error"]`
- `FOCUS_SESSION`: `["working", "thinking"]`
- `FOCUS_COMPLETION`: `["celebrate", "attention", "happy"]`
- `HYDRATION`: `["eat", "happy", "wave"]`
- `EYE_BREAK`: `["sleep", "sleeping", "yawn", "idle"]`
- `MUSIC`: `["dance", "juggling", "happy"]`
- `DANCE_BOUNCE`: `["bounce", "dance", "hop", "happy", "juggling", "idle"]`
- `DANCE_JUMP`: `["jump", "hop", "dance", "bounce", "happy", "attention"]`
- `DANCE_GROOVE`: `["dance", "juggling", "happy", "wave", "idle"]`
- `DANCE_DROP`: `["special", "celebrate", "dance", "jump", "attention", "happy"]`
- `NOTIFICATION`: `["notification", "attention", "wave"]`
- `BATHROOM_PEE`: `["pee", "bathroom", "yawn", "thinking", "idle"]`
- `BATHROOM_POOP`: `["poop", "bathroom", "thinking", "angry", "idle"]`
- `CLEAN_REACT`: `["clean", "happy", "celebrate", "attention", "idle"]`
- `STRETCH_WAKE`: `["wake", "waking", "stretch", "yawn", "happy", "idle"]`
- `GROOM_IDLE`: `["groom", "scratch", "happy", "idle"]`
- `MOTION_TILT_LEFT`: `["tilt_left", "lean", "balance", "roam", "idle"]`
- `MOTION_TILT_RIGHT`: `["tilt_right", "lean", "balance", "roam", "idle"]`
- `MOTION_SPIN`: `["spin", "rotate", "dance", "happy", "idle"]`
- `MOTION_UPSIDE_DOWN`: `["upside_down", "surprised", "dizzy", "balance", "error"]`
- `MOTION_STUMBLE`: `["stumble", "fall", "recover", "surprised", "dizzy", "error"]`
- `ATMOSPHERE_RAIN`: `["shiver", "umbrella", "surprised", "thinking", "idle"]`
- `ATMOSPHERE_STORM`: `["surprised", "dizzy", "attention", "error"]`
- `ATMOSPHERE_WOW`: `["celebrate", "happy", "attention", "wave", "idle"]`

---

## 7. Source-Verified Answers to Remaining Contract Questions

1. **Animation Selection Rules (`PetPackAnimationMapper` & `SpritePetArt`):**
   - **First vs Random:** `PetPackAnimationMapper.resolveForManifest` selects the **first** matching candidate in priority order (`animations` → `antigem.moves` → `reactions` → `states`). When a `states` key holds an array, `m.primary(state)` picks the **first** item; when `reactions` or `antigem.moves` holds an array, `reactWith` / `onRemote` picks **randomly** (`randomOrNull()`).
   - **Arrays supported:** Yes, `states`, `reactions`, and `antigem.moves` all accept either a single string or a JSON array of animation names.
   - **All candidates missing / Fallback priority:** `UtilityAnimKey.candidates` (in order) → `UtilityAnimKey.stateFallback` → `PackStates.FALLBACK[stateFallback]` → `states.idle[0]` (`manifest.idle.name`).
   - **Loop vs One-shot:** `PAnim.loop` (`true`/`false`, default `true`) controls frame wrapping vs holding on the last frame. `PackStates.isOneOff` (`attention`, `error`, `waking`) and reactions auto-return after `oneOffLength(state)` or `max(minMs, playMs / speed)`.
   - **Invalid or missing sprite sheets:** `PackImport.fromZip` throws `PackError` (fatal import error) if any sheet named in `animations` is missing, has a non-flat path, or exceeds `12 MB`. Unknown animation names inside `states`/`reactions`/`moves` emit a non-fatal warning and are skipped.
   - **Numbered reaction variants:** Yes — keys like `tickle2`, `tickle3` in `reactions` are automatically merged into `tickle` when `tickle` exists.
2. **Remaining `UtilityAnimKey` Mappings:**
   - **No additional mapping** after `ATMOSPHERE_WOW`. There are no extra battery, atmosphere, Buddy Mode, or Chaos `UtilityAnimKey` entries.
3. **Buddy Mode Exact Animation Mappings (`BuddyEcosystemController`):**
   - **No dedicated Buddy Mode `UtilityAnimKey` mappings.** Buddy Mode drives both `PetSim` instances using standard `PetSim` tricks/moods resolved via Section 6B:
     - *Talking:* `Trick.WAVE` (`wave`) + `Mood.HAPPY` (`happy`)
     - *Playing, Chasing, Football, Catch, Yarn, Racing:* `Trick.WANDER` (`roam`/`walk`) + `Mood.SURPRISED` (`surprised`) + `Mood.HAPPY` (`happy`) + `PetSim.jump()` (no dedicated `kick` key)
     - *Play-Fighting:* `Mood.ANGRY` (`angry`/`annoyed`/`error`) + `Mood.DIZZY` (`dizzy`/`error`) → `Mood.HAPPY` (`happy`) + `Mood.LOVE` (`love`)
     - *Dancing Together:* `Trick.DANCE` (`dance`/`juggling`/`attention`) + `Mood.HAPPY` (`happy`)
     - *Walking & Climbing Together:* `Trick.WANDER` / `Trick.CLIMB_EDGE` (`roam`/`walk`, rotated by `PetSim.climbRot`)
     - *Loving, High-Five, Comforting, Treat Sharing:* `Mood.LOVE` (`love`), `Trick.EAT` (`eat`/`attention`), `PetSim.jump()`
4. **Chaos & Superpowers Exact Animation Mappings (`ChaosEngineController`):**
   - **No dedicated Chaos `UtilityAnimKey` mappings.** Chaos Engine drives `PetSim` physics/moods (`Trick.SPIN`, `Mood.HAPPY`, `Mood.SURPRISED`, `Mood.LOVE`, `Mood.DIZZY`, `chaosScale`, `bubbleTrapped`, `superAuraIntensity`), while `PetOverlayManager` draws trampolines, portals, arcade targets/beams, magnet, shockwaves, and trails.
5. **Motion Sense Exact Animation Mappings (`PetMotionEventManager`):**
   - *Tilt Left / Right:* `MOTION_TILT_LEFT` / `MOTION_TILT_RIGHT` + `Mood.SURPRISED` (high intensity)
   - *Shake:* `Mood.DIZZY` (`dizzy`/`error`) or `Mood.SURPRISED` (`surprised`), plus `MOTION_STUMBLE` on strong shake
   - *Rotation:* `MOTION_SPIN` + `Trick.SPIN` + `Mood.HAPPY` / `Mood.SURPRISED`
   - *Upside-Down:* `MOTION_UPSIDE_DOWN` + `Mood.SURPRISED`
   - *Stumble & Recovery:* `MOTION_STUMBLE` + `Trick.STUMBLE` + `Mood.SURPRISED` → `Mood.HAPPY`
   - *Pickup / Compound gestures:* `STRETCH_WAKE` on pickup; `MOTION_SPIN`, `MOTION_TILT_*`, `Mood.LOVE`, `Mood.HAPPY`, `Mood.DIZZY`, `Trick.SPIN`, `Trick.HOP` on compound gestures.
6. **Additional Manifest Validation Rules (`PackManifest.kt`):**
   - **Unknown manifest keys:** Silently **ignored** (not rejected, not preserved).
   - `roam.faces`: `"left"`, `"right"`, or `"front"` (default `"left"`, or `"front"` if `flip: false`).
   - `idlePool`: `ms` clamped to `100..120000`, `weight` clamped to `1..1000`.
   - `bonus`: `chance` clamped to `0..1` (ignored if `<= 0` or empty).
   - `tiers`: sorted descending by `min >= 1`.
   - `antigem.motion`: `bob`/`breathe` (`0..3`), `squash`/`tilt` (`0..2`), `shadow` (`0..1`), `size` (`0.3..3`).
   - `antigem.lines`: string or array per key (strings trimmed to 180 chars).
7. **Final Source-Contract Confirmation:**
   - Confirmed: Sections 6 and 7 are the **complete, 100% source-verified contract** from `PackManifest.kt`, `SpritePetArt.kt`, `PackImport.kt`, `PetPackAnimationMapper.kt`, `BuddyEcosystemController.kt`, `ChaosEngineController.kt`, and `PetMotionEventManager.kt`. No additional manifest fields or animation lookup tables exist.


