# AutoIVRTel Android

🇨🇳 [中文](README.md) · 🇺🇸 [English](README.en.md)

The Android side of AutoIVRTel — a voice task intake plus an in-call copilot: it first listens to what you want to get done, asks for the missing details, then dials the support number, listens to the IVR menu, tells you which key to press, and notifies you when a human answers or the result is ready.

This is the Android client of [AutoIVRTel](https://github.com/ningbojian/AutoIVRTel). Intent understanding and decision logic (rules / LLM) run in the Python bridge on your computer; the phone handles speech input/output, dialing, speakerphone, speech recognition and prompts.

## What V0 does

- **Voice assistant intake**: say or type a natural-language goal (e.g. "查话费", "帮我查一下", "取消套餐") and the bridge recognizes the intent; when details are missing it speaks a follow-up question via TTS and shows numbered option buttons, and high-risk actions require an explicit confirmation. While a request is in flight the UI shows "正在理解…" and ignores duplicate submits, asks you to fill in the bridge address if it is empty, and shows the failure reason if the request fails; once `ready`, the goal is filled into the call goal field automatically
- Dials out with your own SIM and number, and turns on the speakerphone automatically
- Listens to the IVR announcements continuously via system speech recognition and sends the text to the bridge
- Shows the suggested action in the UI and the notification bar (e.g. "请按 1", "请说：查话费")
- Supports ordered multi-goals, e.g. `查话费 → 转人工`
- After a human answers, tap "已接通人工" and the bridge closes the transfer goal and notifies you
- Ships 4 built-in mock call scenarios so you can test UI, notifications and bridge decisions on a real device without dialing or using the microphone; also includes a "voice simulation" mode (system TTS playback → microphone pickup → system speech recognition → bridge) for testing the real voice path and its latency
- You can stop listening at any time; if recognition is inaccurate, type the announcement text manually
- Leaving the screen cleans up automatically: speech recognition stops, TTS is shut down and any running mock call is ended, so the microphone and synthesizer are not held

## What V0 does not do

- **It never presses keys automatically**: after seeing a prompt you press the key yourself in the system dialer. Automatic DTMF will come in V1 via an accessibility service
- No recording, no upload of recordings
- Does not handle passwords, verification codes or ID numbers; on identity verification it asks you to take over immediately
- No iOS support (the OS does not expose call audio or cross-app call control)

## How it works

```
Phone (AutoIVRTel)                       Computer (Python bridge)
┌─────────────────────────┐   HTTP      ┌──────────────────────────┐
│ Voice assistant:        │ ──────────▶ │ /intake intent + slots   │
│ talk / options / confirm│ ◀────────── │ reply + options + goals  │
│ TTS + system ASR        │ ──────────▶ │ /calls create session    │
│ Dial + speakerphone     │             │ rules / LLM menu choice  │
│ System ASR ◀── mic      │             │ action + progress + sum. │
│ UI / notification hints │ ◀────────── │ multi-goal state machine │
│ Manual key press        │             │                          │
└─────────────────────────┘             └──────────────────────────┘
```

A typical call:

```
Speak/type goal → assistant asks/confirms → call goal generated
    → enter number → dial → speakerphone → recognize IVR → bridge decides
    → hint "请按 1" → you press → …… → result / human answers → notification
```

## Requirements

- Android 11 (API 30) or newer, on a phone with a SIM card
- Computer and phone on the same Wi-Fi
- The bridge from the main repo running on your computer:

```bash
cd AutoIVRTel
# set ZHIPU_API_KEY in .env (or in the system environment)
python -m agent.bridge --host 0.0.0.0 --port 8765 --policy llm
```

`--policy llm` calls the Zhipu model to understand menus; without a key you can start with `--policy rule`, but the V0 app only sends recognized text and the rule policy covers free text poorly, so LLM is recommended.

## Quick start

1. Build the APK:

```bash
# requires JDK 17 and Android SDK (platform 35, build-tools 34+)
./gradlew :app:assembleDebug
```

The artifact is at `app/build/outputs/apk/debug/app-debug.apk`.

2. Install on the phone:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

3. Fill in the app:
   - **Voice assistant**: tap "点我说话" (microphone permission required) or type, e.g. "查话费", "帮我查一下", "查流量"; the app speaks the reply via TTS and shows numbered options. Once a goal is recognized it is filled into the call goal below.
   - The number to call (e.g. `10086`)
   - Call goals (the voice assistant fills them in automatically; you can also type them separated by `→` or newlines, with the human transfer last)
   - Bridge address (your computer's LAN IP, e.g. `http://192.168.1.100:8765`)

4. Grant phone, microphone and notification permissions and tap "开始通话". The app dials and turns on the speakerphone.

5. Go back to the app to see the recognition log and the current suggestion; if recognition is off, type the IVR announcement in "手动输入 IVR 播报" and send it.

### Don't want to call: use mock calls first

Fill in the bridge address (your computer's LAN IP) on the settings screen, then tap a scenario under "模拟通话（不拨号）":

- **Carrier: check balance → human**: tap 1 for the balance, then 0 for a human; the mock ends once the agent connects
- **Carrier: check balance → check data**: two consecutive query goals
- **Bank: check bill → human**: bill announcement followed by queueing for a human
- **Identity check: should stop immediately**: the app stops right away and asks you to take over when an ID number is requested

Mock calls really call the bridge and update the UI and notification bar; tapping the on-screen mock keys is the same as pressing keys in the real call UI. Mock mode never dials and never uses the microphone. Leaving the screen ends the current mock call automatically.

**Voice simulation (TTS playback + microphone recognition)**: the "语音模拟" scenarios at the bottom of the same screen speak the menu with system TTS, pick it up with the phone microphone, run system speech recognition, and send the **recognized text** to the bridge, showing the last "playback / recognition / decision / end-to-end" timings. It does not dial and needs microphone permission; turn the media volume up and keep the environment quiet. If recognition fails (4.5 s timeout) it falls back to the spoken text and marks that in the log. Use it to validate the V0 voice path and latency on a real device without actually calling a carrier.

> Your computer firewall must allow port 8765, otherwise the phone cannot reach the bridge. When the bridge binds to `0.0.0.0` it is reachable on the same LAN, so use it only on trusted networks.

The bridge parses common Chinese menus (e.g. "话费查询请按1") and query results (e.g. "余额为 58.30 元") out of the recognized text, and falls back to the LLM when it cannot parse them. A human pickup still has to be confirmed by tapping "已接通人工".

## Known limitations (V0)

- The voice assistant talks to the `/intake` endpoint of the Python bridge, so update and restart the bridge first; it is currently rule-based and only covers a few fixed query types (balance/data/plan/bill), human transfer and high-risk actions (sign-up/cancel/change/complaint, etc.), so complex phrasing may not be recognized
- High-risk actions (e.g. cancelling a plan) only complete the business object and ask for explicit confirmation; after confirming, the goal becomes a human transfer that you and the agent finish together — the AI never executes it on its own
- The voice assistant is turn-based: while a request is in flight no new input is accepted, so wait for the reply before following up
- Voice input and playback rely on system speech recognition / TTS; some devices may lack a Chinese TTS voice or the recognition service may be unavailable — you can also use the text field below or tap the numbered options
- The system speech recognition service may send audio to the system/vendor cloud; this is not on-device offline recognition, so wait for the sherpa-onnx on-device recognition in V1 if privacy matters
- On some devices speech recognition cannot hold the microphone during a call, or speakerphone echo interferes with recognition; real-device testing is needed
- Only the IVR announcement text is sent today, never call audio; the bridge only makes text decisions
- Text mock only uses built-in text to verify UI, notifications and the bridge flow; the voice simulation does go TTS → microphone → system speech recognition, but it is still speaker pickup, so real call audio quality, echo and OS restrictions still need a real phone call to validate
- Voice simulation depends on system TTS and system speech recognition; some devices may have no Chinese TTS voice or the recognition service may be unavailable
- Human pickup is confirmed by you, never auto-detected; notification hints are suggestions and do not press keys for you
- After the call connects the app goes to the background and the recording permission is kept alive by a foreground service; some vendors restrict background behavior

## V1 roadmap

- sherpa-onnx on-device ASR + system TTS, removing the dependency on system recognition services
- Accessibility service to send DTMF automatically
- Call state monitoring, SIM selection, result notifications and history
- Stronger privacy and compliance controls (local-first processing, encrypted recordings)

## Safety boundaries

- Only for calls you place yourself, with your own number and device
- No bulk dialing, no impersonation, no pretending to be someone else
- No collection or transmission of passwords, verification codes, ID numbers or similar sensitive data
- On identity verification, stop automatic operation immediately and hand over to you
- Follow the Personal Information Protection Law and telecom regulations; disclose it when an AI answers on your behalf

## License

Apache License 2.0, see [LICENSE](LICENSE) and [NOTICE](NOTICE).