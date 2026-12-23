# PopSub — Floating Subtitle Translator & Auto-Sync (Android)

An Android MVP app that fetches original English subtitles (via OpenSubtitles API or local `.srt`/`.vtt` import), translates them cleanly in batches with local caching, and renders a **floating pop-up subtitle overlay** on top of any video player (YouTube, VLC, MX Player, Netflix, browsers, etc.) without screen-capturing DRM content.

## Features Built
- **Floating Pop-up Overlay (`SubtitleOverlayService`)**
  - Displays translated subtitles directly over other apps (`SYSTEM_ALERT_WINDOW`).
  - Drag anywhere on screen (remembers last position).
  - Tap the subtitle text to hide/show controls.
  - Controls: `Play/Pause`, `-0.5s` / `+0.5s` sync nudge, `DUAL` (original + translated), minimize, and close.
  - RTL-aware rendering for Persian (فارسی) and Arabic (العربية).
- **Auto-Detect Media & Live Sync (`MediaDetectService`)**
  - Uses `NotificationListenerService` + `MediaSessionManager` to detect the currently playing movie/video title, app name, play/pause state, and playback timestamp.
  - One-tap "Search" button when a movie is detected.
- **Subtitle Engine & Caching**
  - `SubtitleParser`: Parses `.srt`/`.vtt` files and strips HTML/ASS formatting tags.
  - `OpenSubtitlesClient`: Searches and downloads English subtitles via OpenSubtitles REST API v1.
  - `SubtitleTranslator`: Fast batched translation into 14 languages with local disk cache (translates each movie+language only once).
  - Built-in **Try Demo Pop-up** mode so you can test the overlay immediately without an API key.

## How to Build the APK

### Option 1: GitHub Actions (No Android Studio Needed)
1. Push `popsub_android/` to a GitHub repository.
2. Go to the **Actions** tab → run **Build PopSub APK** (runs automatically on push to `main`).
3. Download the `PopSub-Debug-APK` artifact and install it on your Android phone.

### Option 2: Android Studio (Local)
1. Open `popsub_android/` in Android Studio.
2. Wait for Gradle Sync (JDK 17, compileSdk 34).
3. Click **Build → Build Bundle(s) / APK(s) → Build APK(s)**.

## OpenSubtitles API Key (Optional for Online Search)
1. Create a free account at `https://www.opensubtitles.com`.
2. Go to your profile → **API Consumers** → create a consumer to get your `Api-Key`.
3. Paste it into the **OpenSubtitles API Key** field inside PopSub.

> Note: Even without an API key, **Import .SRT** and **Try Demo Pop-up** work out of the box.

## Next Steps Toward Google Play Launch
- Move the OpenSubtitles API key + translation endpoint to a Cloudflare Worker backend with shared global cache (zero duplicate translation cost across users).
- Add AI cinema-grade translation option (Gemini/OpenAI) for natural movie dialogue.
- Add tap-a-word dictionary popup for language learners.
- Add Google Play Billing subscription (Free tier vs Pro: Dual Subtitles, Unlimited AI Cinema Translation, Offline packs).
