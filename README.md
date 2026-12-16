# AntiGem Pet Companion — Standalone Android Floating Pet App

A completely standalone Android floating pet companion (Kotlin + Jetpack Compose) derived from the open-source AntiGem Pets engine (GPLv3), with **zero coding-agent / chat / terminal / IDE dependencies**.

It floats transparently above other apps with true touch pass-through, is controlled primarily from an **Android Quick Settings Tile** (no normal home-screen launcher icon), supports **8 built-in animated vector pets** plus **custom Picture Pet Packs (`.zip`)**, and connects to a live **Pet Store** backed by [`shakti-73520/PetsPack`](https://github.com/shakti-73520/PetsPack).

---

## 1. Core Architecture & System Integration

- **No Normal Launcher Screen:** No `MAIN/LAUNCHER` activity. The primary toggle is a custom **Quick Settings Tile** (`PetTileService`).
- **Dedicated Settings Activity (`PetSettingsActivity`):** Accessible via:
  - Long-pressing the Quick Settings tile (`QS_TILE_PREFERENCES`)
  - Tapping **Settings** in the pet's long-press floating menu
  - Tapping the ongoing foreground notification
  - Opening Settings never destroys or resets the active floating pet session.
- **Foreground Overlay Service (`PetOverlayService`):**
  - Runs as `foregroundServiceType="specialUse"` with a low-priority persistent notification (including quick Settings & Turn Off actions).
  - Automatically restores an active floating pet on boot or app update (`PetBootReceiver` listening to `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`).
- **True Pass-Through 3-Window Floating Architecture (`PetOverlayManager`):**
  1. **Pet Touch Window:** Small window tightly sized to the pet's body (`SYSTEM_ALERT_WINDOW`) — only the pet consumes touches; every pixel outside passes straight through to underlying apps.
  2. **Non-Touchable Effects & Speech Bubble Window:** `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE` transparent layer so particles, sparkles, jumps, and speech bubbles render cleanly outside the pet's touch hitbox without blocking taps.
  3. **On-Demand Floating Menu Window:** Opens on long-press of the pet with quick action chips, then cleanly dismisses.
  - Preserves exact screen `(x, y)` coordinates across app switches, rotations, and restarts (`PetPreferences`).
  - Automatically respects secure surfaces and screen bounds.

### Declared Android Permissions
- `INTERNET` — Pet Store catalog & pack downloads
- `SYSTEM_ALERT_WINDOW` — Floating pet overlay
- `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_SPECIAL_USE` — Persistent overlay service
- `POST_NOTIFICATIONS` — Ongoing service notification (runtime requested on Android 13+)
- `VIBRATE` — Optional haptic feedback on pet interaction
- `RECEIVE_BOOT_COMPLETED` — Restores active pet after device reboot

---

## 2. Built-in Pets & Picture Pet Packs

### 8 Built-in Vector-Drawn Pets (`PetKind.drawn`)
All 8 pets run on the shared physics/spring simulation (`PetSim`) with custom vector art (`PetArt`), unique particle effects, custom speech lines, 4 color palettes each, nicknames, and signature moves:

| Pet | Emoji | Tagline | Treat | Signature Move | Palettes (4) | Special Option |
| --- | --- | --- | --- | --- | --- | --- |
| **Gemmy** | 💜 | Gem buddy | ⭐ | Sparkle burst | Classic, Mint, Sunset, Midnight | — |
| **Kitsu** | 🦊 | Nine-tailed fox | 🍣 | Foxfire | Amber, Snow, Spirit, Shadow | Tail count (`1, 3, 5, 7, 9`) |
| **Frost** | 🐻‍❄️ | Polar bear cub | 🐟 | Axe throw / Snow flurry | Polar, Arctic, Honey, Cocoa | Axe (`On / Off`) |
| **Beep** | 🤖 | Little robot | 🔋 | Signal scan (with animated LED) | Silver, Retro, Rose, Gold | — |
| **Mochi** | 🐱 | Round cat | 🥛 | Purr / Knead | Snow, Ginger, Tuxedo, Tabby | Collar bell (`On / Off`) |
| **Cinder** | 🐉 | Baby dragon | 🌶️ | Fire breath | Ember, Jade, Sapphire, Amethyst | — |
| **Mist** | 👻 | Little ghost | 🍬 | Spooky vanish | Classic, Mint, Lilac, Pumpkin | — |
| **Lotl** | 🦎 | Axolotl | 🦐 | Bubble burst | Pink, Wild, Gold, Blue | — |

### Picture Pet Pack Engine (`com.example.pet.pack`)
- Imports sprite-sheet / frame-based **Picture Pet `.zip` packs** (`manifest.json` + PNG sheets/frames).
- Bakes packs locally into optimized binary atlases (`PackBaker`) for low RAM and crisp `FilterQuality.None` pixel-art or smooth-art rendering (`SpritePetArt`).
- Per-pack customization (`PackEditScreen`):
  - Custom nickname
  - Playback speed (`0.5× – 2.0×`) and horizontal mirror toggle
  - Live color grading: Hue (`-180°..+180°`), Saturation (`0%..200%`), Brightness (`-50%..+50%`), Reset colour
  - Interactive **Try It** buttons (Tap Left, Tap Right, Tickle, Special, Dance, Treat, Angry, Nap) + dynamic chips for every animation state defined in the pack
  - Pack stats (animations, frames, cells, size in MB, pixel/smooth art, warnings)
  - Export pack back to `.zip` and Delete pack with confirmation

### Built-in Pet Store (`PetStore` & `PetStoreScreen`)
- Default catalog source: **`https://github.com/shakti-73520/PetsPack`** (reads `catalog.json` / releases).
- Supports adding/removing **custom GitHub repositories** as extra store sources.
- 3 swipeable tabs: **All**, **Installed (n)**, **Updates (n)**.
- One-tap **Get**, **Update**, **Replace**, **Use**, and **Delete** with live download progress bar and full detail modal (preview image, description, author, version, license, size, animation/frame count, `#tags`, GitHub link).

---

## 3. Pet Simulation Engine, Moods, Tricks & Interactions (`PetSim`)

### Built-in Moods (`enum class Mood`)
- `NORMAL` — Relaxed idle, gentle breathing, periodic blinking and glancing
- `HAPPY` — Joyful expression (dancing, eating, held calmly, celebrations)
- `LOVE` — Affectionate expression with heart particles
- `SURPRISED` — Startled reaction (grabbed, flung, sudden alerts)
- `DIZZY` — Triggered when shaken back-and-forth while dragging or from Try It
- `SLEEP` — Curled up with floating `Zzz` particles and slow breathing
- `ANGRY` — Triggered by rapid repeated poking or Try It
- `THINKING` — Concentrating/active state (blinking robot LED, animated effects, pack `thinking`/`working` animations)

### Built-in Tricks & Animations (`enum class Trick`)
- `NONE`, `WANDER` (walks/hops to random screen positions), `WAVE`, `HOP`, `SPIN`, `DANCE`, `LOOK_AROUND`, `YAWN`, `SPECIAL` (each pet's signature move), `EAT` (catches & eats its treat).

### Floating Pet Gestures & Controls
- **Single Tap:** Wakes pet / says name or cheerful reaction / plays tap animation (left/right directional awareness for picture pets).
- **Rapid Taps (Poke):** Makes the pet annoyed/angry with playful speech lines.
- **Double Tap:** Spin trick.
- **Drag & Fling:** Spring physics (`squash`, `tilt`, `antenna/ears/tails`, `legs`), wall bounce, shake-to-make-dizzy, saves resting screen position.
- **Long Press:** Opens the 2×3 floating **Pet Menu**:
  - Row 1: `💃 Dance` | `✨ Signature Move` | `⭐ Treat`
  - Row 2: `😴 Nap` | `⚙️ Settings` | `👋 Hide`

### Particle Effects Pool (Zero Per-Frame Allocation)
- `P_HEART` (hearts)
- `P_SPARKLE` (sparkles / confetti bursts)
- `P_Z` (floating `Zzz` sleep bubbles)
- `P_FX` (each pet's custom effect: foxfire, snowflakes, bubbles, fire, signal rings, ghost mist, etc.)

### Power & Battery-Friendly Frame Loop
- Full frame rate (`moveFps`: `30 fps`, `60 fps`, or `Screen` refresh rate) only while moving/animating.
- Lower hover frame rate (`idleFps`: `15 / 20 / 30 / 60 fps`) while floating gently.
- **Deep Rest (`restAfterS`: `2s / 5s / 15s / 30s / Off`):** Smoothly eases to a still pose and parks the coroutine loop at **0% CPU/GPU**, waking only for blinks, scheduled idle tricks, snores, touches, or state events.
- Presets: **Saver**, **Balanced**, **Lively**, **Always on**.
- Automatic thermal/power-saver protection for picture packs (`PackPower`).

---

## 4. Current Settings Screen (2-Tab Quilted Tactile UI)

Visual language: **Warm Quilted Cream & Soft Lavender** tactile craft aesthetic (`Nunito` + `Plus Jakarta Sans` bundled fonts, stitched warm-linen cards, custom tactile lavender switches and tick-mark sliders, warm peach permission banners, responsive layout for phones & tablets).

### Tab 1 — `Pets & Store`
- **Active Pet Hero Card:** Diamond-quilted lavender stage with live interactive pet preview, customize gear button, and `✓ In use` badge.
- **Show a floating pet:** Master ON/OFF switch (synced with Quick Settings Tile).
- **Permission Banners (shown only when needed):** Overlay permission (`SYSTEM_ALERT_WINDOW`) and Notification permission (`POST_NOTIFICATIONS` on Android 13+).
- **Quick Settings Tile Card (Android 13+):** One-tap `+ Add tile` system prompt.
- **Pet Store Card:** Opens live store (also surfaces available update count).
- **Choose Your Pet:** 2-column grid of all 8 built-in pets with live mini previews, `✓ In use` status, and gear customize buttons.
- **Picture Pets Card:** Lists installed `.zip` packs + full-width `Import a pack` button.

### Tab 2 — `Size & Settings`
- **Size & Look:** Size slider (`65% – 165%`), Opacity slider (`35% – 100%`).
- **Behaviour:**
  - *Tricks on its own:* `Off` / `Rare` / `Normal` / `Often`
  - *Wander around* toggle
  - *Speech bubbles* toggle + *Bubble time* slider (`0.5× – 2.0×`)
  - *Effects* toggle (hearts, sparkles, pet FX)
  - *Vibrate on touch* toggle (haptics)
  - *Falls asleep when left alone:* `30 s` / `50 s` / `2 min` / `5 min` / `Off`
- **Battery & Smoothness:**
  - Presets (`Saver` / `Balanced` / `Lively` / `Always on`)
  - *Goes still after:* `2 s` / `5 s` / `15 s` / `30 s` / `Off`
  - *Frame rate while floating:* `15 / 20 / 30 / 60 fps`
  - *Frame rate while moving:* `30 fps` / `60 fps` / `Screen`
- **Restore defaults** button + GPLv3 attribution footer.

---

## 5. Already-Built Engine Hooks Ready for Real-World Utility Features

These visual states & APIs **already exist inside `PetSim`, `PetArt`, and `SpritePetArt`** (originally built for coding-agent events, currently dormant in standalone mode) and can be wired directly to real Android utilities with minimal overhead:

1. **`Mood.THINKING` / `setAgentWorking(Boolean)` + Pack `thinking` / `working` animations:**
   - Pet enters an active/concentrating loop (blinking antenna/LED, periodic particle FX, animated working sprites).
2. **`waitingBadge: Int` + `drawWaitingBadge(n)` + Pack `notification` animation:**
   - Draws a crisp numbered badge (`1`, `2`, `3`…) right beside the pet and triggers an attention-getting bounce.
3. **`onChatDone()` / Celebration Burst + Pack `attention` animation:**
   - Joyful jump + sparkle/heart burst + speech bubble announcement + optional haptic pulse.
4. **Live Speech Bubble System (`say(...)` / `speechText`):**
   - Can pop short, contextual, non-intrusive callouts above any app (respecting user's bubble duration and speech toggle).
5. **All 8 Moods & Effects (`HAPPY`, `LOVE`, `SURPRISED`, `DIZZY`, `SLEEP`, `ANGRY`, `THINKING`, `NORMAL`):**
   - Can reflect real device conditions (e.g., battery level, charging state, battery temperature, focus timers, audio playback, reminders) in an expressive, alive way.
6. **Foreground Service (`PetOverlayService`) & Persistent Settings (`PetPreferences`):**
   - Already running while the pet is visible — ideal for registering lightweight system `BroadcastReceiver`s like `Intent.ACTION_BATTERY_CHANGED`, `ACTION_POWER_CONNECTED`, `ACTION_POWER_DISCONNECTED`, screen on/off, audio playback, or timer coroutines with near-zero battery cost.
7. **2×3 Floating Long-Press Menu (`PetMenu`):**
   - Easily extensible with quick utility chips or a dedicated utility action.

---

## 6. Project Structure & Build

```text
app/src/main/java/com/example/
├── PetCompanionApp.kt              # Application init (Preferences, Packs, Store)
├── data/PetPreferences.kt          # SharedPreferences + StateFlow persistence (settings, active state, x/y pos)
├── pet/
│   ├── PetSim.kt                   # Shared physics, moods, tricks, particles, deep-rest loop
│   ├── PetArt.kt                   # Shared canvas helpers, expressions, waiting badge, effects
│   ├── PetKinds.kt                 # 8 built-in pets, PetSettings, PetPower, PetLines
│   ├── PetGemmy.kt … PetLotl.kt    # Vector art for all 8 built-in pets
│   ├── FloatingMascot.kt           # PetPreview, MascotSpeechBubble, PetMenu
│   └── pack/                       # Picture-pet .zip importer, baker, SpritePetArt, PetStore
├── service/
│   ├── PetTileService.kt           # Android Quick Settings Tile (ON/OFF + state sync)
│   ├── PetOverlayService.kt        # Foreground service hosting floating pet
│   ├── PetOverlayManager.kt        # 3-window touch-pass-through WindowManager controller
│   └── PetBootReceiver.kt          # Auto-restore on boot / update
└── ui/
    ├── PetSettingsActivity.kt      # Settings host activity (QS_TILE_PREFERENCES)
    ├── theme/                      # Warm Quilted Cream & Lavender theme + Nunito/Plus Jakarta Sans
    └── settings/
        ├── QuiltedComponents.kt    # Stitched cards, quilted tabs, custom switches & sliders
        ├── PetsSettingsScreen.kt   # 2-tab Settings UI (Pets & Store / Size & Settings)
        ├── PetEditScreens.kt       # Built-in & Picture Pet customize screens
        └── PetStoreScreen.kt       # Live Pet Store UI
```

- **Build Script:** `./build-release.sh` automatically resolves toolchain dependencies, builds the release APK, signs it with the persistent `/my-upload-key.jks` keystore, verifies it with `apksigner`, and outputs `/antigem-pet-release.apk`.
- **License:** GNU General Public License v3.0 (`LICENSE`).
