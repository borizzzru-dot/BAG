# BAG Windows 0.8.1: live call interaction and screen sharing

Independent BAG functionality based on a live Discord call interaction audit. No Discord source, trademark assets, account data or conversation content copied.

- Dark call stage remains readable across themes; focus, compact self view, grid, participant visibility, detachable native player, return-to-main placeholder, quick audio/camera selection and full-screen.
- Remote stream menu has separate local mute/volume, opt-in speech ducking (existing WebRTC voice stats only, 350 ms bounded poll with 650 ms hold; unsupported stats do not imply speech), viewer zoom/pan/reset and video-only popout. Local volume settings are not overwritten by ducking.
- Actual decoded video dimensions and measured **playback** FPS, not claimed sender FPS or guaranteed quality. The default fits the frame without crop (including portrait). Viewer zoom is explicit.
- Choose an individual app/window or screen; no selection by default in Workspace. Confirmed source switch stops the prior share then starts the selected source; cancellation leaves it untouched. Game (1080p/60 ceiling, motion), text (1080p/15, detail), and constrained network (720p/15, 850 kbps cap) profiles apply on next capture; no exact required frame rate, no upscaling request. Encrypted WebRTC avoids forced resolution switches because of prior VP8 keyframe regressions. Adaptive bitrate and mic priority remain.
- System loopback may include other apps/notifications even when an individual window is selected. Not per-game audio, no unprotected loopback fallback. Windows 11 requires verified own-app exclusion; Windows 10 requires independently verified separated output endpoints or video only. Existing capture protection is retained; no second media owner or duplicate audio sink.
- Ctrl+Shift+M mic, G grid, F fullscreen, S opens explicit share/source picker; no shortcuts while typing or modal/menu open. No global OS input hooks.
- Group calls retain the prior bounded mesh screen-share implementation (video only). No Discord proprietary server infrastructure, game injection, game overlay, Nitro, or copyrighted assets; no promise of 60 FPS without physical hardware/sender/network support.

Regression tests cover the protocol, portrait/landscape with actual Chromium capture streams, independent local screen mute, zoom/reset, source selection/cancel, native popout, data continuity and Windows setup upgrade; real Windows 10/11 gaming and Bluetooth hardware require user validation.
