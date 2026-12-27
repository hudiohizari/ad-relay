package dev.hizari.adrelay

public actual typealias Screen = android.app.Activity

/** The phone turned makes an Activity anew. */
internal actual fun sameScreen(now: Screen, before: Screen): Boolean = now::class == before::class
