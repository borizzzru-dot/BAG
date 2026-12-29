# Context actions on a tall media message (Android)
 
The old anchored-menu policy constrained the panel to the space next to the bubble as soon as there were 155dp available. A photo or video can occupy most of the chat viewport, so the last two actions (Select and Delete) were scrolled out of sight even when there was room elsewhere in the viewport.

The panel now keeps its normal adjacent placement when all actions fit. Otherwise it can overlap the selected bubble, using the whole safe message viewport but never the chat toolbar or composer. A sufficiently wide and short viewport uses two columns, with width requirements scaled for accessibility text size. Rows are at least 48dp high and labels are not truncated. On genuinely constrained screens, Select/Delete come first and the remaining options and reactions scroll. Decorative icons are omitted when they would steal necessary label width; the palette remains the active Material light/dark theme (including its error color for Delete).

References consulted:
- Android Developers, Compose accessibility defaults: https://developer.android.com/develop/ui/compose/accessibility/api-defaults
- Android Developers, Compose layout basics / responsive constraints: https://developer.android.com/develop/ui/compose/layouts/basics
- Android Developers, menus / scrolling when available space is insufficient: https://developer.android.com/develop/ui/compose/components/menu
- Android Developers, scalable content: https://developer.android.com/develop/ui/compose/accessibility/scalable-content

Tests: anchored-menu policy covers tall media, ordinary adjacent anchors, landscape, narrow viewports and larger font scales, including action ordering. The media smoke uses real synthetic local photo/video attachments and checks the two menu actions are available on opening within chat's safe bounds, capturing both screenshots.
