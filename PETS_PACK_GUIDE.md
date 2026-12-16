# PetsPack Guide — Designing, Publishing & Loading Custom Pets

This standalone **AntiGem Pet** app now loads its built-in **Pet Store** directly from your GitHub repository:

- **Built-in Store Repository:** `https://github.com/shakti-73520/PetsPack`
- **Live Index URL fetched by the app:** `https://raw.githubusercontent.com/shakti-73520/PetsPack/HEAD/index.json`

Whenever you add or update a pet in `shakti-73520/PetsPack` and push to `main`, GitHub Actions automatically builds the preview image, packages `dist/<pet_id>.zip`, computes its SHA-256, and updates `index.json`. Opening **Pet Settings → Pet Store → Refresh** in the app immediately displays your new pet for 1-tap install (or **Update** when you change an existing pet).

---

## 1. Do You Need to Clone `antigem/antigem_pets`?

**No — your `https://github.com/shakti-73520/PetsPack` repository is already a clone of `antigem/antigem_pets`**, so it already contains:

- `tools/frames_to_pack.py` — turns individual PNG frames + `src/build.json` into optimized sprite sheets and `pack.json` (uses Python 3.8+ standard library only; no pip installs required).
- `tools/build.py` — validates every pet pack, generates `preview.png` and `dist/<id>.zip`, writes `index.json`, and updates the `README.md` table.
- `.github/workflows/check.yml` — validates pets on pull requests.
- `.github/workflows/publish.yml` — automatically builds zips, previews, and `index.json` whenever you push changes to `main`.

Just clone **your own** repo locally to work on new pets:

```bash
git clone https://github.com/shakti-73520/PetsPack.git
cd PetsPack
```

---

## 2. One-Time Configuration on `shakti-73520/PetsPack`

### A. Update `REPOSITORY` in `tools/build.py`
Open `tools/build.py` (around line 32) and change:

```python
REPOSITORY = 'SantoshKurmi/antigem_pets'
```

to:

```python
REPOSITORY = 'shakti-73520/PetsPack'
```

This ensures generated `index.json` metadata and "View on GitHub" links point directly to `https://github.com/shakti-73520/PetsPack`.

### B. GitHub Repository Settings (Actions & Permissions)
1. **Visibility:** Keep `shakti-73520/PetsPack` **Public**. The Android app downloads `index.json`, `preview.png`, and `dist/<id>.zip` from `raw.githubusercontent.com` without user login.
2. **Enable GitHub Actions & Write Access:**
   - Open `https://github.com/shakti-73520/PetsPack/settings/actions`
   - Under **Actions permissions**, select **Allow all actions and reusable workflows**.
   - Under **Workflow permissions**, select **Read and write permissions** → click **Save**.
3. **Branch Protection (if enabled on `main`):**
   - Because `.github/workflows/publish.yml` commits `dist/<id>.zip`, `preview.png`, `index.json`, and `README.md` back to `main`, either keep `main` unprotected or allow `github-actions[bot]` to push.
4. **GitHub Secrets Needed:**
   - **NONE.** You do **not** need to add any repository secrets or Personal Access Tokens (PAT). `.github/workflows/publish.yml` uses GitHub's built-in automatic `${{ github.token }}` together with `permissions: contents: write`.

### C. Verify `.github/workflows/publish.yml`
Your repo already has `.github/workflows/publish.yml`. Confirm it looks like this (triggers on any push to `main` touching `pets/**` or `tools/**`, or manually via the **Actions → Publish the pet list → Run workflow** button):

```yaml
name: Publish the pet list

on:
  push:
    branches: [main]
    paths:
      - 'pets/**'
      - 'community/**'
      - 'tools/**'
      - 'README.md'
      - '.github/workflows/publish.yml'
  workflow_dispatch:

permissions:
  contents: write

concurrency:
  group: publish
  cancel-in-progress: false

jobs:
  publish:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
        with:
          fetch-depth: 0
      - name: Set the committer
        run: |
          git config user.name "github-actions[bot]"
          git config user.email "41898282+github-actions[bot]@users.noreply.github.com"
      - name: Build previews and downloads
        run: python3 tools/build.py --zips
      - name: Commit the downloads
        run: |
          git add pets dist
          git diff --cached --quiet || git commit -m "Build pet downloads"
      - name: Build index.json and the README table
        run: python3 tools/build.py --index
      - name: Commit the list
        run: |
          git add index.json README.md
          git diff --cached --quiet || git commit -m "Update the pet list"
          git push
```

*(Note: If you do not plan to host external `community/` listings, you can omit the `community.py` step as shown above so publishing never fails on third-party repos.)*

---

## 3. Exact Pet Folder Layout & Rules

Every pet lives under `pets/<pet_id>/`:

```text
pets/
  <pet_id>/
    store.json              # Store card metadata (required)
    preview.png             # Optional 256x256 store thumbnail (auto-generated from idle frame 0 if omitted)
    src/
      build.json            # Frame-to-pack config used by tools/frames_to_pack.py
      frames/
        idle/00.png ...
        walk/00.png ...
        dance/00.png ...
        eat/00.png ...
        special/00.png ...
        sleeping/00.png ...
        waking/00.png ...
        tapLeft/00.png ...
        tapRight/00.png ...
        tickle/00.png ...
        annoyed/00.png ...
        drag/00.png ...
    pack/                   # Generated by tools/frames_to_pack.py (committed to git)
      pack.json
      idle.png
      walk.png
      ...
```

### Strict Validation Rules (enforced by `tools/build.py --check` and the Android app)
- **`id`**: lowercase letters, digits, hyphens only (`^[a-z0-9]+(-[a-z0-9]+)*$`), matching the folder name `pets/<id>/`.
- **`version`**: valid SemVer (`1.0.0`, `1.1.0`, etc.). Bump this when updating an existing pet so users see **Update** in the app.
- **`license`**: must be one of `CC0-1.0`, `CC-BY-4.0`, `CC-BY-SA-4.0`, `MIT`, `Apache-2.0`, `BSD-2-Clause`, `BSD-3-Clause`.
- **Frames**: every frame PNG for a pet must be the exact same pixel dimensions (e.g., `192x192` with `"scale": 3` for smooth art on a `64x64` canvas, or `64x64` with `"scale": 1` and `"pixel_art": true` for crisp pixel art), RGBA with **transparent background** around the character, feet aligned on a consistent baseline.
- **Limits**: max 64 MB zip, max 4096px sprite sheet side, max 4096 total frames, max 256 animations.
- **Standalone copy**: write fun, personality-filled `lines` and `description` purely about the pet (no AI/coding/agent wording).

### Local Build & Publish Commands

```bash
# 1. Convert your PNG frames + src/build.json into pets/<id>/pack/
python3 tools/frames_to_pack.py pets/<pet_id>

# 2. Validate against the exact rules the Android app uses
python3 tools/build.py --check

# 3. Push to main — GitHub Actions builds dist/<pet_id>.zip, preview.png & index.json automatically
git add pets/<pet_id>
git commit -m "Add <pet_id> pet"
git push origin main
```

After the **Publish the pet list** workflow finishes (about 15–30 seconds), open the app → **Pet Settings → Pet Store → Refresh** and your new pet will appear!

---

## 4. Ready-to-Use AI Agent Prompt (Design, Build & Preview a New Pet)

Copy and paste the prompt below into any AI coding/design agent working inside your `PetsPack` repository. Swap the **Pet Concept** section at the bottom for any pet idea you want!

```markdown
You are designing and building a brand-new, high-craft floating pet pack for my `PetsPack` repository (`https://github.com/shakti-73520/PetsPack`), which feeds the standalone Android floating pet companion app.

### Strict Technical Contract
1. Inspect `tools/frames_to_pack.py`, `tools/build.py`, and an existing pet (such as `pets/capy/`) first so you match the exact schema and visual quality bar.
2. Create the pet under `pets/<pet_id>/` with:
   - `pets/<pet_id>/store.json`
   - `pets/<pet_id>/src/build.json`
   - `pets/<pet_id>/src/frames/<anim_name>/00.png ...` (transparent RGBA PNGs, all identical size: `192x192` px with `"scale": 3`, `"pixel_art": false` for smooth art — or `64x64` px with `"scale": 1`, `"pixel_art": true` for pixel art)
   - A clean, reproducible generator script `pets/<pet_id>/src/generate_frames.py` (using Python + Pillow or cairo/matplotlib/pure PNG drawing) so I can tweak proportions, colors, or timing later.
3. Build a rich set of smooth, expressive animations (facing RIGHT by default, feet consistently grounded near y ≈ 178/192 so the pet never jitters between animations):
   - `idle` (8–12 frames, gentle breathing, blinks, ear/tail twitch, looping)
   - `walk` (8 frames, bouncy walk cycle facing right, looping, bound to `roam`)
   - `dance` (10–12 frames, joyful rhythmic dance, looping)
   - `eat` (10–12 frames, munching its favorite treat with happy finish, `loop: false`)
   - `special` (12 frames, memorable signature trick, `loop: false`)
   - `sleeping` (6–8 frames, curled up breathing peacefully, looping)
   - `waking` (6 frames, big stretch & yawn, `loop: false`)
   - `tapLeft` (6 frames, cute reaction leaning/glancing left, `loop: false`)
   - `tapRight` (6 frames, cute reaction leaning/glancing right, `loop: false`)
   - `tickle` (8 frames, giggly wiggle, `loop: false`)
   - `annoyed` (6 frames, puffed cheeks / grumpy shake, `loop: false`)
   - `drag` (6 frames, dangling paws & surprised eyes while held, looping)
4. Configure `antigem` metadata inside `src/build.json`:
   - `emoji`, `tag`, `about`, `treat`, `special` (`name`, `emoji`, `anim`, `line`)
   - `moves` mapping (`dance`, `eat`, `special`, `wave`, `look`, `yawn`, `love`, `dizzy`, `angry`)
   - Standalone personality speech `lines` (`hello`, `name`, `tap`, `wake`, `dance`, `eat`, `special`, `nap`) — NO AI/coding/agent wording!
   - `motion` (`bob`, `breathe`, `squash`, `tilt`, `spin`, `shadow`, `size`)
   - 3–4 tasteful `looks` color filter presets (`name`, `hue`, `sat`, `bright`)
   - Frame `events` (`sparkles` / `hearts` bursts on key frames of `eat`, `special`, `dance`).
5. Also build a standalone interactive browser **Pet Preview Studio UI** (`pets/<pet_id>/preview_studio.html`) so I can visually inspect the pet before pushing:
   - Canvas rendering the live sprite sheets from `pack/` at 1x, 2x, and 3x zoom over toggleable Light / Dark / Wallpaper phone mock backgrounds (checking transparency, silhouette contrast, and baseline alignment).
   - Interactive animation switcher buttons for every animation, playback speed slider (0.5x–2.0x), mirror toggle, color look preset switcher (live CSS hue-rotate/saturate/brightness preview), hit-box / content-box overlay toggle, and interactive click/drag/double-click test area.
6. Run:
   - `python3 pets/<pet_id>/src/generate_frames.py`
   - `python3 tools/frames_to_pack.py pets/<pet_id>`
   - `python3 tools/build.py --check`
   Fix every single error AND warning until `tools/build.py --check` exits 0 cleanly.

---

### Example Pet Concept to Design & Build

- **Pet ID:** `bamboo`
- **Name:** `Bamboo`
- **Emoji:** `🐼`
- **Style:** Cozy hand-drawn / soft cel-shaded vector-look illustration (`192x192`, `scale: 3`, `pixel_art: false`) with warm dark-espresso outlines (`#2C2220`), creamy fur (`#FFF9F0`), soft charcoal patches (`#332E33`), rosy cheeks (`#FF9AA2`), and a tiny leafy sprout / red bandana around its neck.
- **Personality:** Playful, slightly clumsy chubby baby panda who loves bamboo shoots, tumbles happily, and curls into a round ball to nap.
- **Favorite Treat:** `🎋` (Bamboo shoot)
- **Signature Move (`special`):** **Panda Roll** (`🌀`) — tucks into a round furry ball, rolls forward in a cute somersault with little motion lines, pops back up with dizzy-happy stars, and says `"Tumble roll! 🐼"`.
- **Color Looks:**
  1. `Sakura` (soft pink blush tint)
  2. `Matcha` (warm bamboo-green tint)
  3. `Golden` (red-panda warm amber tint)
- **Author:** `Shakti` (GitHub: `shakti-73520`), **License:** `CC-BY-4.0`.
```

---

## 5. Quick Troubleshooting

| Issue | Fix |
|---|---|
| Pet Store shows `no index.json there` | Ensure `shakti-73520/PetsPack` is **Public**, branch is `main`, and `index.json` exists in the repo root. |
| GitHub Action fails on `git push` | Open repo **Settings → Actions → General → Workflow permissions** and enable **Read and write permissions**. |
| `tools/build.py --check` fails on `id` or `license` | Use lowercase hyphenated `id` (e.g. `bamboo-panda`) and a supported SPDX license (`CC-BY-4.0`, `CC0-1.0`, `MIT`, etc.). |
| Updated pet doesn't show **Update** in app | Bump `"version"` in `pets/<id>/store.json`, re-run `frames_to_pack.py` if frames changed, push to `main`, wait for the publish Action to finish, then tap **Refresh** in the app's Pet Store. |
