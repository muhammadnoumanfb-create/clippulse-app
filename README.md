# ClipPulse — AI Viral Short-Form Clip Studio for Android

[![Latest Release](https://img.shields.io/github/v/release/muhammadnoumanfb-create/clippulse-app?label=Download%20APK&color=FF5757&style=for-the-badge)](https://github.com/muhammadnoumanfb-create/clippulse-app/releases/latest)
[![Build](https://img.shields.io/github/actions/workflow/status/muhammadnoumanfb-create/clippulse-app/build.yml?branch=main&style=for-the-badge)](https://github.com/muhammadnoumanfb-create/clippulse-app/actions)
[![Platform](https://img.shields.io/badge/Android-7.0%2B%20(arm64)-0D1117?style=for-the-badge)](https://github.com/muhammadnoumanfb-create/clippulse-app/releases/latest)

**ClipPulse** turns long videos (local uploads or YouTube, TikTok, Reels & web links) into scroll-stopping **9:16 / 4:5 / 1:1 viral shorts** using an **embedded `yt-dlp` + `aria2c` link engine**, **private in-app YouTube Login**, **your own encrypted Gemini API key**, on-device **Active Face Tracking**, **verbatim spoken captions in 12+ languages**, **GPU hardware transcoding**, and **AI Auto-Edit Director**.

<p align="center">
  <img src="screenshots/welcome_studio.png" width="280" alt="ClipPulse v2.1 Android App" />
</p>

---

## Highlights (v2.2)
- **Clean, Friendly UI:** Short, clear tips ("Sign in to YouTube to avoid bot checks.") and polished pill wrapping.
- **5×–10× Faster & Smoother Face Tracking / Reframing:** Keyframe-sync sampling, reused `FaceDetector`/`RGB_565` buffers, bulk `getPixels()` sampling, and detected-speaker-weighted centering keep framing locked on the active speaker smoothly.
- **30–50% Faster Clip Analysis:** Parallel video face-scanning + audio extraction before Gemini hook analysis.
- **Embedded `yt-dlp` + `FFmpeg` + `aria2c` Link Engine (16× Speed):** Downloads real H.264 MP4 + AAC audio up to 720p directly on-device with auto client rotation and backup mirror fallback.
- **In-App YouTube Login (Private `cookies.txt`):** Sign in to YouTube right inside ClipPulse (cookies stay strictly inside app-private storage, never uploaded) to unlock bot-checked or age-restricted videos!
- **Instant Link Preview Card:** Preview video thumbnail, title, author, and duration before starting a clip job.
- **Self-Updating Link Engine (`yt-dlp NIGHTLY`):** One-tap **Update Link Engine** button in Settings + silent 7-day background auto-update.
- **Smart Gemini Multi-Model Auto-Fallback & Cooldown Cache:** Automatically fails over across `gemini-2.5-flash` → `gemini-2.5-flash-lite` → `gemini-2.0-flash` → `gemini-2.0-flash-lite` → `gemini-1.5-flash` → `gemini-2.5-pro` + live `/v1beta/models` discovery, **model cooldown tracking** (skips `429`/`404` models automatically), **empty-candidate retry**, **auto `responseSchema` strip on `400`**, and **universal JSON repair**.
- **In-App App Update Checker & 24h Release Notifier:** Check for new APKs straight from **Settings → Updates & Reliability**, plus silent daily release notifications.
- **Temp Cache Cleaner & Battery Helper:** One-tap cleanup of cached link videos with live MB readout + Background Battery Settings shortcut.
- **Share-to-ClipPulse:** Share links straight from YouTube, TikTok, or any browser into ClipPulse.
- **Bring Your Own Key (Encrypted On-Device):** Personal Gemini API keys are stored strictly in Android Keystore **AES-256-GCM**.

---

## Download Latest APK
**→ [Download ClipPulse v2.1 APK](https://github.com/muhammadnoumanfb-create/clippulse-app/releases/latest)**

Developed & designed by **M Nouman**.
