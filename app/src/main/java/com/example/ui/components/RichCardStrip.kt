package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.browser.WebFetchConfig
import com.example.browser.WebFetchHelper
import com.example.browser.WebImageSearchHelper
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class RichCardItem(
    val title: String,
    val tag: String = "",
    val rating: String = "",
    val recommendIndex: String = "",
    val desc: String = "",
    val url: String = "",
    val imageUrl: String = "",
    val imageQuery: String = "",
    val action: String = ""
)

data class RichCardMoreItem(
    val title: String,
    val tag: String = "",
    val rating: String = "",
    val url: String = ""
)

data class RichCardGroup(
    val type: String,
    val items: List<RichCardItem>,
    val more: List<RichCardMoreItem> = emptyList()
)

private const val MAX_PRIMARY_CARDS = 4
private const val MAX_TOTAL_PARSED = 8
private const val MAX_MORE_ITEMS = 6

fun buildSafeCardFallbackUrl(type: String, title: String): String {
    val encoded = URLEncoder.encode(title.trim(), Charsets.UTF_8.name())
    return when (type.lowercase()) {
        "movie", "film", "tv", "show" -> "https://www.maoyan.com/query?kw=$encoded"
        else -> "https://www.bing.com/search?q=$encoded"
    }
}

/**
 * Computes a clean display recommendation index (e.g. "94%") from an explicit field
 * or a numeric rating ("8.7" / "8.7/10" / "4.6/5"). Returns blank when unavailable.
 */
fun deriveRecommendIndexLabel(explicitIndex: String, rating: String): String {
    val cleanExp = explicitIndex.trim()
    if (cleanExp.isNotBlank()) {
        return if (cleanExp.contains("%") || cleanExp.contains("指数")) cleanExp else "$cleanExp%"
    }
    val numMatch = Regex("""(\d+(?:\.\d+)?)""").find(rating.trim()) ?: return ""
    val num = numMatch.groupValues[1].toDoubleOrNull() ?: return ""
    val pct = when {
        rating.contains("/5") || (num in 0.1..5.0 && !rating.contains("/10")) -> (num / 5.0 * 100.0)
        num in 0.1..10.0 -> (num / 10.0 * 100.0)
        num in 10.1..100.0 -> num
        else -> return ""
    }
    return "${kotlin.math.round(pct).toInt().coerceIn(1, 100)}%"
}

private fun defaultActionLabel(type: String): String = when (type.lowercase()) {
    "movie", "film", "tv", "show" -> "去猫眼看评分"
    "product", "shop", "buy" -> "查看详情"
    "place", "food", "restaurant", "travel" -> "查看地点"
    "news", "article" -> "阅读原文"
    "app", "tool", "software" -> "访问官网"
    else -> "打开查看"
}

private fun categoryBadge(type: String): Pair<ImageVector, String> = when (type.lowercase()) {
    "movie", "film", "tv", "show" -> Icons.Rounded.Movie to "影视"
    "product", "shop", "buy" -> Icons.Rounded.ShoppingBag to "好物"
    "place", "food", "restaurant", "travel" -> Icons.Rounded.Place to "地点"
    "news", "article" -> Icons.Rounded.Newspaper to "资讯"
    "app", "tool", "software" -> Icons.Rounded.Apps to "应用"
    else -> Icons.Rounded.Language to "网页"
}

/**
 * Parses an ```omnicard JSON block into a validated [RichCardGroup].
 * Strictly enforces http:// or https:// URLs for both links and images via [WebFetchHelper.isSafeHttpUrl].
 * Keeps up to 4 main square-image cards and moves overflow items (plus explicit `more`)
 * into the compact image-free recommendation chips below.
 */
fun parseRichCardGroup(rawJson: String): RichCardGroup? {
    val trimmed = rawJson.trim()
    if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return null
    return runCatching {
        val type: String
        val arr: JSONArray
        val explicitMoreArr: JSONArray?
        if (trimmed.startsWith("[")) {
            type = "web"
            arr = JSONArray(trimmed)
            explicitMoreArr = null
        } else {
            val obj = JSONObject(trimmed)
            type = obj.optString("type").trim().lowercase().ifBlank { "web" }
            arr = obj.optJSONArray("items") ?: obj.optJSONArray("cards") ?: return@runCatching null
            explicitMoreArr = obj.optJSONArray("more")
        }

        val parsedItems = buildList {
            for (idx in 0 until arr.length().coerceAtMost(MAX_TOTAL_PARSED)) {
                val itemObj = arr.optJSONObject(idx) ?: continue
                val title = itemObj.optString("title").trim()
                if (title.isBlank()) continue
                val tag = itemObj.optString("tag").ifBlank { itemObj.optString("subtitle") }.trim()
                val rating = itemObj.optString("rating").ifBlank { itemObj.optString("score") }.trim()
                val recRaw = itemObj.optString("recommendIndex")
                    .ifBlank { itemObj.optString("recommend_index") }
                    .ifBlank { itemObj.optString("index") }
                    .trim()
                val recommendIndex = deriveRecommendIndexLabel(recRaw, rating)
                val desc = itemObj.optString("desc").ifBlank { itemObj.optString("description") }.trim()
                val rawUrl = itemObj.optString("url").ifBlank { itemObj.optString("link") }.trim()
                val safeUrl = if (rawUrl.isNotBlank() && WebFetchHelper.isSafeHttpUrl(rawUrl)) {
                    rawUrl
                } else {
                    buildSafeCardFallbackUrl(type, title)
                }
                val rawImage = itemObj.optString("image")
                    .ifBlank { itemObj.optString("imageUrl") }
                    .ifBlank { itemObj.optString("poster") }
                    .trim()
                val safeImage = rawImage.takeIf { it.isNotBlank() && WebFetchHelper.isSafeHttpUrl(it) }.orEmpty()
                val imageQuery = itemObj.optString("imageQuery")
                    .ifBlank { itemObj.optString("image_query") }
                    .trim()
                val action = itemObj.optString("action").trim().ifBlank { defaultActionLabel(type) }
                add(
                    RichCardItem(
                        title = title,
                        tag = tag,
                        rating = rating,
                        recommendIndex = recommendIndex,
                        desc = desc,
                        url = safeUrl,
                        imageUrl = safeImage,
                        imageQuery = imageQuery,
                        action = action
                    )
                )
            }
        }
        if (parsedItems.isEmpty()) return@runCatching null

        val primary = parsedItems.take(MAX_PRIMARY_CARDS)
        val overflowMore = parsedItems.drop(MAX_PRIMARY_CARDS).map {
            RichCardMoreItem(title = it.title, tag = it.tag, rating = it.rating, url = it.url)
        }
        val explicitMore = buildList {
            if (explicitMoreArr != null) {
                for (i in 0 until explicitMoreArr.length().coerceAtMost(MAX_MORE_ITEMS)) {
                    val mObj = explicitMoreArr.optJSONObject(i) ?: continue
                    val title = mObj.optString("title").trim()
                    if (title.isBlank()) continue
                    val tag = mObj.optString("tag").ifBlank { mObj.optString("reason") }.trim()
                    val rating = mObj.optString("rating").ifBlank { mObj.optString("score") }.trim()
                    val rawUrl = mObj.optString("url").ifBlank { mObj.optString("link") }.trim()
                    val safeUrl = if (rawUrl.isNotBlank() && WebFetchHelper.isSafeHttpUrl(rawUrl)) {
                        rawUrl
                    } else {
                        buildSafeCardFallbackUrl(type, title)
                    }
                    add(RichCardMoreItem(title = title, tag = tag, rating = rating, url = safeUrl))
                }
            }
        }
        val moreCombined = (overflowMore + explicitMore).take(MAX_MORE_ITEMS)
        RichCardGroup(type = type, items = primary, more = moreCombined)
    }.getOrNull()
}

@Composable
fun RichCardLoadingPlaceholder(
    label: String = "正在生成推荐卡片…",
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RichCardStrip(
    group: RichCardGroup,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
    imageFetchConfig: WebFetchConfig = WebFetchConfig()
) {
    val (icon, categoryLabel) = categoryBadge(group.type)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            itemsIndexed(group.items) { idx, item ->
                RichCardTile(
                    item = item,
                    type = group.type,
                    icon = icon,
                    categoryLabel = categoryLabel,
                    imageFetchConfig = imageFetchConfig,
                    onClick = {
                        if (WebFetchHelper.isSafeHttpUrl(item.url)) {
                            onOpenUrl(item.url)
                        }
                    },
                    modifier = Modifier.testTag("rich_card_item_$idx")
                )
            }
        }

        if (group.more.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rich_card_more_section"),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "更多推荐",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    group.more.forEachIndexed { idx, extra ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    if (WebFetchHelper.isSafeHttpUrl(extra.url)) {
                                        onOpenUrl(extra.url)
                                    }
                                }
                                .testTag("rich_card_more_$idx")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = extra.title,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (extra.rating.isNotBlank()) {
                                    Text(
                                        text = "★${extra.rating}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color(0xFFD97706),
                                        maxLines = 1
                                    )
                                } else if (extra.tag.isNotBlank()) {
                                    Text(
                                        text = extra.tag,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RichCardTile(
    item: RichCardItem,
    type: String,
    icon: ImageVector,
    categoryLabel: String,
    imageFetchConfig: WebFetchConfig,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val ratingBadgeBg = Color(0xCC111827)
    val ratingStarColor = Color(0xFFFBBF24)

    var resolvedImageUrl by remember(item.title, item.imageUrl, item.imageQuery, type) {
        mutableStateOf(item.imageUrl.takeIf { WebFetchHelper.isSafeHttpUrl(it) })
    }
    var lookupFinished by remember(item.title, item.imageUrl, item.imageQuery, type) {
        mutableStateOf(resolvedImageUrl != null)
    }

    LaunchedEffect(item.title, item.imageUrl, item.imageQuery, type, imageFetchConfig.mode) {
        if (resolvedImageUrl == null) {
            val fetched = WebImageSearchHelper.resolveImageUrl(
                title = item.title,
                type = type,
                imageQuery = item.imageQuery,
                config = imageFetchConfig
            )
            if (fetched != null) {
                resolvedImageUrl = fetched
            }
            lookupFinished = true
        }
    }

    Surface(
        modifier = modifier
            .width(196.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        tonalElevation = 1.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Square poster / related image box with overlaid rating & recommendation index
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
                            )
                        )
                    )
            ) {
                val imgUrl = resolvedImageUrl
                if (!imgUrl.isNullOrBlank()) {
                    val req = remember(imgUrl) {
                        ImageRequest.Builder(context)
                            .data(imgUrl)
                            .addHeader("User-Agent", WebFetchHelper.MOBILE_CHROME_UA)
                            .crossfade(true)
                            .build()
                    }
                    SubcomposeAsyncImage(
                        model = req,
                        contentDescription = "${item.title} 封面图片",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        loading = {
                            PosterPlaceholder(icon = icon, categoryLabel = categoryLabel, loading = true)
                        },
                        error = {
                            PosterPlaceholder(icon = icon, categoryLabel = categoryLabel, loading = false)
                        }
                    )
                } else {
                    PosterPlaceholder(
                        icon = icon,
                        categoryLabel = categoryLabel,
                        loading = !lookupFinished
                    )
                }

                // Bottom gradient scrim for crisp overlaid badges
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f))
                            )
                        )
                )

                // Top-left category pill
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = ratingBadgeBg,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = categoryLabel,
                            tint = Color.White,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = categoryLabel,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }

                // Top-right numeric rating badge
                if (item.rating.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = ratingBadgeBg,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = "评分",
                                tint = ratingStarColor,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = item.rating,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = ratingStarColor,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Bottom-left recommendation index badge
                if (item.recommendIndex.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.TrendingUp,
                                contentDescription = "推荐指数",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = "推荐指数 ${item.recommendIndex}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (item.tag.isNotBlank()) {
                    Text(
                        text = item.tag,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (item.desc.isNotBlank()) {
                    Text(
                        text = item.desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 16.sp
                    )
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = item.action,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterPlaceholder(
    icon: ImageVector,
    categoryLabel: String,
    loading: Boolean
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = categoryLabel,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.size(34.dp)
                )
                Text(
                    text = categoryLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.65f)
                )
            }
        }
    }
}
