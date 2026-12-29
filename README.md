# ad-relay

Full-screen ads for Kotlin games, steered by country from your remote config.

Your game says **when** an ad shows. A small JSON text says **who** fills it: AdMob, Yandex Ads, your own link cards, or a network you add. If the
first one has no ad, the next one is asked. When a network limits your account or does not serve a country, you change the text, not the app.

![Four pages of link cards: after a round, for a reward, the same in Indonesian, and in the colours of another game](docs/pages.png)

- **One call per ad.** Waiting, falling back, keeping late ads and coming back to the game are taken care of.
- **Link cards.** Pages of your own links (other games, shops, videos) as an interstitial or for a reward, drawn from scratch in Compose.
- **Every look, text and time is an option**, in code and in remote config.
- **14 languages** are built in, and every text can be changed or added to.
- **No Firebase inside.** You hand the texts in, from whatever remote config you use.

## Works with

| | |
|---|---|
| Version | 0.2.1 |
| Android | 7.0 and up |
| iOS | 15.3 and up, tested on the simulator |
| Ad types | Interstitial and rewarded |

## Install

Your app needs Kotlin 2.4, Android Gradle plugin 9.1 or newer and `compileSdk = 37`.

The library is not on Maven Central yet. Clone this repository and build it once on your machine, with `ANDROID_HOME` set to your Android SDK:

```bash
./gradlew publishToMavenLocal
```

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google() // for AdMob: if yours is filtered, add includeGroup("org.chromium.net")
        mavenCentral()
        mavenLocal { content { includeGroup("dev.hizari") } }
        maven("https://ads.maven.yandex.net/") // only for Yandex
    }
}

// build.gradle.kts
dependencies {
    implementation("dev.hizari:ad-relay-core:0.2.1")   // rules and link cards
    implementation("dev.hizari:ad-relay-admob:0.2.1")  // Android only, if you want AdMob
    implementation("dev.hizari:ad-relay-yandex:0.2.1") // Android only, if you want Yandex Ads
}
```

In a multiplatform project the core goes into `commonMain` and the networks into `androidMain`. Keep all of them at the same version. For iOS, see
[On iPhone](#on-iphone).

`ad-relay-admob` uses Google's Next-Gen SDK, which cannot be in one app with the classic `play-services-ads`: remove that line. Google's
consent form also looks for your AdMob app id in the manifest:

```xml
<meta-data
    android:name="com.google.android.gms.ads.APPLICATION_ID"
    android:value="ca-app-pub-0000000000000000~0000000000" />
```

Set `android:forceDarkAllowed` to `false` in the theme of your Activity. Otherwise phones with a forced dark mode, such as Xiaomi's, repaint
text in the game and on the link cards, and the "Ad" label can become unreadable:

```xml
<style name="MyGame" parent="@android:style/Theme.Material.Light.NoActionBar">
    <item name="android:forceDarkAllowed" tools:targetApi="29">false</item>
</style>
```

## Set up

Once, in `Application.onCreate`. The library has to see your first Activity open.

```kotlin
class MyGame : Application() {
    lateinit var ads: Ads

    override fun onCreate() {
        super.onCreate()
        ads = Ads(
            app = this,
            sources = listOf(
                AdMob(appId = "ca-app-pub-...~...", interstitial = "ca-app-pub-.../...", rewarded = "ca-app-pub-.../..."),
                Yandex(interstitial = "R-M-...", rewarded = "R-M-..."),
            ),
            defaults = """{ "interstitial": ["admob", "links"], "rewarded": ["admob", "links"] }""",
            rules = ::fetchRules,
            track = { event, details -> /* your analytics */ },
        )
    }
}
```

`rules` is where your remote config comes in. With Firebase and `kotlinx-coroutines-play-services`:

```kotlin
suspend fun fetchRules(): List<String> {
    val config = Firebase.remoteConfig
    try {
        config.fetch(3600).await() // asks the server at most once an hour
        config.activate().await()
    } catch (e: FirebaseException) {
        // the last answer is still on the phone
    }
    return listOf(config.getString("ads_rules"), config.getString("ads_country"))
}
```

No ad SDK starts and no consent form opens before the rules are there. After `rulesWait` (10 seconds) `defaults` count, and a later answer counts from
the next show.

Use test ids while you build: `AdMob.TEST_APP_ID`, `AdMob.TEST_INTERSTITIAL`, `AdMob.TEST_REWARDED`, `Yandex.TEST_INTERSTITIAL`, `Yandex.TEST_REWARDED`.

## On iPhone

The rules, the link cards and every call below are the same. The networks are two Swift files, because their SDKs come as Swift packages.

1. Hand the core on to Swift: `api("dev.hizari:ad-relay-core:0.2.1")` in `commonMain`, and `export("dev.hizari:ad-relay-core:0.2.1")` in the
   `framework { }` block of your iOS targets.
2. Copy [AdMob.swift](ios/AdMob.swift) and [Yandex.swift](ios/Yandex.swift), or the one you want, into your app. If your framework is not called
   `Shared`, change the name in the import.
3. In Xcode, add the packages and `-ObjC` to Other Linker Flags:
   - AdMob: `https://github.com/googleads/swift-package-manager-google-mobile-ads` and
     `https://github.com/googleads/swift-package-manager-google-user-messaging-platform`
   - Yandex: `https://github.com/yandexmobile/yandex-ads-sdk-ios`
4. In Info.plist, set `GADApplicationIdentifier` to your AdMob app id for iOS, or the app ends as Google's SDK starts. Add the `SKAdNetworkItems` of
   [Google](https://developers.google.com/admob/ios/3p-skadnetworks), and `zq492l623r.skadnetwork` for Yandex.
   The [sample](sample-ios/sample/Info.plist) has them.
5. In your PrivacyInfo.xcprivacy, name what the library uses: `NSPrivacyAccessedAPICategoryUserDefaults` with the reason `CA92.1`, for the cards a
   player has seen, and `NSPrivacyAccessedAPICategorySystemBootTime` with `35F9.1`, for the timers.

Swift makes the networks, and your shared Kotlin the ads. Once for the app, so in a `static let`: SwiftUI may ask for the screen again.

```swift
struct Game: UIViewControllerRepresentable {
    private static let screen = MainViewControllerKt.MainViewController(sources: [
        AdMob(interstitial: "ca-app-pub-.../...", rewarded: "ca-app-pub-.../..."),
        Yandex(interstitial: "R-M-...", rewarded: "R-M-..."),
    ])

    func makeUIViewController(context: Context) -> UIViewController { Self.screen }

    func updateUIViewController(_ screen: UIViewController, context: Context) {}
}
```

```kotlin
fun MainViewController(sources: List<AdSource>): UIViewController {
    val ads = Ads(sources, rules = ::fetchRules)
    return ComposeUIViewController { MyGame(ads) }
}
```

- A link to Google Play never shows on an iPhone. Give such a card an address for each phone.
- A tap on the ad label opens a way to report the ad, which Apple asks for. `onReport` gets the card, and `report = false` turns it off.
- `orientation` can only choose among the directions in your Info.plist or, if it names any, your app delegate. If your scene delegate narrows them, as it
  can from iOS 27 on, leave `orientation` out.
- When you close a screen of your own, show the ad in the completion of `dismiss`. iOS opens nothing over a screen that is still closing.
- The library is made for an app with one window. For iPad, keep `UIApplicationSupportsMultipleScenes` at `false`.
- The library does not ask for permission to track. If your app does, ask before `Ads(...)`.

## Show an ad

The text is the place in your game. You make the names up.

```kotlin
ads.showInterstitial("round_end") { startNextRound() }

if (ads.canOfferRewarded("extra_life")) {
    ads.showRewarded("extra_life", onRewarded = { lives++ }, onNoAd = { say("No ad right now") })
}
```

- `startNextRound()` runs once: after the ad, or at once when there is none. It does not run when the player has left the app.
- `onClosed = { outcome -> }` is optional and always comes once: `Shown`, `None`, `Late` or `Left`.
- A reward is given the moment it is earned. `rewardWhen = RewardWhen.Closed` gives it as the ad closes instead.
- `ads.loading`, `ads.showing`, `ads.privacyOptions` and `ads.canOfferRewarded(place)` are Compose state. Show a spinner for the first one.
- When `ads.privacyOptions` is true, show a button that calls `ads.showPrivacyOptions()`. The law asks for it in some countries.
- `prepareInterstitial(place)` loads an ad ahead, and `cancel()` ends a show that is still waiting.
- Pacing is yours: the library never shows anything by itself and does not count.

## The rules

Two texts in one format: `ads_rules` for everyone, and `ads_country` with only what is different in the player's country. In Firebase, give `ads_country`
a condition per country and the value `{}` for everywhere else.

`ads_rules`:

```json
{
  "interstitial": ["admob", "links"],
  "rewarded": ["admob", "links"],
  "groups": ["games"],
  "cards": {
    "games": [
      { "id": "puzzle", "title": "My puzzle game", "url": "https://play.google.com/store/apps/details?id=com.example.puzzle", "image": "https://example.com/puzzle.webp" }
    ],
    "shop": [
      { "id": "mug", "title": { "en": "Coffee mug", "id": "Gelas kopi" }, "url": "https://shop.example.com/mug", "kind": "shop" }
    ]
  }
}
```

`ads_country`, for example:

| Country | Text | What a player there gets |
|---|---|---|
| Russia | `{ "interstitial": ["yandex", "links"], "rewarded": ["yandex", "links"] }` | Yandex, then your games |
| Indonesia | `{ "interstitial": ["links"], "rewarded": ["links"], "groups": ["shop"] }` | Your shop links |
| Everywhere else | `{}` | AdMob, then your games |

**To switch a network off everywhere**, put `"off": ["admob"]` in `ads_rules`. It wins over every order in every country. Remove it to bring the network back.
With `admob` off, its consent form is off too: see [Consent and children](#consent-and-children).

You can pass more than two texts; a later one wins. The second one is taken as the country's: with a typo in its order, that country gets only link
cards, never a network you left out.

### Cards

| Field | |
|---|---|
| `title`, `url` | Needed. `url` is an https address, or one per phone: `{ "android": "...", "ios": "..." }` |
| `image` | An https address. `"youtube"` takes a video's own thumbnail; check YouTube's terms first |
| `button`, `note` | The text of the button, and small print |
| `kind` | `game`, `shop`, `video` or `other`. Read from the link for Google Play, the App Store, YouTube and Shopee; say it for any other |
| `weight` | 2 comes twice as often, 0 never |
| `perDay` | How often one player sees it in a day. A reward page may still show it |
| `from`, `until` | First and last day, as `2027-01-31` |
| `on` | Only on `interstitial`, `rewarded` or the places you name |
| `id` | For your statistics. Without one, the link is the id |

Players see the card they have seen least first, and the groups take turns.

### Check a text before you publish it

One wrong value never spoils the rest: it is skipped, and a debug build shows it on screen. Better, check it in a test:

```kotlin
assertEquals(emptyList(), AdRules.check(text, places = setOf("round_end", "extra_life")))
// interstitial[0]: no source called yandx
```

## Change how it looks and reads

The same names work in code and in the rules.

```kotlin
ads.configure {
    look.colors.page = Color(0xFF150A33)
    look.colors.button = Color(0xFFFFD94A)
    look.card.shape = CardShape.Rounded
    look.fonts = { AdFonts(title = myFont()) }
    times.closeAfter = 5.seconds
    texts.heading = words("en" to "More to play", "id" to "Main yang lain")
    audience = Audience(maxRating = Rating.PG)
    place("extra_life") { texts.earned = words("Life won") }
}
```

Call `configure` once, with everything in one block: a second call replaces the first. The block runs again for every show, so it can read a skin or a
language that changes.

```json
{
  "look": {
    "colors": { "page": "#150A33", "card": "#FFFFFF", "button": "#5A2BE0", "reward": "#FFD94A" },
    "card": { "shape": "rounded", "radius": 20, "border": 0, "shadow": 0 },
    "button": { "shape": "pill", "fill": "filled", "arrow": true },
    "picture": { "edge": "framed" },
    "layout": { "kind": "auto", "perPage": 5, "spacing": 12, "maxWidth": 640 },
    "background": { "to": "#3A1470", "image": "https://example.com/back.webp" },
    "close": { "side": "end" },
    "label": { "corner": "topStart" },
    "text": { "scale": 1.0 },
    "opens": "button",
    "motion": true
  },
  "times": { "closeAfter": 5, "rewardAfter": 30, "closeOnTap": false, "rewardOnTap": false, "closeOnReturn": false, "interstitialWait": 15, "rewardedWait": 20, "retryAfter": 30, "keepFor": 3300 },
  "audience": { "maxRating": "PG" },
  "places": { "round_end": { "times": { "closeAfter": 3 } } }
}
```

| Option | Values |
|---|---|
| `look.colors` | `page`, `card`, `button`, `reward`, and the text on each: `onPage`, `onCard`, `onButton`, `onReward`. Left out, the text colours are worked out |
| `look.card.shape` | `stamp`, `rounded`, `square`, or in code `CardShape.Own(shape)` |
| `look.button` | `shape`: `pill`, `rounded`, `square`. `fill`: `filled`, `outline`. `arrow` |
| `look.picture.edge` | `framed`, `full` |
| `look.layout.kind` | `auto`, `list`, `grid` |
| `look.close.side`, `look.label.corner` | `start`, `end`. `topStart`, `topEnd`, `bottomStart`, `bottomEnd` |
| `look.opens` | `button`, or `card` for the whole card |
| `times.closeAfter` | Until a page after a round can be closed, 0 to 15 seconds. 5 by default |
| `times.rewardAfter` | Until a link page gives its reward, 0 to 30 seconds. 30 by default. Time spent at a tapped link counts too |
| `times.closeOnTap` | `true`: a tap on a link ends the wait of `closeAfter`, so the page can be closed on coming back. Not for a video |
| `times.rewardOnTap` | `true`: a tap on a link gives the reward at once. [Read this first](#paying-for-a-tap) |
| `times.closeOnReturn` | `true`: the page closes by itself as the player comes back from a link, once its wait is over or a tap ended it |
| `times.interstitialWait`, `rewardedWait` | The longest a player waits for an ad, over all networks, 1 to 30 seconds |
| `times.retryAfter`, `keepFor` | Pause after a network had no ad, and how long a late ad is kept, in seconds |

The screen stays on while a link page counts down.

`"auto"` gives a value back to the built-in one, in everything but `texts`.

For skins, set `look.name = "cafe"` in code. `"looks": { "cafe": { "colors": { "page": "#F4EBDD" } } }` then changes that skin alone.

Only in code: `orientation`, `darkStatusIcons`, `openLink`, `loadPicture`, `report` and `onReport`, `wrap` (goes around every page, for a theme), and
`locked { }` for values that the rules cannot change.

**Which value wins**, weakest first: built in, `configure`, `defaults`, the rules in their order, then the same again for the one place, then `locked`.

## Languages

Built in: English, Indonesian, Spanish, Portuguese (Brazil), French, German, Italian, Russian, Dutch, Turkish, Polish, Japanese, Korean and Chinese
(Simplified). The pages follow the phone's language; one that is not there gets English.

**Change a text**, for one language, some, or all. In the rules:

```json
{
  "texts": {
    "button": { "en": "Play", "pt-BR": "Jogar" },
    "note": "Links from our partners"
  }
}
```

In code, the same with `words`:

```kotlin
texts.button = words("en" to "Play", "pt-BR" to "Jogar")
texts.note = words("Links from our partners") // the same for every language
```

A language that you do not name keeps the text it had. One without any text gets English.

**Add a language** the same way: `words("th" to "เปิด")`. `pt` counts for every kind of Portuguese, `pt-BR` for that of Brazil alone. `zh` is
Simplified Chinese and `zh-Hant` Traditional.

**Choose the language** when your game has its own language switch, or speaks fewer languages than the ad pages do:

```kotlin
language = settings.language // in the same `configure` block; null follows the phone
```

`"language": "id"` does it in the rules, for everyone, a country or a place.

| Text | English | Where |
|---|---|---|
| `label` | Ad | The ad label. It cannot be left out |
| `heading` | | Above the cards after a round |
| `note` | | Small print under the cards |
| `button`, `watch` | Open, Watch | The button of a link, and of a video |
| `wait`, `earned` | Reward in, Reward earned | On a reward page |
| `reward` | reward | The name of your reward, for `{reward}` in any other text |
| `close`, `closeIn` | Close, Can be closed in {seconds} | For screen readers |
| `why`, `report` | Shown because of your country, Report this ad | Behind the ad label: on iPhone, or with `report = true` |

Card titles, buttons and notes take one text or one per language too.

## Draw it yourself

Replace a card, the top row or the whole page:

```kotlin
page = { page -> // in the same `configure` block
    Column {
        Row { page.Label(); page.Close() } // Close is the countdown first, then the button
        page.cards.forEach { card -> Box(page.opens(card)) { MyCard(card, page.picture(card)) } }
    }
}
```

`card = { page, card -> }` and `top = { page -> }` replace only that part. `opens(card)` goes on a plain box, because a `Button` would swallow the tap.

## Add a network

```kotlin
class MyNetwork : AdSource {
    override val name = "mine" // what the rules call it
    override val allowed = true
    override val forChildren = false

    override fun start(screen: Screen, audience: Audience) { /* start its SDK */ }

    override fun load(type: AdType, place: String, loaded: (LoadedAd) -> Unit, failed: (reason: String) -> Unit) {
        // Call loaded(...) or failed(...), once, on any thread.
    }
}
```

Implement `AdUnits` too if it has an ad id per place, and `ConsentForm` if it brings a consent form. A Swift class can do all of it; `ConsentForm` is
`AdConsentForm` there.

## What you cannot switch off

App stores, video sites and shops ask for these, so they also hold for a page of your own:

- The ad label always shows and can always be read. Other text that cannot be read on its background is corrected too, unless you set both colours
  together: then a debug build only tells you.
- A page after a round can be closed after 15 seconds at the latest, a reward page from the start.
- A link opens only from a tap, never in the first second, and only over https.
- A reward never needs a tap on a link, and a video never shows on a reward page.

Whether a link may be used in an ad is still up to its shop or programme. Affiliate programmes often limit pop-ups and rewards, so read their terms.

### Paying for a tap

`rewardOnTap` pays players for tapping a link, and `closeOnTap` does so with a shorter wait. Both are off until you turn them on, for all places or for one.
They only work on your own link cards:

| What the player taps | `rewardOnTap` | `closeOnTap` |
|---|---|---|
| Game, shop or other link | Gives the reward at once. A link the library does not know needs a `kind` to be on a reward page at all | The page can be closed on coming back |
| Video | Never on a reward page | Opens, and the wait goes on |
| AdMob or Yandex ad | Not possible | Not possible |

AdMob and Yandex draw and time their own ads, and say themselves when a reward is earned. This library cannot shorten that.

Before you turn them on:

- **Affiliate links:** Amazon forbids any reward for using its links, and other programmes may too.
- **AdMob:** Google ads may not be in an app that rewards players for clicking on ads. Google does not say whether your own link cards count, and it can
  close your account.
- **App stores:** paying for installs can count as manipulating them.

Without `rewardOnTap`, a player who visits a link still loses no time: it counts towards the reward. After a round, the countdown stands still meanwhile.

## Consent and children

- `ad-relay-admob` brings Google's consent form and opens it where the law asks for it. Other networks wait for its first answer, and
  where it says that consent is needed they stay out, Yandex too, unless they read the answer themselves (`ReadsConsent`).
- Only that form can tell. With `admob` switched off or not in the rules nobody asks, so leave Yandex out of the order for countries that need consent.
- `onConsent` runs when the form was answered, was not needed or could not be loaded, and after each change. Read the answer itself from Google's
  `ConsentInformation`.
- `Audience(age = Age.Child)` allows only networks marked for children, cards of kind `game`, one card per page, closing after 5 seconds, no
  `closeOnTap` or `rewardOnTap`, and ads rated G. Without an age, nothing about it is sent.

## Events

`track` gets each event with its `source`, `type` and `place`. `ad_rules_problem` has only a `problem`, and `ad_skipped` has no `source` when no network
was asked.

| Event | |
|---|---|
| `ad_shown`, `ad_closed`, `ad_closed_early` | On screen, closed, closed before the reward |
| `ad_impression_cb`, `ad_click_cb`, `ad_reward_cb` | As the network reports them |
| `ad_paid` | `value` and `currency` |
| `ad_skipped`, `ad_show_failed` | With a `reason` |
| `ad_rules_problem` | A mistake in the rules, once per start |
| `link_shown`, `link_click`, `link_report` | With the card's `id` and `position` |

Firebase logs `ad_impression`, `ad_click` and `ad_reward` itself or drops them from apps, which is why the names differ.

## Try it

The [sample](sample) has test ads, a switch for the country and one for the language:

```bash
./gradlew :sample:installDebug
```

For iPhone, open [sample-ios/sample.xcodeproj](sample-ios) in Xcode and run it on a simulator. For a phone, choose your team first.

Run the tests, which also save every page as a picture in `ad-relay-core/build/pages`:

```bash
./gradlew :ad-relay-core:testAndroidHostTest
```

## Licence

[Apache 2.0](LICENSE). The AdMob and Yandex SDKs have licences and terms of their own.
