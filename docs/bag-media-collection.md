# BAG media collection refresh

Reviewed these primary asset repositories and licenses:
* [Microsoft Fluent Emoji](https://github.com/microsoft/fluentui-emoji) — MIT, native 3D PNGs.
* [Fluent Emoji Animated](https://github.com/microsoft/fluentui-emoji-animated) — MIT, APNG collection. Not selected to avoid APNG compatibility and LFS weight.
* [Google Animated Noto Emoji](https://googlefonts.github.io/noto-emoji-animation/) — official CC BY 4.0 FAQ and high-quality designed motion; actual GIF assets selected.
* [OpenMoji](https://openmoji.org/about/) — more graphic, flat style, CC BY-SA 4.0. Evaluated but not distributed.

Selected 23 Fluent stickers and 18 animated Noto GIFs, including expressions, gestures, reactions, animals, and celebrations. 
Only locally bundled, bounded files are used; no remote media search, API key, external runtime download or recipient metadata transmission. New assets remain below the existing deferred-download threshold, GIFs are previewed only in visible lazy grid cells and stop after two repetitions. Legacy originals stay in the optional BAG классика category and are recognized in previous favorites and recents.
Asset attribution, source URLs, transformations and blob identities: `app/src/main/assets/bag_media/NOTICE.txt`; MIT license supplied alongside. Noto animation GIF comments also carry credits.
