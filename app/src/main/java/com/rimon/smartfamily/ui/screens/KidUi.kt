package com.rimon.smartfamily.ui.screens

import android.speech.tts.TextToSpeech
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesomeMotion
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rimon.smartfamily.R
import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.model.KidAccess
import com.rimon.smartfamily.model.KidTab
import java.util.Locale

/** 3.2 the children's look: their colour, their picture, big targets and few words. */
object KidLook {
    val colors = linkedMapOf("purple" to Color(0xFF534AB7), "blue" to Color(0xFF185FA5), "teal" to Color(0xFF0F6E56), "pink" to Color(0xFF993556), "orange" to Color(0xFF993C1D), "green" to Color(0xFF3B6D11))
    val avatars = linkedMapOf("star" to "⭐", "cat" to "🐱", "dog" to "🐶", "unicorn" to "🦄", "lion" to "🦁", "dolphin" to "🐬", "butterfly" to "🦋", "dino" to "🦖",
        "flower" to "🌸", "ball" to "⚽", "rocket" to "🚀", "robot" to "🤖")
    fun color(k: String) = colors[k] ?: colors.getValue("purple")
    fun avatar(k: String) = avatars[k] ?: "⭐"

    private val pictures = listOf(
        listOf("מיטה", "bed") to "🛏️", listOf("שיניים", "teeth") to "🪥", listOf("כלים", "מדיח", "dish") to "🍽️", listOf("זבל", "פח", "trash", "bin") to "🗑️", listOf("כביסה", "בגדים", "laundry", "clothes") to "🧺",
        listOf("חדר", "לסדר", "room", "tidy") to "🧸", listOf("רצפ", "לטאטא", "לשטוף", "floor", "sweep") to "🧹", listOf("עצי", "צמח", "להשקות", "plant", "water") to "🪴", listOf("כלב", "dog") to "🐕", listOf("חתול", "cat") to "🐈",
        listOf("שיעור", "מתמטיקה", "homework") to "📚", listOf("ספר", "לקרוא", "read", "book") to "📖", listOf("תיק", "bag") to "🎒", listOf("שולחן", "table") to "🍴", listOf("שבת", "shabbat") to "🕯️", listOf("מקלחת", "אמבט", "shower", "toilet", "שירותים") to "🚿",
        listOf("בישול", "לבשל", "cook") to "🍳", listOf("קניות", "shop") to "🛒", listOf("פסנתר", "גיטרה", "לנגן", "music") to "🎵")
    fun chorePicture(title: String): String { val t = title.lowercase(); return pictures.firstOrNull { (w, _) -> w.any { it in t } }?.second ?: "🌟" }

    val products = listOf("🥛" to ("חלב" to "Milk"), "🍞" to ("לחם" to "Bread"), "🥚" to ("ביצים" to "Eggs"), "🧀" to ("גבינה" to "Cheese"), "🍌" to ("בננות" to "Bananas"), "🍎" to ("תפוחים" to "Apples"), "🍓" to ("תותים" to "Strawberries"), "🍇" to ("ענבים" to "Grapes"),
        "🥒" to ("מלפפונים" to "Cucumbers"), "🍅" to ("עגבניות" to "Tomatoes"), "🥕" to ("גזר" to "Carrots"), "🥣" to ("דגני בוקר" to "Cereal"), "🍦" to ("גלידה" to "Ice cream"), "🍪" to ("עוגיות" to "Cookies"), "🍫" to ("שוקולד" to "Chocolate"), "🧃" to ("מיץ" to "Juice"),
        "🍝" to ("פסטה" to "Pasta"), "🍕" to ("פיצה" to "Pizza"), "🥨" to ("חטיף" to "Snack"), "🖍️" to ("צבעים" to "Crayons"), "📓" to ("מחברת" to "Notebook"))
    fun productPicture(name: String) = products.firstOrNull { (_, n) -> name.contains(n.first) || name.contains(n.second, true) }?.first ?: "🛒"
}

val LocalKid = staticCompositionLocalOf<KidAccess?> { null }

/** The child's own colours over the app's light or dark look. */
@Composable
fun KidTheme(k: KidAccess, content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme
    val dark = base.background.luminance() < 0.4f
    val c = KidLook.color(k.color)
    val scheme = remember(k.color, dark, base) {
        if (dark) base.copy(primary = lerp(c, Color.White, 0.6f), onPrimary = lerp(c, Color.Black, 0.6f), primaryContainer = lerp(c, Color.Black, 0.35f), onPrimaryContainer = lerp(c, Color.White, 0.85f),
            secondaryContainer = lerp(c, Color.Black, 0.5f), onSecondaryContainer = lerp(c, Color.White, 0.8f), background = lerp(c, Color.Black, 0.84f), surface = lerp(c, Color.Black, 0.84f),
            surfaceContainer = lerp(c, Color.Black, 0.76f), surfaceContainerLow = lerp(c, Color.Black, 0.72f), surfaceContainerHigh = lerp(c, Color.Black, 0.64f))
        else base.copy(primary = c, onPrimary = Color.White, primaryContainer = lerp(c, Color.White, 0.76f), onPrimaryContainer = lerp(c, Color.Black, 0.35f),
            secondaryContainer = lerp(c, Color.White, 0.84f), onSecondaryContainer = lerp(c, Color.Black, 0.35f), background = lerp(c, Color.White, 0.94f), surface = lerp(c, Color.White, 0.94f),
            surfaceContainer = lerp(c, Color.White, 0.9f), surfaceContainerLow = Color.White, surfaceContainerHigh = lerp(c, Color.White, 0.86f))
    }
    MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) { CompositionLocalProvider(LocalKid provides k, content = content) }
}

fun kidTabIcon(t: KidTab): ImageVector = when (t) {
    KidTab.CHAT -> Icons.Outlined.ChatBubbleOutline; KidTab.TASKS -> Icons.Outlined.StarOutline; KidTab.ROUTINE -> Icons.Outlined.AutoAwesomeMotion
    KidTab.CALENDAR -> Icons.Outlined.CalendarMonth; KidTab.SHOPPING -> Icons.Outlined.ShoppingCart
}
val kidMoreIcon: ImageVector get() = Icons.Outlined.MoreHoriz

/** Reads aloud with the voice of the phone (free, works offline when the phone has a voice for the language). */
class Speaker { internal var tts: TextToSpeech? = null; internal var ready = false; fun say(t: String) { if (ready && t.isNotBlank()) tts?.speak(t.take(400), TextToSpeech.QUEUE_FLUSH, null, "sf") } }
@Composable
fun rememberSpeaker(): Speaker {
    val ctx = LocalContext.current
    val s = remember { Speaker() }
    DisposableEffect(Unit) {
        s.tts = TextToSpeech(ctx.applicationContext) { ok ->
            val l = ctx.resources.configuration.locales[0].let { if (it.language == "iw") Locale("he", "IL") else it }
            s.ready = ok == TextToSpeech.SUCCESS && runCatching { (s.tts?.setLanguage(l) ?: -2) >= 0 }.getOrDefault(false)
        }
        onDispose { runCatching { s.tts?.shutdown() }; s.tts = null; s.ready = false }
    }
    return s
}

@Composable
fun SayButton(s: Speaker, text: String) { if (LocalKid.current?.small == true) IconButton(onClick = { s.say(text) }) { val l = stringResource(R.string.kd_read_aloud); Text("🔊", fontSize = 24.sp, modifier = Modifier.semantics { contentDescription = l }) } }

/** The top of every children's screen: what this is, and my picture (opens "my look"). */
@Composable
fun KidHeader(title: String, sub: String? = null, onLook: () -> Unit) {
    val k = LocalKid.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.testTag("kid_title"))
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val label = stringResource(R.string.kd_my_look)
        Surface(onClick = onLook, shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(56.dp).testTag("kid_avatar").semantics { contentDescription = label }) {
            Box(contentAlignment = Alignment.Center) { Text(KidLook.avatar(k?.avatar ?: "star"), fontSize = 30.sp) }
        }
    }
}

/** The first letter of a person's name: a drawn face would show someone else. */
@Composable
fun KidLetter(name: String, size: Int = 56) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) { Text(name.trim().take(1), fontSize = (size / 2).sp, color = MaterialTheme.colorScheme.onPrimary) }
}

/** A round picture used on the children's cards. */
@Composable
fun KidPicture(emoji: String, size: Int = 56, done: Boolean = false) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) { Text(emoji, fontSize = (size / 2).sp) }
}

@Composable
fun KidCard(onClick: (() -> Unit)? = null, modifier: Modifier = Modifier, strong: Boolean = false, content: @Composable () -> Unit) {
    val colors = CardDefaults.cardColors(containerColor = if (strong) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)
    val shape = RoundedCornerShape(24.dp)
    val m = modifier.fillMaxWidth().heightIn(min = if (LocalKid.current?.small == true) 84.dp else 68.dp)
    if (onClick != null) Card(onClick = onClick, modifier = m, shape = shape, colors = colors) { Box(Modifier.padding(14.dp)) { content() } }
    else Card(modifier = m, shape = shape, colors = colors) { Box(Modifier.padding(14.dp)) { content() } }
}

@Composable
fun KidEmpty(emoji: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(emoji, fontSize = 72.sp); Text(text, style = MaterialTheme.typography.titleLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Other things the parents opened: the regular screens, in the child's colours. */
@Composable
fun KidMoreScreen(on: Set<AppModule>, onLook: () -> Unit, onOpen: (AppModule) -> Unit) {
    val rest = AppModule.entries.filter { m -> m in on && KidTab.entries.none { it.module == m } }
    Column(Modifier.fillMaxSize()) {
        KidHeader(stringResource(R.string.kd_more), onLook = onLook)
        if (rest.isEmpty()) KidEmpty("🙂", stringResource(R.string.kd_more_empty))
        LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(rest, key = { it.key }) { m ->
                Card(onClick = { onOpen(m) }, shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.testTag("kid_open_${m.key}")) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(when (m) { AppModule.RECIPES -> "🍲"; AppModule.PACKED_MEALS -> "🥪"; AppModule.INVENTORY -> "🥫"; AppModule.APPLIANCES -> "🧺"; AppModule.TRAVEL -> "🧳"; AppModule.BUDGET -> "💰"; AppModule.HOME_BOOK -> "🏠"
                            AppModule.KNOWLEDGE -> "📒"; AppModule.POLLS -> "📊"; AppModule.PRICES -> "🏷️"; AppModule.FAMILY -> "🌳"; AppModule.SHABBAT -> "🕯️"; AppModule.PARCELS -> "📦"; else -> "✨" }, fontSize = 44.sp)
                        Text(stringResource(m.title), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

/** My colour and my picture; the small link at the bottom is for the parents. */
@Composable
fun KidLookScreen(name: String, onPick: (String, String) -> Unit, onBack: () -> Unit, onParents: () -> Unit) {
    val k = LocalKid.current ?: return
    LazyVerticalGrid(GridCells.Adaptive(84.dp), Modifier.fillMaxSize().testTag("kid_look_list"), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val full: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> androidx.compose.foundation.lazy.grid.GridItemSpan = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }
        item(span = full) { Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) { KidPicture(KidLook.avatar(k.avatar), 112); Text(name, style = MaterialTheme.typography.headlineMedium) } }
        item(span = full) { Text(stringResource(R.string.kd_my_picture), style = MaterialTheme.typography.titleLarge) }
        items(KidLook.avatars.toList(), key = { "a" + it.first }) { (key, e) ->
            Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(20.dp)).background(if (key == k.avatar) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow)
                .testTag("avatar_$key").clickable { onPick(k.color, key) }, contentAlignment = Alignment.Center) { Text(e, fontSize = 38.sp) }
        }
        item(span = full) { Text(stringResource(R.string.kd_my_color), style = MaterialTheme.typography.titleLarge) }
        items(KidLook.colors.toList(), key = { "c" + it.first }) { (key, c) ->
            val label = stringResource(R.string.kd_my_color) + " " + key
            Box(Modifier.aspectRatio(1f).clip(CircleShape).background(c).testTag("color_$key").semantics { contentDescription = label }.clickable { onPick(key, k.avatar) }, contentAlignment = Alignment.Center) { if (key == k.color) Text("✓", color = Color.White, fontSize = 34.sp) }
        }
        item(span = full) {
            Column(Modifier.padding(top = 24.dp)) {
                TextButton(onClick = onBack, modifier = Modifier.testTag("kid_look_back")) { Text(stringResource(R.string.back), style = MaterialTheme.typography.titleMedium) }
                TextButton(onClick = onParents, modifier = Modifier.testTag("kid_parents")) { Text(stringResource(R.string.kd_for_parents)) }
            }
        }
    }
}
