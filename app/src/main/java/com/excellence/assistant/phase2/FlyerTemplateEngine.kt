package com.excellence.assistant.phase2

/**
 * Phase 2 scaffold — NOT wired into Phase 1.
 * Filling flyer templates with the user's brand text, prices and colors.
 */

data class FlyerTemplate(
    val id: String,
    val name: String,
    val widthPx: Int,
    val heightPx: Int
)

data class FlyerContent(
    val headline: String,
    val body: String,
    val price: String,
    val contact: String
)

object FlyerTemplateEngine {

    // TODO(phase 2): pick a template, render with Canvas/TextView over a base image,
    // export PNG and share. Nothing here runs in Phase 1.

    fun templates(): List<FlyerTemplate> = listOf(
        FlyerTemplate("simple_a5", "Simple A5", 1240, 1754),
        FlyerTemplate("square", "Square social", 1080, 1080)
    )

    fun render(template: FlyerTemplate, content: FlyerContent): Boolean = false
}
