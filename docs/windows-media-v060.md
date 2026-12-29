# Windows 0.6.0: chat media implementation notes

This work ports the Android media workflow into the existing Electron renderer rather than replacing the desktop application.

## Design and safety

- Full-window black gallery, explicit OS fullscreen, next/previous local chat media, photo pan/zoom, video play/pause/seek/mute, sender/date/caption/counter. Neighbor browsing never downloads remote files automatically.
- Chosen files (picker, clipboard, drag/drop) first enter a local review. Captions and original/HD choice remain editable until explicit send. JPEG compression follows EXIF orientation and caps the longest side at 1280 px; animated GIF/WebP originals are not flattened. Photos larger than 5 MiB use the compatible file attachment kind. Unsupported formats offer an explicit original-file path, not a fake decoder.
- Webcam still capture requests camera only. Circle capture requests microphone at the actual recording action, captures a 360px square canvas, and applies the chosen mirror once to that canvas, so preview and encoded capture match. The recording is bounded to 60 seconds/5 MiB; lock, release, cancel, call interruption and hidden-window cleanup are explicit. MP4 is preferred only if supported; WebM is the fallback. Native codecs and container seek metadata may differ by OS; incompatible video is reported, not silently transcoded.
- Attachments cross the encrypted client transport through Blob staging. Deferred files need explicit download. Object URLs are revoked on close/replaced message/chat navigation. Media playback never changes Windows system audio or call tracks. Limited muted hover preview is local-only.
- External opening is a separate IPC with sender-frame validation, bounded passive-container signature checks and a native Save dialog. Only the user-selected destination with a matching passive extension is opened; no automatic plaintext temp export, arbitrary-path open, SVG/HTML or executable launch.

## Primary technical sources checked

- [Electron security recommendations](https://www.electronjs.org/docs/latest/tutorial/security/) and [context isolation](https://www.electronjs.org/docs/latest/tutorial/context-isolation/): narrow preload IPC and verify privileged requests.
- [Electron native dialog API](https://www.electronjs.org/docs/latest/api/dialog) and [shell API](https://www.electronjs.org/docs/latest/api/shell): user chooses save path; opening is explicit and errors are handled.
- [MDN HTMLMediaElement](https://developer.mozilla.org/en-US/docs/Web/API/HTMLMediaElement), [currentTime](https://developer.mozilla.org/en-US/docs/Web/API/HTMLMediaElement/currentTime), [duration](https://developer.mozilla.org/en-US/docs/Web/API/HTMLMediaElement/duration), [canPlayType](https://developer.mozilla.org/en-US/docs/Web/API/HTMLMediaElement/canPlayType), [Fullscreen API](https://developer.mozilla.org/en-US/docs/Web/API/Fullscreen_API): player state and capability handling.
- [MDN File API](https://developer.mozilla.org/en-US/docs/Web/API/File_API), [blob URL lifecycle](https://developer.mozilla.org/en-US/docs/Web/URI/Reference/Schemes/blob), [createImageBitmap](https://developer.mozilla.org/en-US/docs/Web/API/Window/createImageBitmap): local Blob previews, EXIF orientation, URL disposal.
- [MDN getUserMedia](https://developer.mozilla.org/en-US/docs/Web/API/MediaDevices/getUserMedia), [MediaStreamTrack.stop](https://developer.mozilla.org/en-US/docs/Web/API/MediaStreamTrack/stop): request only needed device capabilities and release on completion/cancel.
- [MDN canvas captureStream](https://developer.mozilla.org/en-US/docs/Web/API/HTMLCanvasElement/captureStream), [MediaRecorder](https://developer.mozilla.org/en-US/docs/Web/API/MediaRecorder), [isTypeSupported](https://developer.mozilla.org/en-US/docs/Web/API/MediaRecorder/isTypeSupported_static): recorded square preview and codec negotiation.

## Verification

The media-policy unit tests cover passive signatures, mislabeled active content, export extension safety, local-only gallery choice, square crop and codec capability selection. The Electron integration test uses an isolated loopback server and two synthetic accounts, PNG canvas fixtures and a 20-second VP8 WebM video, and fake camera/microphone devices. It checks cancel, HD versus compressed transfer, explicit verified download if needed, video duration/progress/pause/seek, local gallery navigation, camera capture/cancel, and locked circle capture/cancel/send. Physical Windows codecs, native file-association choices, and physical camera behavior still require hardware verification.

No user recordings, existing private messages or production server are used in tests.
