# MuleHunter Shield: the user-side app

MuleHunter Shield is an Android app for ordinary bank customers. It warns them early when their own account looks like it is being pulled into a money-mule chain. That can happen by mistake (a "wrong transfer" they are asked to send back), through a "part-time job" that pays them to forward money, or because someone has taken over the account. It reads the bank SMS on the phone and runs fixed, explainable rules on the phone. It can also email the user from `alerts@example.com`.

| Part | Where |
|---|---|
| Android app (Kotlin, Jetpack Compose, Material 3) | `shield-app/` (a standalone Gradle project; open it on its own in Android Studio) |
| Email Worker | `shield-worker/`, deployed at `https://mulehunter-shield.axh-832.workers.dev` |
| Web app and backend | unchanged |

Status:
- **Part 1** (done): detection, alerts, email, demo stories and the emulator demo.
- **Part 2** (done): the "Mule Network Escape Simulator" from the concept brief. It adds the My connections graph, the simulator (scenarios A–E), the recovery checklist, the review tracker, a case file (PDF or text), monitoring after a plan, and "In simple words" explanations from the local fine-tuned Qwen.

## What the app checks

The rules live in `core/Detector.kt` and the SMS parser in `core/SmsParser.kt`. Both are pure Kotlin and unit-tested. Each alert lists the messages it rests on, explains why the pattern matters, and gives steps. An alert is a reason to stop and check, not a finding.

| Alert | When it fires | Severity |
|---|---|---|
| Money in from a stranger, straight back out | Credits ≥ ₹1,000 from unfamiliar senders. Within 6 h, at least 70 % of that money goes to an unfamiliar payee or to an ATM. | High if it went out within 2 h or ≥ 90 % went out, otherwise *Needs a look* |
| Many new senders | 3 or more unfamiliar senders pay in within 24 h | High at 5 or more |
| Asked to send money back | A message (not from a bank) asks for a "mistaken" payment back near an unfamiliar credit. It notes whether the message names a *different* account. | High when a matching credit exists or money already went back |
| Fake credit SMS | A "credited" message that came from a mobile number, not a bank sender ID | High |
| Job offer to move money | "Receive payments and forward, keep commission" wording | High if receive-and-forward follows within 7 days |
| Suspicious message | KYC/OTP/link bait from a non-bank sender | Needs a look |
| Account access | Bank notice of a new-device login, PIN/password change, new payee or contact change that the user hasn't confirmed | High if unfamiliar debits or ATM withdrawals follow within 48 h |
| Card used far from your phone | An ATM or card place named in the SMS is more than 250 km from where the phone was within ±1 h | High |
| Unusual inflow | ≥ ₹25,000 from strangers in 24 h and more than 5× a usual day | Worth knowing |
| Stop-list contact (Part 2) | After a plan is saved, a bank SMS shows money to or from a contact on the plan's stop list | High if you paid them, *Needs a look* if they paid you |

A party counts as **familiar** if any of these is true:
- The user marked them "I know this person".
- It is one of the user's own UPI IDs.
- Their phone number is in the contacts. This includes phone-number UPI IDs such as `98xxxxxx10@ybl`.
- Their name matches a contact.
- They appear in a bank SMS from more than 14 days earlier.

"I know this person" is never offered for a UPI ID or number that a refund request, job offer or phishing message asked the user to pay. Trusting the scammer's collection account would hide the pattern.

Exposure is the sum of open alerts: High = 40, Needs a look = 15, Worth knowing = 5, capped at 100. The level is High if any open alert is high. "I've dealt with this" moves an alert to *Handled*. Its evidence stays.

## Escape simulator and recovery (Part 2)

Five tabs: **Overview · Connections · Recover · Activity · Settings**. They follow the brief's journey:

| Journey step | Where |
|---|---|
| Check exposure | Overview: *Potential network exposure*, the score, and an evidence line (how many alerts rest on bank SMS and how many on message wording only) |
| Understand the path | Connections: the graph centred on you. Each alert also shows **The money path**: its bank transactions in time order |
| Try a scenario | Recover → Simulate. Open it from the Overview, from an alert (*Try what you could do*) or from a contact (*Try stopping them in the simulator*) |
| Compare outcomes | Today vs with these actions (bars), the combined plan step by step, alert by alert, and the assumptions |
| Take action | Recover → Checklist (you do each step yourself), disputes, the case file |
| Monitor | Stop-list alerts and *N new since your plan* on the Overview |

### My connections
- Everyone the messages show, with **You** in the centre.
- **Direct** contacts moved money with you; they come from bank SMS. The line is solid, thicker for larger amounts, with an arrow showing the direction.
- **Linked** contacts were named in a message, or sent one, with no money moved. The line is dashed.
- Colour shows the most serious open alert. Green means you said you know them; a line through the node means they are on your stop list.
- Tap a contact for the amounts, first and last time seen, the alerts behind it, *I know them* and *Try stopping them in the simulator*.
- *I know them* asks for a reason: family or friend, employer/client/business, gig or platform work, shared phone or account, or other. The reason goes into the case file. Saying you know someone also takes them off the stop list.
- As in Part 1, *I know them* is never offered for an account or number that a scam message asked you to pay.

### Simulator: scenarios A–E

The **baseline** ("today") is what you have already recorded: ticked block steps, *secure* ticked, active disputes, and a review request marked sent. The **scenario** is the baseline plus the actions you tick.

| | Action | What it can change in the projection | What it never changes |
|---|---|---|---|
| A | Stop future transfers to flagged contacts | Flagged contacts you could still pay; money paths that could repeat | Past transfers with them; their messages |
| B | Secure account access (customer-reported) | Account-access alerts not secured | The bank's notice; the app can't verify it |
| C | Dispute a transaction | Flagged transactions not raised with the bank | The transaction itself: a dispute is a note stored next to it |
| D | Ask the bank to review | Flagged transactions not raised with the bank | Anything at the bank: only the bank reviews and decides |
| E | Combined plan | Any mix of A–D, also shown one step at a time | |

- **History is identical in every scenario:** flagged transactions and their total, open alerts, and whether a bank decision is recorded.
- **Projected future exposure** comes from the open alerts that are not fully covered. An alert is fully covered when every contact behind it is stopped, and the account is secured if the alert is about access. Disputes and review requests don't lower it: they raise the case with the bank.
- Every change names its action, its reason, the assumption behind it (numbered, listed under the chart) and what stays true. Each alert gets **May reduce**, **Partly covered** or **Remains**, with the reason.
- The simulator never says an account is cleared, safe or risk-free, and never promises an outcome.

### Labels: four kinds of link
- **Historical:** money moved, seen in your bank's SMS ("Seen in bank SMS", solid line).
- **Future interaction risk:** what could still happen. This is the simulator's projection and the stop list.
- **Unverified:** the link comes only from the wording of a message, or from a credit SMS sent by a mobile number (dashed line, "Only from the wording of a message").
- **Official bank status:** only what you record in the review tracker, marked *reported by you*. The app never sets it.

### Checklist, disputes and review
- **Checklist:** secure account access, contact your bank, dispute transactions you don't recognise, keep the evidence, send a review request, one *Block …* step per contact on your plan's stop list, and report to 1930. Each tick is logged with the time and an optional note.
- **Disputes:** pick a reason (didn't make it / tricked / unexpected money / other) and add an optional note. You can withdraw a dispute later; the withdrawal is kept too.
- **Review tracker:** four stages. *Your actions reported* → *Evidence submitted* → *Bank review pending* (with the bank's reference) → *Decision recorded* (no action, more information needed, money reversed, account restricted, other). You record each stage; the app never marks a case resolved.
- **Notes are checked before saving.** Text that looks like a card number (Luhn-valid), an OTP, a PIN, a CVV or a password is refused.

### Case file (scenario D)
- Opened from Checklist or Review as **Share PDF** (A4, through the share sheet) or **Copy text**. The clipboard copy is marked sensitive.
- Reference: `MHS-yyyymmdd-XXXX`.
- Sections: about this file (not an official finding), account, the request, what the app flagged, transactions I dispute (with the UPI reference), links I challenge or have cut, steps I have taken, review status, alerts marked handled, the original SMS quoted exactly, and an **evidence fingerprint**. The fingerprint is a SHA-256 over the transactions and messages in a fixed order: the same records always give the same value.
- Demo data puts a red DEMO DATA banner on the file.

### Audit trail
Kept apart from the evidence (SMS and transactions, which nothing here edits):
- each saved plan;
- each saved comparison, with its inputs, time, engine version (`escape-sim/1`), metrics before and after, and levels;
- the checklist log;
- disputes and withdrawals;
- *I know them* records;
- review events.

"Clear demo data" removes the demo records. "Clear message history" removes all of them.

### Evaluation metrics (brief §8) and their tests
`app/src/test/.../RecoveryTest.kt` (16 tests) runs the real parser and detector over the demo stories:

| Metric | How it is checked |
|---|---|
| Reproducibility | `sameInputsGiveTheSameResult`: every A/B/C/D combination run twice gives identical results |
| Graph integrity | `historyIsTheSameInEveryScenarioAndInputsAreUntouched`: history metrics match in all 16 combinations, and the input records are unchanged; `evidenceFingerprintIsStableAndDetectsChanges` |
| Explanation coverage | `everyChangeIsTraceable`: every change has an action, a reason, a listed assumption and a "still true". Every metric that drops has a matching action |
| Review readiness | `caseFileIsReadyForReview`: case reference, disputed links with the bank reference, action history, review status and quoted SMS; `caseReferenceHasTheDocumentedShape` |
| Safety | `nothingTheSimulatorOrCaseFileWritesClaimsClearance` scans all generated text for "cleared", "safe", "guarantee", "risk-free", "unfrozen", "removed from" and similar; `notesRefuseCardNumbersOtpsPinsAndPasswords` |
| Customer comprehension | Not automated: plain labels, the *In simple words* card, and the demo walkthrough below |

Also tested: what each action can and can't change, the combined plan step by step, stop-list monitoring, the connections graph, and the anonymised explain request.

## In simple words (local Qwen)

An alert can show a short explanation written by the local fine-tuned model (`mulehunter-qwen`, Qwen3-4B, in Ollama on the laptop). Cloud LLMs are never used for this.

App → Shield Worker `POST /v1/explain` → `https://api.example.com/api/v1/shield/explain` (the backend tunnel) → Ollama.

- **Names stay on the phone.** UPI IDs and account names become "Contact A", "Contact B", … before the request leaves the phone, and are put back after. Phone numbers already appear only as "mobile number ending 1234".
- **The backend checks the answer** before returning it:
  - no new numbers (1930 is allowed), no new contacts or links (cybercrime.gov.in and sancharsaathi.gov.in are allowed);
  - no request to share an OTP, PIN or password;
  - no claim that the account is cleared, safe or frozen, or about what the bank is doing;
  - no copying of the alert;
  - the first step must come from the alert's own steps.

  It retries once with the problems listed. If the answer still fails, the app shows nothing from the model.
- **Limits.** The answer is cached per alert text. The Worker allows 6 requests a minute per network and 300 a day overall.
- **When it can't run.** If the laptop backend or Ollama is off, the card says the model isn't running. The alert itself is always complete without it.
- **Needs the new backend code.** Restart `./run-local.sh` after this change so `/api/v1/shield/*` exists. It also needs `MULEHUNTER_SHIELD_TOKEN` in `backend/.env`, the same value as the Worker secret `SHIELD_BACKEND_TOKEN`. That token opens only `/api/v1/shield/*`, not the rest of the API.
- **Test against a local Worker.** Run `wrangler dev` on port 8799 with `BACKEND_URL` and `SHIELD_BACKEND_TOKEN` in `shield-worker/.dev.vars`. Build with `-Pshield.apiUrl=http://127.0.0.1:8799 -Pshield.appKey=<the .dev.vars APP_KEY>`, then run `adb reverse tcp:8799 tcp:8799`. Only debug builds allow plain HTTP, and only to loopback.

## Privacy and safeguards

- **On the phone, encrypted.** Everything is one AES-256-GCM file. Its key is generated inside Android Keystore and never leaves it. `allowBackup=false`, and the data-extraction rules exclude everything.
- **Only what's needed.** Only bank SMS and scam-like messages are kept; other personal SMS are skipped and never stored. For accounts, **only the last 4 digits** are kept: bank SMS show only `XX1234`, so the last 4 is all the app can match. Storing full account numbers would add risk and no detection value.
- **Contacts and location stay on the phone.** Contacts are matched on the device. Location is sampled only when a bank SMS arrives and is compared at city level. Neither is uploaded.
- **Email sends alert text only:** title, summary, evidence lines (digits already masked) and steps. Raw SMS are never sent. The Worker masks again and defangs links, so a scam URL quoted in an alert can't be clicked.
- **What it never does.**
  - It never asks for passwords, PINs, OTPs or card numbers.
  - It can't freeze, unfreeze or clear anything at a bank, and it doesn't alter transaction history.
  - Old SMS found by "Check last 30 days" are listed but don't ring the phone.
- **The LLM never decides.** The rules on the phone raise every alert. The local model only rewrites one for *In simple words*: names are replaced first, and the answer is checked against the alert's facts.
- **What the simulator and recovery tools never do.** They don't remove anyone from a bank's list, clear a flag, freeze or unfreeze an account, reverse a payment, or erase history. Plans, ticks, disputes and review stages are records of what you report, kept apart from the evidence.

## Email Worker (`shield-worker/`)

| Endpoint | Auth | Does |
|---|---|---|
| `GET /v1/health` | none | liveness |
| `POST /v1/register` `{email}` | `X-App-Key` | Emails a 6-digit code and returns an HMAC-signed challenge (valid 15 min) |
| `POST /v1/verify` `{challenge, code}` | `X-App-Key` | Returns a device token bound to that address (valid 1 year) |
| `POST /v1/alert` `{kind, severity, title, summary, facts[], actions[], occurredAt}` | `X-App-Key` + `Bearer` token | Emails the alert to the verified address only |
| `POST /v1/unregister` | `X-App-Key` + `Bearer` token | Revokes the token (also called by "Delete all my data") |
| `POST /v1/explain` `{kind, severity, title, summary, why, facts[], steps[]}` | `X-App-Key` | Forwards an anonymised alert to the backend's local-model route and returns `{summary, first_step}` after the backend's checks. 503 when the laptop is off. |

How it stops the Worker being used to send spam:
- The binding can only send from `alerts@example.com`.
- Mail only ever goes to an address proven with a code.
- Content is a fixed template with length-limited, HTML-escaped fields.
- Code limits: 1 per minute and 5 per day per address, 30 per day per network, 5 wrong tries per code. Codes are single-use.
- Per phone: 8 alert emails per minute and 30 per day. Per network: 30 requests per minute.
- Request bodies are capped at 16 KB.
- Tokens are stateless and HMAC-signed. KV holds only counters, used-code markers and revocations.
- Logs contain no addresses and no content.

The app key is compiled into the APK, so it only filters casual traffic. The real protection is that mail only goes to a verified address, plus the caps.

Configuration:
- `wrangler.jsonc` holds the `send_email` binding, the KV namespace `mulehunter-shield-kv`, four rate limiters (`LIMIT_EXPLAIN`: 6 per minute) and the var `BACKEND_URL`.
- Secrets `SIGNING_KEY`, `APP_KEY` and `SHIELD_BACKEND_TOKEN` are set with `wrangler secret put`. `SHIELD_BACKEND_TOKEN` equals `MULEHUNTER_SHIELD_TOKEN` in `backend/.env`.
- The app reads `apiUrl` and `appKey` from `shield.properties` in the Android project, which is not in source control. Without that file the app still works, with email alerts off.
- Rotating `SIGNING_KEY` makes every phone verify its email again.

Deploy from `web/` (uses the same wrangler login as the web app):
```bash
npx wrangler deploy --cwd ../shield-worker
```

Cost: the Workers Paid plan includes 3,000 emails a month, then $0.35 per 1,000.

## Build and run

Android Studio: open the `shield-app/` folder, pick the **Medium Phone API 37** emulator and press Run. On Windows with the repo in WSL, Gradle is much faster on a Windows copy of the folder (for example `C:\Users\<you>\AndroidStudioProjects\MuleHunterShield`) than over `\\wsl$`. Copy `shield.properties.example` to `shield.properties` first if you want email alerts and explanations.

From WSL (uses Android Studio's JDK):
```bash
cd /mnt/c/Users/<you>/AndroidStudioProjects/MuleHunterShield && JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' WSLENV=JAVA_HOME cmd.exe /c '.\gradlew.bat assembleDebug testDebugUnitTest'
```
To install on a running emulator or a phone with USB debugging:
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk     # from WSL: /mnt/c/Users/<you>/AppData/Local/Android/Sdk/platform-tools/adb.exe
```
25 unit tests:
- `DetectorTest` (9) covers:
  - the parser: bank and fake senders, balance kept separate from the amount, ATM place, card merchant, OTP vs security notices;
  - every demo story raising exactly the alerts it promises;
  - contacts matching through phone-number UPI IDs;
  - exposure levels;
  - the rule that the scammer's account is never offered as "I know".
- `RecoveryTest` (16) covers the simulator, case file, monitoring, connections, note guard and explain request (see *Evaluation metrics* above).

## Demo guide

All names, UPI IDs and numbers in the demo are invented. The stories are the same in both paths below:

| Story | What happens | Alerts you should see |
|---|---|---|
| `mistake` | ₹45,000 from a stranger, a "sent by mistake, return it to refund.help77@ybl" text, then ₹45,000 goes out | Asked to send money back (High) · Money in, straight out (High) |
| `job` | Part-time job offer; 3 strangers pay in ₹36,500; ₹34,900 goes to an "agent" | Job offer to move money (High) · Many new senders · Money in, straight out (High) |
| `fake` | A "credited ₹25,000" SMS from a mobile number, then "send it back to my GPay" | Fake credit SMS (High) · Asked to send money back |
| `takeover` | Bank notice: new-device login, then a ₹20,000 ATM withdrawal in Delhi while the phone is in Mumbai | Account access (High) · Card used far from your phone (High, about 1,150 km) |
| `normal` | Salary, rent and a shop payment | Nothing in the app demo. Over emulator SMS, at most a "worth knowing" note about the new employer (tap *I know*) |
| `later` | Continues `mistake` (don't clear in between): the stranger asks for ₹5,000 more and it is paid to refund.help77@ybl | After a saved plan that stops refund.help77@ybl: *You paid a contact on your stop list* (High), marked **New** |

### A. In-app demo (fastest, no tools)
1. Open the app. Either finish setup, or tap **Explore with demo data** on the first screen.
2. Go to **Settings → Demo** and press ▶ on a story. Messages "arrive" every 2.5 s, notifications ring, and the Overview turns red.
3. Open an alert. You'll see what the app saw, why it matters, numbered steps, *I know this person*, *I've dealt with this*, *Call 1930* and *Report online*.
4. Each story replaces the previous demo data. **Clear demo data** removes it all. Demo items carry a purple *Demo* label everywhere.

### B. Emulator SMS demo (most realistic: the SMS also land in the Messages app)
1. Start the emulator: Android Studio → Device Manager → **Medium Phone API 37** → ▶. Then press **Run** in Android Studio to install the app, if it isn't there.
2. In the app, allow SMS, Contacts, Location and Notifications (Settings → What Shield can read).
3. In Windows PowerShell:
   ```powershell
   cd <the shield-app folder>
   powershell -ExecutionPolicy Bypass -File .\demo\send_demo_sms.ps1 mistake
   ```
   or from WSL: `./demo/send_demo_sms.sh mistake`. The other stories are `job`, `fake`, `takeover` and `normal`; `-Delay 3` makes them faster.
4. Between stories: **Settings → Message history → Clear message history**. The SMS inbox itself isn't touched.

How it works: the emulator can only send SMS from numbers, so **56161 plays the bank**. You can change this in Settings → Demo → Bank sender numbers; on a real phone, bank sender IDs such as `AX-HDFCBK` are recognised automatically. For `takeover`, the script sets the phone's GPS to Mumbai with `adb emu geo fix 72.8777 19.0760` (longitude first). Activity then shows "phone location noted: near Mumbai".

### C. Email alerts
1. Go to **Settings → Email alerts**, enter your email, tap **Send code**, then type the 6-digit code from `alerts@example.com` and tap **Verify**.
2. Tap **Send test email**.
3. Play any story. Each new *High* alert is emailed within about a minute (*Needs a look* too, if you switch that on). If the phone is offline, the app retries.
4. The first emails from a new sender domain can land in spam. Mark them "not spam".

### D. Real phone
Install the APK with USB debugging, allow SMS, and use **Check last 30 days**. Old messages are listed without ringing. New bank SMS are checked as they arrive.

### E. Escape simulator (Part 2), about 5 minutes
1. **Settings → Demo → ▶ Wrong-transfer refund trap.** The Overview turns red: *Potential network exposure: High*, and "Evidence: 2 from your bank's SMS".
2. **Connections.** The money path is drawn rahul.k7731 → You → refund.help77, with the messaging phone linked by a dashed line. Tap refund.help77@ybl: ₹45,000 paid, two alerts.
3. Tap **Try stopping them in the simulator.** Future exposure stays High: the path is only partly covered.
4. Tap **E: combined plan.** Future exposure goes High → Low while History stays High. Show:
   - the bars (contacts 3 → 0, paths 2 → 0, not raised 2 → 0);
   - *History: the same in every scenario*;
   - the step-by-step table;
   - *What changes, and why*, each with its assumption and what stays true;
   - *Alert by alert*.
5. **Save as my plan.** The Checklist opens with 9 steps.
   - Tick *Secure account access*.
   - Tick *Contact your bank*. Type `OTP is 482913` in the note: it is refused. Replace it with a complaint number.
   - Under *Dispute*, dispute the ₹45,000 payment ("I was tricked").
6. **Review → Share PDF.** Show the case reference, the DEMO banner, the dispute with its UPI reference, the steps, the quoted SMS and the fingerprint. Record *I've sent the case file*, *The bank acknowledged it* and a decision.
7. **Settings → Demo → ▶ Later: asked to pay again** (it doesn't clear the first story). The Overview shows *1–2 new since your plan*, and the alert *You paid a contact on your stop list* is marked New.
8. Optional:
   - **In simple words** on any alert (needs the laptop backend and Ollama running).
   - **I know them** on rahul.k7731 with the reason "Gig work": they turn green and leave the stop list.
9. **Clear demo data** removes the stories and every Part 2 record made with them.

Over emulator SMS, use `send_demo_sms.ps1 mistake`, save the plan in the app, then `send_demo_sms.ps1 later`.

### A 3-minute presentation
1. On the first screen, read out the "It will never" list (the safeguards).
2. Run `mistake`. Tap the notification, then open *Asked to send money back*. Show the evidence and steps. Point out that "I know" is offered only for the sender, never for the UPI ID the scammer wants paid.
3. **Try what you could do** → **E: combined plan**: future exposure High → Low, history unchanged. **Save as my plan**.
4. Run `later`: *You paid a contact on your stop list*, marked New.
5. **Recover → Review → Share PDF**: the case file for the bank.
6. If time allows: `takeover` (the card is used 1,150 km from the phone), the alert email in your inbox, and the Activity tab.

## Play Store note
Google Play restricts `READ_SMS` and `RECEIVE_SMS` to default SMS apps and a short list of declared, reviewed uses, such as SMS-based money management. This prototype is meant for sideloading and demos. Before any store release, check Play's current *SMS and Call Log permissions* policy and file the permissions declaration.

## Sources (Cloudflare Email Service)
- Workers API for sending email: https://developers.cloudflare.com/email-service/api/send-emails/workers-api/
- Email Service overview: https://developers.cloudflare.com/email-service/
- Announcement: https://blog.cloudflare.com/email-for-agents/
