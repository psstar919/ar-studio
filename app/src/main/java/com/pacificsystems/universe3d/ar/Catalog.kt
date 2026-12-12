package com.pacificsystems.universe3d.ar

/** Everything that can be placed. Add new universe content here (GLB in assets/models). */
data class CatalogItem(val id: String, val label: String, val glyph: String, val displayScale: Float, val onWall: Boolean = false)

object Catalog {
    const val VIDEO = "wall-video"

    val jewellery = listOf(
        CatalogItem("ring", "Gold ring", "◎", 4f),
        CatalogItem("silver-ring", "Silver ring", "◎", 4f),
        CatalogItem("rose-band", "Rose band", "○", 4f),
        CatalogItem("pendant", "Pendant", "◇", 4f),
    )
    val universe = listOf(
        CatalogItem("planet", "Planet", "◍", 1f),
        CatalogItem("chrome-sphere", "Chrome orb", "●", 1f),
        CatalogItem("cube", "Neon cube", "■", 1f),
        CatalogItem("pillar", "Pillar", "▮", 1f),
    )
    val screens = listOf(
        CatalogItem(VIDEO, "Wall video", "▶", 1f, onWall = true),
    )

    fun get(id: String): CatalogItem? = (jewellery + universe + screens).firstOrNull { it.id == id }

    var videoUrl = "https://storage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4"
}
