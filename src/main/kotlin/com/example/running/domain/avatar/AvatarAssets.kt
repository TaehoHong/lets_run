package com.example.running.domain.avatar

import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

/** Compare asset generations, never app version strings. Internal jobs see the full catalog. */
object AvatarAssets {
    const val DEFAULT_SHOE = "New_Shoe_02"
    private val themes = listOf("solar", "aurora", "rally", "morning")
    private val storeKeys = setOf(
        "strawberry-hair", "strawberry-top", "strawberry-bottom", "strawberry-shoes",
        "mooncat-hair", "mooncat-top", "mooncat-bottom", "mooncat-shoes",
        "golden-top", "golden-bottom", "golden-shoes",
        "morning-track", "snow-hills", "spring-bank", "berry-mail", "moon-ripples"
    )
    private val splitOnly = storeKeys + setOf("New_Hair_15", "New_Cloth_04") +
        (1..12).map { "New_Shoe_" + it.toString().padStart(2, '0') } + themes.map { "$it-shoes" }
    private val allNew = splitOnly + themes.flatMap { listOf("$it-hair", "$it-top", "$it-bottom") }

    val hiddenKeys: Set<String>
        get() {
            val context = RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes ?: return emptySet()
            return when (context.request.getHeader("X-Avatar-Assets")) {
                "sprout-12-store" -> emptySet()
                "sprout-11-shoes" -> storeKeys
                "sprout-11" -> splitOnly
                else -> allNew
            }
        }

    val legacy: Boolean get() = hiddenKeys.isNotEmpty()

    fun hidden(name: String) = name in hiddenKeys
}
