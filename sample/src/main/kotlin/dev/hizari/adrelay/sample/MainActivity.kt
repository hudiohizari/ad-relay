package dev.hizari.adrelay.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LANGUAGES = listOf(null, "en", "id", "es", "pt-BR", "fr", "de", "it", "ru", "nl", "tr", "pl", "ja", "ko", "zh-Hans")
private val Ink = Color(0xFF14342B)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Sample(application as SampleApp) }
    }
}

@Composable
private fun Sample(app: SampleApp) {
    val ads = app.ads
    var coins by rememberSaveable { mutableIntStateOf(0) }
    Column(
        Modifier.fillMaxSize().background(Color(0xFFF6F9F4)).verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
        spacedBy(12.dp),
    ) {
        Words(if (ads.loading == null) "Coins: $coins" else "Coins: $coins, loading an ad", 24, FontWeight.Bold)

        Words("The player is in")
        Choices(Country.entries, { it == app.country }, { it.title }) { app.visit(it) }
        Words("Language of the ad pages")
        Choices(LANGUAGES, { it == app.language }, { it ?: "phone" }) { app.language = it }

        Choice("Round over", true) { ads.showInterstitial("round_end") { coins++ } }
        if (ads.canOfferRewarded("double")) {
            Choice("Watch for 10 coins", true) { ads.showRewarded("double", onRewarded = { coins += 10 }, onNoAd = { app.events.add(0, "no ad right now") }) }
        }
        if (ads.privacyOptions) Choice("Ad privacy choices", false, ads::showPrivacyOptions)

        app.events.take(40).forEach { Words(it, 13) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(all: List<T>, chosen: (T) -> Boolean, name: (T) -> String, choose: (T) -> Unit) = FlowRow(
    horizontalArrangement = spacedBy(8.dp),
    verticalArrangement = spacedBy(8.dp),
) { all.forEach { Choice(name(it), chosen(it)) { choose(it) } } }

@Composable
private fun Choice(name: String, strong: Boolean, choose: () -> Unit) = Box(
    Modifier.background(if (strong) Ink else Color(0xFFDDE8DF), RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = choose)
        .heightIn(min = 48.dp).padding(horizontal = 14.dp),
    Alignment.Center,
) { BasicText(name, style = TextStyle(if (strong) Color.White else Ink, 15.sp)) }

@Composable
private fun Words(text: String, size: Int = 15, weight: FontWeight = FontWeight.Normal) = BasicText(text, style = TextStyle(Ink, size.sp, weight))
