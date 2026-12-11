# Demo video — 60-second shot list (feature/auth)

Record the **real app running** — emulator or a physical phone, not
screenshots or slides. One continuous take is fine; jump cuts between
shots are fine too. Speak or add captions naming each step as you do it.
Before recording: have a test PocketBase account ready (or create one
live in shot 2), and have an OTP ready to receive — manual entry on
camera. Keep the phone's status bar clean (Do Not Disturb on, no
personal notifications visible).

Total: 60 seconds. If a shot runs long, trim the closing (shot 6), never
the signup → OTP → home spine.

## Shot 1 — 0:00–0:05 — Login screen, enter sign-up

| | |
|---|---|
| **Show** | Login screen, as a signed-out user sees it. |
| **Tap** | "Sign up" (or "Create account") link. |
| **Proves** | The new flow is reachable from login; the pre-existing login screen is intact. |
| **Say / caption** | "MyTuition — new Authentication & Session System." |

## Shot 2 — 0:05–0:15 — Fill the sign-up form

| | |
|---|---|
| **Show** | Sign-up form: name, email, password, confirm password, phone, role. |
| **Tap / type** | Type a name and email; type a weak password first — show the strength meter move from Weak → Strong as you complete it (`Abcdef1!`-style). Fill the rest, tap **Create account**. |
| **Proves** | Live validation + password-strength meter; client-side validation runs before any network call. |
| **Say / caption** | "Live password strength, and the form validates before it ever talks to the server." |
| **Tip** | Use a fresh test email (e.g. `demo+<date>@example.com`) so the account doesn't already exist. If the "already exists" error appears, that's also a valid demo of the friendly error — but re-record with a fresh email. |

## Shot 3 — 0:15–0:25 — OTP screen, verify, land on Home

| | |
|---|---|
| **Show** | OTP screen with the 6 boxes and the 60-second resend countdown. |
| **Tap / type** | Type the 6-digit code **manually on camera** (do not rely on SMS auto-read for the recording — auto-read is a bonus, manual entry is the guaranteed path). The screen auto-submits at the 6th digit. |
| **Proves** | OTP verify end-to-end: `request-otp` → `auth-with-otp` → session saved only after verification → Home. |
| **Say / caption** | "Six-digit code, verified against PocketBase — and we're in." |
| **If the SMS is slow** | Wait for it on camera for at most ~5 seconds; if it hasn't arrived, cut to the code already typed. Don't fake the code — it must be the real one from the real SMS. |

## Shot 4 — 0:25–0:35 — Biometric lock / unlock

| | |
|---|---|
| **Show** | Sessions & security screen (or the lock screen, if the app shows it on relaunch). Toggle biometric unlock ON. Lock the app (background it / tap lock), then reopen it. |
| **Tap** | Authenticate with fingerprint / face on the system prompt. |
| **Proves** | Biometric opt-in persists, and the system prompt gates re-entry. |
| **Say / caption** | "Biometric unlock — fingerprint or face, using Android's own prompt, no extra library." |
| **If the emulator has no biometric enrolled** | Enroll a fingerprint in the emulator settings first (Extended controls → Fingerprint). If that's not possible, show the toggle + the "not available" state and say so — don't pretend a prompt appeared. |

## Shot 5 — 0:35–0:50 — Sessions & security: revoke + logout everywhere

| | |
|---|---|
| **Show** | Sessions & security screen: the remembered-devices list. |
| **Tap** | 1. Revoke one non-current device — show it disappear from the list. 2. Tap **Log out everywhere** — show the confirmation dialog, confirm, land back on the Login screen. |
| **Proves** | Local session management works: per-device revoke, biometric toggle, logout-everywhere clears the session and records the revocation marker. |
| **Say / caption** | "Devices I remember, revoke one, and log out everywhere." |
| **Honesty note (say it or caption it)** | "Logout-everywhere clears this device and marks the moment — PocketBase tokens themselves stay valid until they expire; true server revocation needs a backend hook." (One sentence. Reviewers respect it; hiding it backfires.) |

## Shot 6 — 0:50–0:60 — Closing

| | |
|---|---|
| **Show** | The module README on screen (or the app's Home screen with the signed-in account). |
| **Say / caption** | "Signup, OTP, password reset, biometric unlock, token refresh, and session management — 136 project unit tests, backed by PocketBase." |
| **Proves** | Nothing new — it closes the loop and names the scope honestly. |

## Checklist before you hit record

- [ ] App built from branch `feat/authentication-session-system`, debug build.
- [ ] PocketBase backend reachable (default `https://api.techtomorrow.in/api/` or local `http://10.0.2.2:8090`).
- [ ] Test email that doesn't already have an account.
- [ ] Phone/emulator can receive the OTP SMS (or the PocketBase SMTP is configured so the code is actually sent).
- [ ] Biometric enrolled on the recording device, or shot 4 adjusted as noted.
- [ ] Do Not Disturb on; no personal data visible on screen.
- [ ] 60 seconds or under; real app, real network, no mocked screens.
