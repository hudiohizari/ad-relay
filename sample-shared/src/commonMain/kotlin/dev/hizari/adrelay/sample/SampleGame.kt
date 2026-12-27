package dev.hizari.adrelay.sample

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.hizari.adrelay.Ads

/** The part of the sample that is the same on both phones. */
class SampleGame {
    /** Made by each phone's own part of the app. */
    lateinit var ads: Ads

    val events = mutableStateListOf<String>()

    /** The language of the ad pages; null is the phone's own. */
    var language by mutableStateOf<String?>(null)

    var country by mutableStateOf(Country.Everywhere)
        private set

    /** A real app asks its remote config here, and gets the text of the player's country from it. */
    fun rules() = listOf(GENERAL, country.rules)

    fun track(event: String, details: Map<String, Any>) = events.add(0, "$event ${details.filterKeys { it != "type" }.values.joinToString(" ")}")

    fun visit(country: Country) {
        this.country = country
        ads.rules(rules())
    }
}

/** What remote config would send to a player in each country. */
enum class Country(val title: String, val rules: String) {
    Everywhere("Everywhere", "{}"),
    Russia("Russia", """{ "interstitial": ["yandex", "links"], "rewarded": ["yandex", "links"], "groups": ["apps"] }"""),
    Indonesia("Indonesia", """{ "interstitial": ["links"], "rewarded": ["links"], "groups": ["shop"] }"""),
    AdMobOff("AdMob off", """{ "off": ["admob"] }"""),
}

private const val GENERAL = """{
  "interstitial": ["admob", "links"],
  "rewarded": ["admob", "links"],
  "groups": ["apps", "videos"],
  "cards": {
    "apps": [
      { "id": "maps", "title": "Google Maps", "url": { "android": "https://play.google.com/store/apps/details?id=com.google.android.apps.maps", "ios": "https://apps.apple.com/app/id585027354" } },
      { "id": "kotlin", "title": "Kotlin Playground", "url": "https://play.kotlinlang.org", "kind": "other", "note": "Runs in the browser" }
    ],
    "videos": [
      { "id": "android", "title": "Android Developers", "url": "https://www.youtube.com/@AndroidDevelopers" }
    ],
    "shop": [
      { "id": "phones", "title": { "en": "Phones", "id": "Ponsel" }, "url": "https://shopee.co.id/search?keyword=ponsel" },
      { "id": "games", "title": { "en": "Board games", "id": "Permainan papan" }, "url": "https://shopee.co.id/search?keyword=board%20game" },
      { "id": "books", "title": { "en": "Books", "id": "Buku" }, "url": "https://shopee.co.id/search?keyword=buku" }
    ]
  }
}"""
