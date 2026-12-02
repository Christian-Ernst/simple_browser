# Nordlys

A fast, private Android browser for the Galaxy Tab S9 Ultra, built on Android System WebView (Chromium).

**Security**
- HTTPS-first: plain `http://` sites are upgraded to HTTPS; if a site has no secure version you get a warning page before it opens
- Padlock / "Not secure" indicator, site info sheet with certificate details
- Certificate errors are never bypassed
- Links that open other apps are sanitised (no targeting of specific app components) and need confirmation unless you tapped them
- Downloads ask first, with an extra warning for APK files
- Google Safe Browsing on, third-party cookies blocked by default, no file/content/location access for websites
- Pop-ups only open when you tapped something

**Features**
- Tabs with a thumbnail tab switcher; open tabs are restored
- Start page with clock, search, your bookmarks and recently visited sites
- Address bar suggestions from bookmarks and history
- Ad and tracker blocker, can be turned off per site
- Images button: every image on the page in a swipeable gallery with Save, Share and Save all
- Bookmarks and history with search, find in page, desktop or mobile site per tab, choice of search engine
- Tab strip on wide screens, compact toolbar in split screen
- Developer tools: Inspect element and Page log (JS errors, network errors, blocked requests), bundled jQuery fallback for CDN failures
- Keyboard shortcuts: Ctrl+T/W/L/F/R/D, Ctrl+Tab, Alt+Left/Right, F5

## Build

`gradle :app:assembleDebug`, or GitHub Actions on every push to `main`.
