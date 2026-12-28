# MuleHunter Shield (Android)

User-side companion to MULEHUNTER AI. It reads the bank SMS on the phone and warns the owner early when their account looks like it is being used to move someone else's money: a "wrong transfer" they are asked to send back, a part-time job that pays them to forward payments, a fake credit SMS, or a taken-over account. Fixed rules run on the phone. Optional email alerts come from `alerts@example.com`.

Part 2 adds the **Mule Network Escape Simulator**:
- a "My connections" graph;
- a simulator comparing today with scenarios A–E (stop flagged contacts, secure access, dispute, bank review, combined), with history never changed;
- a recovery checklist and a review tracker;
- a case file (PDF or text) for the bank;
- stop-list monitoring after a plan;
- optional "In simple words" explanations from the local fine-tuned Qwen (through the Worker and the laptop backend).

Full guide (rules, privacy, Worker API, demo script): [`docs/SHIELD_APP.md`](../docs/SHIELD_APP.md).

## Build
- Android Studio: open this folder and run on **Medium Phone API 37** (or any device with API 26+).
- Command line: `gradlew.bat assembleDebug testDebugUnitTest`.
- `shield.properties` (not in source control; copy `shield.properties.example`) points the app at the email Worker:
  ```
  apiUrl=https://mulehunter-shield.axh-832.workers.dev
  appKey=<the Worker's APP_KEY secret>
  ```
  Without it the app works, with email alerts and explanations off.
- Test against a local `wrangler dev`: `gradlew.bat assembleDebug -Pshield.apiUrl=http://127.0.0.1:8799 -Pshield.appKey=<.dev.vars APP_KEY>`, then `adb reverse tcp:8799 tcp:8799`. Only debug builds allow plain HTTP, and only to loopback (`app/src/debug/`).

## Demo
- In the app: Settings → Demo → ▶ on a story.
- As real SMS on the emulator: `powershell -ExecutionPolicy Bypass -File .\demo\send_demo_sms.ps1 mistake`. Stories: `mistake`, `later`, `job`, `fake`, `takeover`, `normal`. The emulator's bank sender is 56161.
- Between stories: Settings → Message history → Clear message history. Exception: `later` continues `mistake`. Play it after saving a plan in Recover → Simulate.
- Escape simulator walkthrough: section *E* of the demo guide in `docs/SHIELD_APP.md`.

## Layout
```
app/src/main/java/xyz/mulegraph/shield/
  core/     Pure Kotlin, unit-tested:
            Models, SmsParser, Detector (rules), Geo (city table), Fmt, Demo (synthetic stories)
            Part 2: Recovery (records), Links, Simulator, Connections, CaseFile, SafeText (note guard), Plain (anonymised explain request)
  data/     Vault (Keystore AES-GCM file), Store (JSON), Repo (state, detection, alerts, email worker)
  device/   Permissions, contacts index, location probe, notifications, SMS inbox reader
  net/      ShieldApi (Worker client)
  sms/      SmsReceiver (new SMS)
  export/   CasePdf: case file PDF, share and copy
  ui/       Compose screens: onboarding, overview, connections, recover (simulate / checklist / review), alert detail, activity, settings
app/src/debug/ loopback-only cleartext for testing against a local Worker
app/src/test/  DetectorTest (9 tests), RecoveryTest (16 tests)
demo/          send_demo_sms.ps1 / .sh: emulator SMS stories
```
All demo names, UPI IDs and numbers are invented.
