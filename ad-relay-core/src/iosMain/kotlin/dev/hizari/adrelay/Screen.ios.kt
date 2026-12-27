package dev.hizari.adrelay

public actual typealias Screen = platform.UIKit.UIViewController

internal actual fun sameScreen(now: Screen, before: Screen): Boolean = now == before
