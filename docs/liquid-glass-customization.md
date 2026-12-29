# Liquid Glass customization

The reference is vivo's public description of OriginOS 7 (three visual texture styles and adjustable depth), not its private implementation. The app keeps BAG's existing optical wallpaper, an inverse rounded-rectangle displacement sampled from that independent raster, and the Realistic / Natural / Soft quality modes. No capture of text, nested rendering feedback or new graphics SDK is introduced.

The visual texture section now stores a glass-only color (preset or `#RRGGBB`), panel dimensions (85–120%), corner-size multiplier (60–150%), transparency, blur radius, lens depth, rim/shine, and enhanced readability. Changing the slider updates the light/dark sample and saves settings on release. Color, appearance and fallback are applied to existing glass chrome, profile cards, other existing glass panels and bubbles. The main flat chat, contact and settings lists do not regain individual tiles. Touch areas never shrink below 48 dp; layout height and spacing change instead of scaling foreground text or overlapping neighboring windows. The same adjusted shape is used for clipping, lens, edge and selected border. Circular controls stay circular. Color selection is isolated from other BAG themes. Reset affects the glass settings only.

Opacity settings have contrast-tested floors; message bubbles remain strongly readable over arbitrary wallpapers. Hardware, memory and power-save fallbacks still disable optical effects. Enhanced readability and Android's high-contrast preference request the same dense frosted material, without forcing a change to the user's saved quality. Blur and refraction controls do not force these effects on unsupported devices.

Primary resources consulted:
- [vivo OriginOS 7](https://www.vivo.com/en/originos), [vivo X500](https://www.vivo.com/en/products/x500/) — visual texture levels and depth.
- [Kyant Backdrop](https://github.com/Kyant0/AndroidLiquidGlass) — configurable blur, optical lens and highlights; BAG retains its own bounded raster renderer.
- [Android accessibility defaults](https://developer.android.com/develop/ui/compose/accessibility/api-defaults) — minimum 48 dp touch target.
- [Compose CornerBasedShape](https://developer.android.com/reference/kotlin/androidx/compose/foundation/shape/CornerBasedShape) — preserved corner semantics and shape geometry.
- [Android UiModeManager](https://developer.android.com/reference/android/app/UiModeManager) and [Android 16 accessibility](https://developer.android.com/about/versions/16/features) — system contrast and outline text preferences.
- [Android RuntimeShader](https://developer.android.com/reference/android/graphics/RuntimeShader) — API 33 graphics considerations; the current compatible raster renderer remains in place.

This is BAG's own implementation, not the proprietary vivo compositor.
