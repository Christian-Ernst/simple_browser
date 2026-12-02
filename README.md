# Simple Browser

Minimal Android browser (WebView) for the Galaxy Tab S9 Ultra.

- Address bar (URL or DuckDuckGo search), back / forward / reload
- **Images** button: pulls every image on the current page (incl. lazy-loaded, srcset, linked full-size files, CSS backgrounds) into a grid; tap one for a full-screen, swipeable, pinch-zoomable view
- **Mobile / Desktop** toggle for the site's layout
- Fullscreen video, external links (mailto, intent://) handed to the system

## Build

GitHub Actions builds the APK on every push to `main`.
Actions tab → latest "Build APK" run → download the `SimpleBrowser-apk` artifact → unzip → install `app-debug.apk`.
