package com.ktw.kraigkit.moreapps

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ktw.kraigkit.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Colors and text sizes for [MoreAppsView] (iOS `MoreAppsStyle`). The kit owns padding, spacing and row size. */
data class MoreAppsStyle(
    val tint: Color = Color(0xFF007AFF),
    val foreground: Color = Color.White,
    val secondary: Color = Color.Gray,
    val rowBackground: Color = Color(0xFF1C1C1E),
    val titleSize: TextUnit = 17.sp,
    val titleWeight: FontWeight = FontWeight.SemiBold,
    val subtitleSize: TextUnit = 15.sp,
    val subtitleWeight: FontWeight = FontWeight.Normal,
    val captionSize: TextUnit = 12.sp,
    val captionWeight: FontWeight = FontWeight.Normal,
)

/** Android side of a row tap: is a Play app installed, and open a target. */
interface MoreAppsSystem {
    fun isInstalled(applicationId: String): Boolean
    fun open(target: MoreAppsTarget)
}

/**
 * Launch intent when the package is visible (hosts list Play ids under `<queries>` to see them on
 * Android 11+), else `ACTION_VIEW` on the listing (Play's app takes Play URLs; a browser the App Store's).
 */
class AndroidMoreAppsSystem(private val context: Context) : MoreAppsSystem {
    override fun isInstalled(applicationId: String): Boolean =
        context.packageManager.getLaunchIntentForPackage(applicationId) != null

    override fun open(target: MoreAppsTarget) {
        val intent = when (target) {
            is MoreAppsTarget.LaunchApp -> context.packageManager.getLaunchIntentForPackage(target.applicationId) ?: return
            is MoreAppsTarget.StoreListing -> Intent(Intent.ACTION_VIEW, Uri.parse(target.url))
        }
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
        }
    }
}

/** The kit's localized names for the App Store genres it knows (iOS `MoreAppsCopy.genreName(id:)`). */
@StringRes
fun MoreAppsCopy.genreRes(id: Int): Int? = when (id) {
    6014 -> R.string.kraigkit_genre_games
    6010 -> R.string.kraigkit_genre_navigation
    6003 -> R.string.kraigkit_genre_travel
    6004 -> R.string.kraigkit_genre_sports
    6016 -> R.string.kraigkit_genre_entertainment
    6002 -> R.string.kraigkit_genre_utilities
    6012 -> R.string.kraigkit_genre_lifestyle
    6013 -> R.string.kraigkit_genre_health_fitness
    6011 -> R.string.kraigkit_genre_music
    6007 -> R.string.kraigkit_genre_productivity
    else -> null
}

/** The app-wide loader: disk cache under `cache/kraigkit_moreapps/`, one day fresh. */
object MoreAppsLoaders {
    @Volatile private var shared: MoreAppsMetadataLoader? = null

    fun shared(context: Context): MoreAppsMetadataLoader = shared ?: synchronized(this) {
        shared ?: MoreAppsMetadataLoader(FileMoreAppsCacheStore(File(context.cacheDir, "kraigkit_moreapps"))).also { shared = it }
    }
}

/**
 * iOS `MoreAppsView`: the other-apps list (host already filtered and supplied it), a rounded card per
 * app with its icon (live store icon, else a monogram), name, short description, genre · rating and an
 * Open / View capsule; "No other apps" when empty. The host puts it in its own sheet chrome.
 */
@Composable
fun MoreAppsView(
    apps: List<MoreApp>,
    campaignToken: String,
    modifier: Modifier = Modifier,
    style: MoreAppsStyle = MoreAppsStyle(),
    providerToken: String? = null,
    /** [MoreAppsConfig.allowsAppStoreFallback]: false never opens (or looks up) the App Store. */
    allowsAppStoreFallback: Boolean = true,
    lookup: MoreAppsLookupLocale = MoreAppsLookupLocale.device,
    loader: MoreAppsMetadataLoader = MoreAppsLoaders.shared(LocalContext.current),
    system: MoreAppsSystem = AndroidMoreAppsSystem(LocalContext.current),
    onOpen: (MoreApp, MoreAppsTarget) -> Unit = { _, _ -> },
) {
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MoreAppsLayout.horizontalPadding.dp, vertical = MoreAppsLayout.verticalPadding.dp),
        verticalArrangement = Arrangement.spacedBy(MoreAppsLayout.rowSpacing.dp),
    ) {
        if (apps.isEmpty()) {
            BasicText(
                stringResource(R.string.kraigkit_moreapps_none),
                style = TextStyle(color = style.secondary, fontSize = style.subtitleSize, fontWeight = style.subtitleWeight),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        for (app in apps) {
            MoreAppsAppRow(app, style, allowsAppStoreFallback, lookup, loader, system) {
                MoreAppsOpening.target(app, campaignToken, system::isInstalled, providerToken, allowsAppStoreFallback)?.let { target ->
                    onOpen(app, target)
                    system.open(target)
                }
            }
        }
    }
}

@Composable
private fun MoreAppsAppRow(
    app: MoreApp,
    style: MoreAppsStyle,
    allowsAppStoreFallback: Boolean,
    lookup: MoreAppsLookupLocale,
    loader: MoreAppsMetadataLoader,
    system: MoreAppsSystem,
    onTap: () -> Unit,
) {
    val appStoreId = app.appStoreId
    // Live data only for the App Store fallback: Google Play has no public lookup.
    val looksUp = allowsAppStoreFallback && appStoreId != null && app.playApplicationId == null
    var live by remember(app.id) { mutableStateOf<MoreAppsLiveMetadata?>(null) }
    var icon by remember(app.id) { mutableStateOf<ImageBitmap?>(null) }
    var placeholder by remember(app.id) { mutableStateOf(false) }
    LaunchedEffect(app.id, lookup) {
        if (!looksUp) return@LaunchedEffect
        fun apply(loaded: MoreAppsLoaded?) {
            loaded ?: return
            live = loaded.metadata
            loaded.image?.let { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { icon = it.asImageBitmap() } }
        }
        val warm = withContext(Dispatchers.IO) { loader.cached(appStoreId!!, lookup) }
        if (warm == null) placeholder = true else apply(warm)
        val loaded = withContext(Dispatchers.IO) { loader.load(appStoreId!!, lookup) }
        placeholder = false
        apply(loaded)
    }
    val found = live?.found == true
    val name = MoreAppsDisplay.preferred(null, live = if (found) live?.name else null, bundled = app.name)
    val tagline = MoreAppsDisplay.preferred(null, live = if (found) live?.tagline else null, bundled = app.tagline)
    val genreId = live?.primaryGenreId?.takeIf { found }
    val localizedGenre = genreId?.let { MoreAppsCopy.genreRes(it) }?.let { stringResource(it) }
    val caption = if (found) MoreAppsDisplay.caption(localizedGenre ?: live?.primaryGenreName, live?.averageUserRating, live?.userRatingCount) else null
    val action = MoreAppsOpening.action(app, system::isInstalled, allowsAppStoreFallback)
    val shape = RoundedCornerShape(MoreAppsLayout.rowCornerRadius.dp)

    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(style.rowBackground)
            .then(if (action != MoreAppsAction.none) Modifier.clickable(onClick = onTap) else Modifier)
            .padding(MoreAppsLayout.contentSpacing.dp)
            .semantics(mergeDescendants = true) { contentDescription = if (tagline.isEmpty()) name else "$name, $tagline" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MoreAppsLayout.contentSpacing.dp),
    ) {
        IconTile(name, icon, style)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (placeholder) {
                Placeholder(style)
            } else {
                BasicText(name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = TextStyle(color = style.foreground, fontSize = style.titleSize, fontWeight = style.titleWeight))
                if (tagline.isNotEmpty()) {
                    BasicText(tagline, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = style.secondary, fontSize = style.subtitleSize, fontWeight = style.subtitleWeight))
                }
                caption?.let {
                    BasicText(it, maxLines = 1, style = TextStyle(color = style.secondary, fontSize = style.captionSize, fontWeight = style.captionWeight))
                }
            }
        }
        if (action != MoreAppsAction.none) {
            BasicText(
                stringResource(if (action == MoreAppsAction.open) R.string.kraigkit_moreapps_open else R.string.kraigkit_moreapps_view),
                style = TextStyle(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier.clip(RoundedCornerShape(50)).background(style.tint).padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun IconTile(name: String, icon: ImageBitmap?, style: MoreAppsStyle) {
    val side = MoreAppsLayout.iconSize
    val shape = RoundedCornerShape(MoreAppsLayout.iconCornerRadius(side).dp)
    Box(
        Modifier.size(side.dp).clip(shape).border(0.5.dp, Color.White.copy(alpha = 0.14f), shape),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Image(icon, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(side.dp))
        } else {
            Box(
                Modifier.size(side.dp).background(Brush.linearGradient(listOf(style.tint, style.tint.copy(alpha = 0.62f)))),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(MoreAppsIcons.monogram(name), style = TextStyle(color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold))
            }
        }
    }
}

/** iOS's redacted placeholder with a slow pulse, while the first lookup runs. */
@Composable
private fun Placeholder(style: MoreAppsStyle) {
    val pulse by rememberInfiniteTransition(label = "moreapps").animateFloat(
        initialValue = 0.9f, targetValue = 0.4f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "moreapps-pulse",
    )
    Column(Modifier.alpha(pulse), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((width, height) in listOf(140 to 16, 200 to 14, 72 to 11)) {
            Box(Modifier.width(width.dp).height(height.dp).clip(RoundedCornerShape(4.dp)).background(style.secondary.copy(alpha = 0.35f)))
        }
    }
}
