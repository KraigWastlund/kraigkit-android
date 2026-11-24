package com.ktw.kraigkit.whatsnew

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.res.stringResource
import com.ktw.kraigkit.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Platform text and spacing defaults for [WhatsNewView] (iOS system list metrics at the default
 * text size: large title 34, body 17, subheadline 15, caption 12). Not any app's values.
 */
object WhatsNewViewMetrics {
    const val largeTitle = 34.0
    const val body = 17.0
    const val subheadline = 15.0
    const val caption = 12.0
    const val horizontalPadding = 20.0
    const val rowVerticalPadding = 11.0
    const val iconSpacing = 12.0
    const val iconSize = 22.0
    const val titleDetailSpacing = 4.0
    const val headerSpacing = 8.0
    const val badgeHorizontalPadding = 8.0
    const val badgeVerticalPadding = 2.0
    const val maxContentWidth = 600.0
    const val separatorAlpha = 0.3
    const val separatorWidth = 0.5
}

private fun color(rgb: Int?, fallback: Color): Color = rgb?.let { Color(0xFF000000.toInt() or it) } ?: fallback

/**
 * iOS KraigWhatsNew `WhatsNewView`: the [title] (default: the kit's localized "What's New", [A21]), an optional [header] and [versionBadge]
 * above the rows, then a plain list of the host's [items], in the host's [style]. There is no
 * Done, Cancel, or Close button: the host presents this in its own drag-to-dismiss sheet (grab
 * bar, swipe / scrim / Back), and [topPadding] leaves room under that sheet's grab bar.
 */
@Composable
fun WhatsNewView(
    items: List<WhatsNewItem>,
    title: String = stringResource(R.string.kraigkit_whatsnew_title),
    modifier: Modifier = Modifier,
    versionBadge: String? = null,
    style: WhatsNewStyle = WhatsNewStyle(),
    topPadding: Double = 0.0,
    header: (@Composable () -> Unit)? = null,
) {
    val foreground = color(style.foreground, Color.White)
    val secondary = color(style.secondary, Color.Gray)
    val tint = color(style.tint, foreground)
    val rowFill = style.resolvedRowBackground?.let { color(it, Color.Transparent) } ?: Color.Transparent
    val reservesIconColumn = items.any { it.icon != null }
    Box(
        modifier
            .fillMaxSize()
            .then(if (style.background != null) Modifier.background(color(style.background, Color.Transparent)) else Modifier),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            Modifier.widthIn(max = WhatsNewViewMetrics.maxContentWidth.dp).fillMaxWidth(),
            contentPadding = PaddingValues(top = topPadding.dp, bottom = 24.dp),
        ) {
            item {
                BasicText(
                    title,
                    style = TextStyle(color = foreground, fontSize = WhatsNewViewMetrics.largeTitle.sp, fontWeight = FontWeight.Bold),
                    modifier = Modifier
                        .padding(horizontal = WhatsNewViewMetrics.horizontalPadding.dp)
                        .padding(bottom = 12.dp)
                        .semantics { heading() },
                )
            }
            if (header != null || versionBadge != null) {
                item {
                    Column(
                        Modifier.padding(horizontal = WhatsNewViewMetrics.horizontalPadding.dp).padding(bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(WhatsNewViewMetrics.headerSpacing.dp),
                    ) {
                        header?.invoke()
                        if (versionBadge != null) VersionBadge(versionBadge, style, secondary)
                    }
                }
            }
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                Column(Modifier.fillMaxWidth().background(rowFill)) {
                    if (index > 0) {
                        Box(
                            Modifier
                                .padding(start = WhatsNewViewMetrics.horizontalPadding.dp)
                                .fillMaxWidth()
                                .height(WhatsNewViewMetrics.separatorWidth.dp)
                                .background(secondary.copy(alpha = WhatsNewViewMetrics.separatorAlpha.toFloat())),
                        )
                    }
                    Row(
                        Modifier.padding(
                            horizontal = WhatsNewViewMetrics.horizontalPadding.dp,
                            vertical = WhatsNewViewMetrics.rowVerticalPadding.dp,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(WhatsNewViewMetrics.iconSpacing.dp),
                    ) {
                        if (reservesIconColumn) {
                            Box(Modifier.width(style.iconWidth.dp), contentAlignment = Alignment.TopCenter) {
                                item.icon?.let { RowIcon(it, item.iconColor?.let { c -> color(c, tint) } ?: tint) }
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(WhatsNewViewMetrics.titleDetailSpacing.dp)) {
                            BasicText(item.title, style = TextStyle(color = foreground, fontSize = WhatsNewViewMetrics.body.sp))
                            if (item.detail.isNotEmpty()) {
                                BasicText(item.detail, style = TextStyle(color = secondary, fontSize = WhatsNewViewMetrics.subheadline.sp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionBadge(text: String, style: WhatsNewStyle, secondary: Color) {
    val capsule = style.versionBadgeBackground
    val textStyle = TextStyle(
        color = color(style.versionBadgeForeground, secondary),
        fontSize = WhatsNewViewMetrics.caption.sp,
        fontWeight = if (style.versionBadgeBold) FontWeight.Bold else FontWeight.SemiBold,
    )
    if (capsule == null) {
        BasicText(text, style = textStyle)
    } else {
        BasicText(
            text,
            style = textStyle,
            modifier = Modifier
                .background(color(capsule, Color.Transparent), RoundedCornerShape(percent = 50))
                .padding(
                    horizontal = WhatsNewViewMetrics.badgeHorizontalPadding.dp,
                    vertical = WhatsNewViewMetrics.badgeVerticalPadding.dp,
                ),
        )
    }
}

@Composable
private fun RowIcon(icon: WhatsNewIcon, tint: Color) {
    val vector = remember(icon) {
        ImageVector.Builder(
            defaultWidth = WhatsNewViewMetrics.iconSize.dp,
            defaultHeight = WhatsNewViewMetrics.iconSize.dp,
            viewportWidth = icon.viewportWidth,
            viewportHeight = icon.viewportHeight,
        ).apply {
            icon.pathData.forEach { addPath(addPathNodes(it), fill = SolidColor(Color.Black)) }
        }.build()
    }
    // Decoration: the row's title says it (iOS `accessibilityHidden`).
    Image(
        painter = rememberVectorPainter(vector),
        contentDescription = null,
        colorFilter = ColorFilter.tint(tint),
        modifier = Modifier.size(WhatsNewViewMetrics.iconSize.dp).padding(top = 1.dp),
    )
}
