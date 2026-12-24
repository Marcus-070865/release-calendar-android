# ScreenPulse — Project & Maintenance Notes

## Key Links
* **GitHub Repository:** https://github.com/Marcus-070865/release-calendar-android
* **Public Latest Release:** https://github.com/Marcus-070865/release-calendar-android/releases/latest
* **Direct 1-Tap APK Download:** https://github.com/Marcus-070865/release-calendar-android/releases/latest/download/app-release.apk
* **Buy Me a Coffee (Stripe Connected):** https://www.buymeacoffee.com/Marcus650807

## GitHub Secrets Configured
* `TMDB_API_KEY` — TMDB v3 API key
* `SIGNING_KEY` — Base64-encoded permanent PKCS12 keystore (`~/screenpulse-permanent.jks`)
* `KEY_ALIAS` — `release`
* `KEY_PASSWORD` — `screenpulse123`

## Branch Workflow
* **`dev` branch:** Pushes build a private test APK (`screenpulse-dev-test-apk`) under GitHub Actions without changing the public release.
* **`main` branch:** Merging `dev` into `main` and pushing publishes the updated signed APK to GitHub Releases.

### Publish `dev` to `main` Commands
```bash
git checkout main
git merge dev
git push
git checkout dev
```
