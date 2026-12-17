# AntiGem Pet Companion — Standalone Android Floating Pet App

A standalone Android floating pet companion (Kotlin + Jetpack Compose) derived from the open-source AntiGem Pets engine (GPLv3), with **zero coding-agent / chat / terminal / IDE dependencies**.

It floats transparently above other apps with true touch pass-through, is controlled primarily from an **Android Quick Settings Tile** (no normal home-screen launcher icon), supports **8 built-in animated vector pets** plus **custom Picture Pet Packs (`.zip`)**, connects to a live **Pet Store** backed by [`shakti-73520/PetsPack`](https://github.com/shakti-73520/PetsPack), and includes a full **Companion Utility, 2-Pet Buddy, Sound, Chaos & AI Engine**.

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
  - Coordinates screen on/off and display rotation events with `PetEventManager`.
- **True Pass-Through Multi-Window Floating Architecture (`PetOverlayManager`):**
  1. **Primary Pet Touch Window (`petWin`):** Small window tightly sized to the pet's body (`FLAG_NOT_TOUCH_MODAL`) — only the pet consumes touches; every pixel outside passes straight through to underlying apps.
  2. **Primary Stage Window (`stageWin`):** `FLAG_NOT_TOUCHABLE` transparent layer for particles, sparkles, jumps, and speech bubbles.
  3. **Buddy Pet Touch & Stage Windows (`buddyWin`, `buddyStageWin`):** Spawned dynamically when **2-Pet Buddy Mode** is enabled so the second pet has its own touch interactions, dragging, speech bubbles, and particles.
  4. **Full-Screen Non-Touchable Overlay (`atmosphereWin`):** `MATCH_PARENT` + `FLAG_NOT_TOUCHABLE` layer rendering full-screen Atmosphere effects, Buddy toys (Soccer Ball, Yarn Ball, Star Disc), and Chaos visuals (Trampolines, Portals, Arcade Targets & Energy Beams, Gravity Magnet, Shockwaves, and Footprint Trails).
  5. **On-Demand Floating Menu Window (`menuWin`):** Opens on long-press of the pet with quick action chips (tricks, treat, nap, focus/stopwatch/countdown controls, hydration log, clean messes, settings, hide).
  6. **Floating App Notification Icon Window (`notifWin`):** Displays pending allowlisted app notification icons beside the pet for one-tap launch.
  7. **Interactive Mess Overlay Windows (`messWins`):** Renders tappable puddles/poop dropped by Living Pet mode in normalized screen coordinates until cleaned or faded.
  - Preserves exact screen `(x, y)` coordinates across app switches, rotations, and restarts (`PetPreferences`).

### Declared Android Permissions
**Core Permissions:**
- `INTERNET` — Pet Store catalog, pack downloads, and optional Groq AI requests
- `SYSTEM_ALERT_WINDOW` — Floating pet, buddy, atmosphere, and interactive overlay windows
- `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_SPECIAL_USE` — Persistent overlay service
- `POST_NOTIFICATIONS` — Ongoing service notification (runtime requested on Android 13+)
- `VIBRATE` — Optional haptic feedback on pet interaction & alerts
- `RECEIVE_BOOT_COMPLETED` — Restores active pet after device reboot

**Optional Permissions (managed in `PermissionManagerScreen`):**
- `BIND_NOTIFICATION_LISTENER_SERVICE` (`PetNotificationListener`) — Allowlisted app notification badges & media session detection
- `PACKAGE_USAGE_STATS` — Optional UsageStats-backed foreground app awareness (`AppContextHandler`) and Eye Rest screen-time tracking
- `MANAGE_EXTERNAL_STORAGE` / `READ_MEDIA_AUDIO` — Optional local audio access for Music Dance waveform & BPM analysis
- `<queries>` (`MAIN` / `LAUNCHER`) — Privacy-safe app discovery for the Notification Companion allowlist

---

## 2. Built-in Pets & Picture Pet Packs

### 8 Built-in Vector-Drawn Pets (`PetKind.drawn`)
All 8 pets run on the shared physics/spring simulation (`PetSim`) with custom vector art (`PetArt`), unique particle effects, custom speech lines, 4 color palettes each, nicknames, dedicated synthesized voices, and signature moves:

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
- Imports sprite-sheet / frame-based **Picture Pet `.zip` packs** (`manifest.json` + PNG sheets/frames; see [PETS_PACK_GUIDE.md](file:///data/user/0/ai.antigem/files/home/storage/shared/ShakPets/PETS_PACK_GUIDE.md)).
- Bakes packs locally into optimized binary atlases (`PackBaker`) for low RAM and crisp `FilterQuality.None` pixel-art or smooth-art rendering (`SpritePetArt`).
- Per-pack customization (`PackEditScreen`): nickname, playback speed (`0.5×–2.0×`), horizontal mirror, live Hue/Saturation/Brightness grading, interactive **Try It** buttons, stats, `.zip` export, and delete.

### Built-in Pet Store (`PetStore` & `PetStoreScreen`)
- Default catalog source: **`https://github.com/shakti-73520/PetsPack`** (with bundled offline fallback `app/src/main/assets/pet_store_fallback_index.json`).
- Supports custom GitHub repositories, 3 tabs (**All**, **Installed**, **Updates**), live download progress, and full detail modal.

---

## 3. Pet Simulation Engine: Walking, Edge-Climbing, Jumping & Power Loop (`PetSim`)

### Moods & Tricks
- **Moods:** `NORMAL`, `HAPPY`, `LOVE`, `SURPRISED`, `DIZZY`, `SLEEP`, `ANGRY`, `THINKING`.
- **Tricks:** `NONE`, `WANDER` (walk + mid-walk jumps), `CLIMB_EDGE`, `WAVE`, `HOP`, `SPIN`, `DANCE`, `LOOK_AROUND`, `YAWN`, `SPECIAL`, `EAT`, `BATHROOM_PEE`, `BATHROOM_POOP`, `STRETCH`, `GROOM`, `HICCUP`, `SNEEZE`, `SHIVER`, `STUMBLE`, `CLEAN_REACT`.

### Autonomous Walking, Edge-Climbing & Edge-Jumping
- Runs naturally on the idle trick scheduler (never immediately when idle, and respects **Tricks on its own** and **Wander around**).
- **Walk & Jump (`Trick.WANDER`):** Smooth walking strides with natural mid-walk hops and squash-and-stretch.
- **Edge & Perimeter Climbing (`Trick.CLIMB_EDGE`):**
  - Approaches the nearest climbable screen edge (left, right, or top) and smoothly rotates (`climbRot`: `90°` left wall, `180°` ceiling, `-90°` right wall, `0°` bottom) so feet stay planted on the edge.
  - Either climbs `0–2` corners and launches into a **parabolic edge jump from any height**, or performs a **full-perimeter climb** around all 4 screen edges before jumping or stepping down.
  - Lands with squash, light haptics, and pet-specific particles. Supported on both built-in vector pets (`PetArt`) and Picture Pet Packs (`SpritePetArt`).

### Gestures & Power-Friendly Frame Loop
- **Single Tap** (with Living Pet touch zones & bubble-pop), **Rapid Taps** (annoyed/angry), **Double Tap** (spin), **Drag & Fling** (spring physics, wall bounce, shake-to-dizzy), **Long Press** (floating menu).
- **Deep Rest (`restAfterS`):** Parks coroutine loop at **0% CPU/GPU** when still; wakes instantly on touches, blinks, tricks, or events.

---

## 4. Settings Screen (2-Tab Quilted Tactile UI + 17-Card Grid)

Visual language: **Warm Quilted Cream & Soft Lavender** tactile craft aesthetic (`Nunito` + `Plus Jakarta Sans` bundled fonts, stitched warm-linen cards, custom tactile lavender switches and tick-mark sliders, responsive phone & tablet layouts).

### Tab 1 — `Pets & Store`
- Active Pet Hero Card, Master ON/OFF switch, Permission Banners, Quick Settings Tile Card (Android 13+), Pet Store Card, 2-column Built-in Pet Grid, and Picture Pets Import Card.

### Tab 2 — `Size & Settings` (Quilted Grid → Dedicated Full-Screen Detail Views)
Displays a **2-column** (3-column on wide screens) quilted grid of **17 cards** (`SettingsGridTileCard`); tapping any card opens its dedicated full-screen detail view (`SettingsSectionDetailHost`) with `BackHandler` navigation:

1. **📏 Size & Look:** Size (`65%–165%`) & Opacity (`35%–100%`) sliders.
2. **🎭 Behaviour:** Tricks frequency, Wander around, Speech bubbles + Bubble time, Effects, Vibrate on touch, **Pet sounds** toggle + **Sound volume** (`10%–100%`), and Sleep timeout.
3. **⚡ Battery & Smoothness:** Presets (`Saver` / `Balanced` / `Lively` / `Always on`), Deep Rest, Idle FPS, Move FPS.
4. **🔋 Smart Battery:** Charge target (`80%–100%`), milestones (`25/50/75/target/100%`), low/critical alerts, temperature threshold, escalation, and quiet hours.
5. **🍅 Focus & Timer:** Pomodoro work/short-break/long-break durations, countdown timer, stopwatch, waiting badge, and timer sound.
6. **💧 Wellness:** Eye Rest (20-20-20 rule, optional UsageStats) and Hydration reminders with daily goal.
7. **🎵 Music & Dance:** 8 dance styles, beat sensitivity, dance intensity, bass-reactive movement, beat particles, drop specials, screen-off dancing, **Dance workout heat** toggle, **Potty break while dancing** toggle, and audio analysis mode.
8. **🔔 Notifications:** Allowlisted app picker, quiet mode, and pending notification badge.
9. **🏆 Habits & Streaks:** Daily pet care & focus streak tracking.
10. **🐾 Living Pet Life:** Frequency, intensity, touch zones, daily habits, cleanliness/hunger, and interactive bathroom drops.
11. **🧭 Motion Sense 2.0:** Tilt glide, shake, rotation, upside-down, linear impulses, compound gestures, and performance modes.
12. **🌌 Atmosphere FX:** 16 full-screen effects, event-to-effect mappings, intensity, and FPS presets.
13. **🤖 Groq AI:** API key setup & live test, model selector, tone, per-category toggles, **Direct 2-Pet Buddy Actions** toggle, cooldowns, and battery-saver guard.
14. **📱 App Context:** Foreground app-category reactions (Reading & Browsing, Gaming & Video, Late-Night Scrolling) and cooldowns.
15. **💞 2-Pet Buddy:** 2nd companion pet picker (any built-in pet or Picture Pack), size scale (`60%–100%`), frequency, and toggles for Talking, Playing/Football/Games, Dancing Together, Play-Fighting, Walking & Climbing Together, and Loving/Caring/Sharing.
16. **⚡ Chaos & Powers:** Toggles for all 6 Chaos systems + instant **"Trigger live on floating pet"** buttons for every power.
17. **🛠️ Tools & Perms:** Floating quick tools toggle and entry to `PermissionManagerScreen`.

---

## 5. Companion, Sound, Buddy, AI, Context & Chaos Engine (`com.example.companion`)

- **Unified Event & Priority Engine (`PetEventManager`, `PetPriorityResolver`, `PetReactionController`, `PetPackAnimationMapper`)**
- **Smart Battery (`BatteryEventHandler`):** Charging milestones, target/full reminders, thermal warnings & cooling recovery.
- **Focus, Pomodoro, Countdown & Stopwatch (`FocusEventHandler`)**
- **Wellness Reminders (`ReminderEventHandler`)**
- **Music & Real-Time Dance (`companion/music`):** 8 styles, 30+ movements, internal DSP & media-state fallback.
- **Notifications & Attention (`MediaAndNotifHandler`, `PetNotificationListener`)**
- **Living Pet Life (`companion/life`):** Touch zones, hunger/cleanliness, daily habits, interactive messes.
- **Motion Sense 2.0 (`companion/motion`):** Neutral upright pitch auto-snapping (prevents vertical bottom-edge falling when held facing user), aligned screen-rotation axis remapping (`ROTATION_0/90/180/270`), shake/tilt/rotation/compound gesture classification.
- **Full-Screen Atmosphere (`companion/atmosphere`):** 16 non-touchable Canvas effects.
- **App-Context Personalities (`companion/context`):**
  - *Reading & Browsing:* Peeks quietly from the side edge without blocking text.
  - *Gaming & Video:* Tucks neatly into a corner and cheers silently.
  - *Late-Night Scrolling:* Gentle yawn + sleepy rest reminder.
- **Multi-Pet Buddy Ecosystem (`companion/buddy`):**
  - Spawns a 2nd interactive companion pet with its own speech bubbles and touch window.
  - Activities: **Talking**, **Playing & Chasing**, **Playing Football** (passing a spinning soccer ball with arc physics + `"GOOOAL!"` celebration), **Playing Catch** (`STAR_DISC`), **Bouncy Yarn Ball**, **Screen Races**, **Dancing Together**, **Play-Fighting** (dash, bump, dizzy/angry, making up with hearts), **Walking & Climbing Together**, **Loving High-Fives**, **Treat Sharing**, **Comforting**, and **Sleep Sync**.
- **Dedicated Pet Sound Ecosystem (`companion/sound/PetSoundEngine`):**
  - Pure `AudioTrack` PCM synthesizer with distinct voice timbres per `PetKind` and 16 dedicated `PetSoundEvent`s (`TAP`, `DOUBLE_TAP_SPIN`, `JUMP`, `LAND`, `CLIMB_STEP`, `EAT_TREAT`, `HAPPY_CELEBRATE`, `LOVE`, `ANGRY_POKE`, `DIZZY`, `SLEEP_YAWN`, `SPECIAL_MOVE`, `FOOTBALL_KICK`, `GOAL_CHEER`, `PLAY_FIGHT_BUMP`, `BATHROOM_RELIEF`).
- **Groq AI Companion & 2-Pet Director (`companion/ai/GroqAiService`):**
  - Contextual pet speech across `Llama 3.1 8B`, `Llama 3.3 70B`, `Llama 4 Scout`, `GPT-OSS 20B`, and `Qwen 3 32B` (with reasoning-effort control and meta-reasoning guards so chain-of-thought never leaks into speech bubbles).
  - **2-Pet AI Director (`directTwoPets`):** Lets Groq AI choose both pets' next ecosystem activity and two-way dialogue.
- **Chaos, Parkour & Superpowers (`companion/chaos/ChaosEngineController`):**
  - **Parkour & Portals:** Screen-edge bounce trampolines (triple-backflip) and left/right edge warp portals.
  - **Superpowers:** Tornado Spin, Giant Mode (`1.85×`), Tiny Mode (`0.54×`), Earthquake Stomp shockwave.
  - **Mini Arcade Target Battle:** Bouncing targets zapped by both pets with pet-colored energy beams and live `COMBO xN!` counter.
  - **Pet Evolution & Aura:** Pulsing pet-colored overdrive aura.
  - **Physics Toybox:** Tappable Bubble Trap and swirling Gravity Magnet vortex.
  - **Footprint & Particle Trails:** Glowing pet-specific movement tracks.

---

## 6. Project Structure & Build

```text
app/src/main/
├── AndroidManifest.xml
├── assets/
│   └── pet_store_fallback_index.json
└── java/com/example/
    ├── PetCompanionApp.kt
    ├── companion/
    │   ├── PetEventManager.kt
    │   ├── PetPriorityResolver.kt
    │   ├── PetReactionController.kt
    │   ├── PetPackAnimationMapper.kt
    │   ├── CompanionModels.kt
    │   ├── BatteryEventHandler.kt
    │   ├── FocusEventHandler.kt
    │   ├── ReminderEventHandler.kt
    │   ├── MediaAndNotifHandler.kt
    │   ├── HabitEventHandler.kt
    │   ├── ai/                         # GroqAiService (speech + 2-pet director) & GroqAiModels
    │   ├── atmosphere/                 # AtmosphereController, Renderer & 16 effects
    │   ├── buddy/                      # BuddyEcosystemController & BuddyModels (2-pet ecosystem + toys)
    │   ├── chaos/                      # ChaosEngineController & ChaosModels (parkour, arcade, powers, trails)
    │   ├── context/                    # AppContextHandler & AppContextModels
    │   ├── life/                       # LivingPetController, personalities & mess state
    │   ├── motion/                     # MotionSensorEngine, SignalProcessor, GestureRecognizer & manager
    │   ├── music/                      # DanceChoreographyEngine & audio DSP analyzers
    │   └── sound/                      # PetSoundEngine (per-pet PCM synthesizer)
    ├── data/PetPreferences.kt
    ├── pet/
    │   ├── PetSim.kt                   # Physics, moods, tricks, climbing/jumping, particles, deep-rest
    │   ├── PetArt.kt                   # Canvas helpers, aura, bubble trap, waiting badge, effects
    │   ├── PetKinds.kt
    │   ├── PetStrings.kt
    │   ├── PetGemmy.kt … PetLotl.kt
    │   ├── FloatingMascot.kt
    │   └── pack/                       # Picture-pet .zip importer, baker, SpritePetArt, PetStore
    ├── service/
    │   ├── PetTileService.kt
    │   ├── PetOverlayService.kt
    │   ├── PetOverlayManager.kt        # Multi-window controller (pet, buddy, stage, atmosphere/chaos, menu, notif, mess)
    │   ├── PetNotificationListener.kt
    │   └── PetBootReceiver.kt
    └── ui/
        ├── PetSettingsActivity.kt
        ├── theme/
        └── settings/
            ├── QuiltedComponents.kt
            ├── SettingsGridDetailScreen.kt # 17-card grid tiles + full-screen section detail host
            ├── PetsSettingsScreen.kt
            ├── CompanionSettingsCards.kt
            ├── AppContextSettingsCard.kt
            ├── AtmosphereSettingsCard.kt
            ├── BuddySettingsCard.kt
            ├── ChaosSettingsCard.kt
            ├── GroqAiSettingsCard.kt
            ├── LivingPetSettingsCard.kt
            ├── MotionSenseSettingsCard.kt
            ├── MusicDanceSettingsCard.kt
            ├── PermissionManagerScreen.kt
            ├── PetEditScreens.kt
            └── PetStoreScreen.kt
```

- **Android SDK:** `minSdk = 24`, `targetSdk = 36`, `compileSdk = 36.1` (`app/build.gradle.kts`).
- **Build Script:** `./build-release.sh` supports standard Linux/macOS as well as **Termux/Android (`aarch64`)** (using native `openjdk-17` and `aapt2` via `-Pandroid.aapt2FromMavenOverride`, placing SDK tools in `$HOME/.shakpets-build-tools`), builds the release APK, signs it with the persistent `/my-upload-key.jks` keystore, verifies it with `apksigner`, and outputs `/antigem-pet-release.apk`.
- **License:** GNU General Public License v3.0 (`LICENSE`).
