# ClipPulse — AI Viral Short-Form Clip Studio for Android

[![Latest Release](https://img.shields.io/github/v/release/muhammadnoumanfb-create/clippulse-app?label=Download%20APK&color=FF5757&style=for-the-badge)](https://github.com/muhammadnoumanfb-create/clippulse-app/releases/latest)
[![Build](https://img.shields.io/github/actions/workflow/status/muhammadnoumanfb-create/clippulse-app/build.yml?branch=main&style=for-the-badge)](https://github.com/muhammadnoumanfb-create/clippulse-app/actions)
[![Platform](https://img.shields.io/badge/Android-7.0%2B-0D1117?style=for-the-badge)](https://github.com/muhammadnoumanfb-create/clippulse-app/releases/latest)

**ClipPulse** turns long videos (local uploads or YouTube, TikTok, Reels & web links) into scroll-stopping **9:16 / 4:5 / 1:1 viral shorts** using **your own encrypted Gemini API key**, on-device **Active Face Tracking**, **verbatim spoken captions in 12+ languages**, **GPU hardware transcoding**, and **AI Auto-Edit Director**.

---

## Highlights (v2.0)
- **Smart Gemini Multi-Model Auto-Fallback & Cooldown Cache:** Automatically fails over across `gemini-2.5-flash` → `gemini-2.5-flash-lite` → `gemini-2.0-flash` → `gemini-2.0-flash-lite` → `gemini-1.5-flash` → `gemini-2.5-pro` + live `/v1beta/models` discovery, **model cooldown tracking** (skips `429`/`404` models automatically!), **empty-candidate retry**, **auto `responseSchema` strip on `400`**, and **universal JSON repair** across every AI feature!
- **4× Faster Video Mirror Failover:** Tight `5s/7s` probe timeouts for Invidious & Piped mirrors so dead hosts never stall your job.
- **In-App Update Checker & 24h Release Notifier:** Check for updates straight from **Settings → Updates & Reliability**, plus silent daily release notifications.
- **Background Battery Settings Helper:** One-tap access so long video renders never pause.
- **Share-to-ClipPulse:** Share video links straight from YouTube, TikTok, or any browser into ClipPulse.
- **Bring Your Own Key (Encrypted On-Device):** Personal Gemini API keys are stored strictly in Android Keystore **AES-256-GCM** — never hardcoded, never uploaded.
- **Full Creator Suite:** Active face-tracking crop, CapCut-style animated captions, multi-language translation, AI SEO post kits, AI Auto-Edit Director, foreground background rendering service, and Firebase cloud history sync.

---

## Download Latest APK
**→ [Download ClipPulse v2.0 APK](https://github.com/muhammadnoumanfb-create/clippulse-app/releases/latest)**

Developed & designed by **M Nouman**.
