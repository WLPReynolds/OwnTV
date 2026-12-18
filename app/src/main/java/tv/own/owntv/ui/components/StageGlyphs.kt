package tv.own.owntv.ui.components

import tv.own.owntv.core.ui.stage.StageGlyph

/**
 * The Stage line icons, as SVG path data on the same 24×24 grid [OwnTVIcon] draws on. The
 * paths live in core ([StageGlyph], shared with the phone); its names are the [OwnTVIcon] entries. The
 * phone-only marks (PLUS, MOON, EYE) have no entry here, so the TV keeps drawing ADD and BEDTIME its own
 * way, and has no use for EYE.
 */
internal val StageGlyphPaths: Map<OwnTVIcon, String> = StageGlyph.entries.mapNotNull { glyph ->
    OwnTVIcon.entries.firstOrNull { it.name == glyph.name }?.let { it to glyph.path }
}.toMap() + mapOf(
    // The fork's satellite dish (the Satellite section, and the badge on a satellite favourite).
    OwnTVIcon.SATELLITE to "M3.5 9.5L14.5 20.5A7.78 7.78 0 0 1 3.5 9.5ZM9 15l3.5-3.5M14 4a6 6 0 0 1 6 6M14 8a2 2 0 0 1 2 2M7 21h5",
)
