# BAG Windows 0.6.3 — multi-window call presentation

## Sources and scope

Before coding, verified 126 distinct primary resources and 19 supplementary MDN pages (145 distinct canonical URLs), recorded in:
- [Electron, Web APIs and Chromium](multiwindow-electron-web-research.md)
- [Windows and macOS native window UX](research/native-window-ux-windows-macos.md)
- [45 primary application sources](desktop-window-ux-primary-ledger.md)
- [Discord findings and acceptance matrix](desktop-window-ux-discord.md)

Read-only audit of the user's [VAV v2.27.0](https://github.com/borizzzru-dot/VAV/tree/9482a47bcc65f4695fad0536db86e3d60ac39920): [main.js](https://github.com/borizzzru-dot/VAV/blob/9482a47bcc65f4695fad0536db86e3d60ac39920/main.js) allows named native windows; [call.js](https://github.com/borizzzru-dot/VAV/blob/9482a47bcc65f4695fad0536db86e3d60ac39920/call.js) maintains show/min/pop/off and reuses muted video tracks; [stage.js](https://github.com/borizzzru-dot/VAV/blob/9482a47bcc65f4695fad0536db86e3d60ac39920/stage.js) provides grid/spotlight, normalized draggable tiles, bar hide and restore; [chat.js](https://github.com/borizzzru-dot/VAV/blob/9482a47bcc65f4695fad0536db86e3d60ac39920/chat.js) moves the actual chat nodes between same-origin documents. VAV's npm test is a placeholder. Its fixed transceiver indices, local audio loopback peer connections, transport messages and more permissive permission policies are not copied.

Discord documented grid/focus, per-stream/member pop-outs, movable compact views and local camera hiding. BAG adapts these mechanics without copying Discord assets or assuming an undocumented Discord protocol. The current app uses the existing BAG encrypted call manager, negotiated role-compatible streams and single audio route. No Android/server changes or protocol changes.

## Design and behavior

- Main renderer remains the account, call, track, encryption, upload, update and audio owner. A named trusted child is only a presentation mirror; it contains one muted video-only MediaStream referencing the existing live track. No additional call/capture/account socket. Chat adopts its single existing live pane and controller; no duplicate history, draft or authorization.
- Camera of each party and remote screen have show / minimize into a chip / hide / native detached window controls. Explicit Return restores a tile without a camera command. OS close also returns, and a lost track/Hangup removes the window. Local self-preview hide does not change the transmitted track. Views reset for each call; only per-role geometry and explicit pin choice persist.
- Main view has default primary/secondary, role-aware swap, optional grid, movable small tiles with normalized in-bounds positions. Drag is not click; native fullscreen via click primary and Escape retains existing Windows normal/maximized restoration, and hides control chrome. All layout changes are local. Existing screen zoom and device controls remain.
- Native detached windows use OS frames, visible title, resize, native close/min/max and default unpinned state. Pin is explicit, not an invisible global hook. Existing auto-floating remote camera upon minimizing BAG is separate and retains its right-click controls; when remote camera already has its own window, it is not duplicated. Geometry is clamped to a current monitor DIP work area including negative coordinates and recalculated after display changes. Window close/restore, hangup, owner crash, tray/quit and security permission checks are main-owned.
- During screen capture the inline camera previews are hidden. Auxiliary windows are allowed only if the existing validated Windows exclusion policy succeeds; otherwise they close/redock, and the app does not promise macOS ScreenCaptureKit or older Windows content protection. Excluded source windows are filtered from the screen chooser. Independent voice/system audio and Win10 distinct-output no-echo safeguards remain unchanged.
- Existing app mini-call bar continues to expose active call and restore; individual camera/screen windows plus detached chat cover the user-requested VAV mechanics. A separate independent whole-call window/controller and macOS installer are outside this patch; native window implementation uses cross-platform APIs where possible, but only Windows is shipped.

## Verification gates

- Unit policy tests: independent role modes, session reset, normalized positions/clamping, negative-monitor coordinates, video-only track reuse.
- Actual Electron two-peer UI: call E2EE, simultaneous camera/screen, grid, drag does not swap, two native video-only windows same RTC/client, pin, close/return, minimize/hide keyboard restore, actual fullscreen with existing native restoration, audio route/RMS and cleanup. Separate actual detached chat smoke exercises same controller, draft, delivery and redock. Windows native fixtures verify actual BrowserWindow geometry, denied non-call/open and nested navigation, singleton, explicit top/unpin, lifecycle, native fullscreen screenshot/hit-test restoration. Existing updater/DPAPI/server/Android compatibility tests retained.
- CI runs Linux real two-peer signaling because production server durability needs Linux fsync; Windows native UI tests independently verify window manager behavior. Neither emulates physical multi-monitor DPI, Windows10 hardware audio capture, Bluetooth headset, actual live screen-recursion exclusion or macOS Spaces. Those require physical systems; do not claim they have been physically verified.
