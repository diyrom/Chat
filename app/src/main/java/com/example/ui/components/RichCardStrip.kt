package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.browser.WebFetchHelper
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class RichCardItem(
    val title: String,
    val tag: String = "",
    val rating: String = "",
    val desc: String = "",
    val url: String = "",
    val action: String = ""
)

data class RichCardGroup(
    val type: String,
    val items: List<RichCardItem>
)

private const val MAX_RICH_CARDS = 8

fun buildSafeCardFallbackUrl(type: String, title: String): String {
    val encoded = URLEncoder.encode(title.trim(), Charsets.UTF_8.name())
    return when (type.lowercase()) {
        "movie", "film", "tv", "show" -> "https://www.maoyan.com/query?kw=$encoded"
        else -> "https://www.bing.com/search?q=$encoded"
    }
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
 * Strictly enforces http:// or https:// URLs via [WebFetchHelper.isSafeHttpUrl],
 * falling back to safe 猫眼/Bing search links if omitted or unsafe.
 */
fun parseRichCardGroup(rawJson: String): RichCardGroup? {
    val trimmed = rawJson.trim()
    if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return null
    return runCatching {
        val type: String
        val arr: JSONArray
        if (trimmed.startsWith("[")) {
            type = "web"
            arr = JSONArray(trimmed)
        } else {
            val obj = JSONObject(trimmed)
            type = obj.optString("type").trim().lowercase().ifBlank { "web" }
            arr = obj.optJSONArray("items") ?: obj.optJSONArray("cards") ?: return@runCatching null
        }
        val items = buildList {
            for (idx in 0 until arr.length().coerceAtMost(MAX_RICH_CARDS)) {
                val itemObj = arr.optJSONObject(idx) ?: continue
                val title = itemObj.optString("title").trim()
                if (title.isBlank()) continue
                val tag = itemObj.optString("tag").ifBlank { itemObj.optString("subtitle") }.trim()
                val rating = itemObj.optString("rating").ifBlank { itemObj.optString("score") }.trim()
                val desc = itemObj.optString("desc").ifBlank { itemObj.optString("description") }.trim()
                val rawUrl = itemObj.optString("url").ifBlank { itemObj.optString("link") }.trim()
                val safeUrl = if (rawUrl.isNotBlank() && WebFetchHelper.isSafeHttpUrl(rawUrl)) {
                    rawUrl
                } else {
                    buildSafeCardFallbackUrl(type, title)
                }
                val action = itemObj.optString("action").trim().ifBlank { defaultActionLabel(type) }
                add(
                    RichCardItem(
                        title = title,
                        tag = tag,
                        rating = rating,
                        desc = desc,
                        url = safeUrl,
                        action = action
                    )
                )
            }
        }
        if (items.isEmpty()) null else RichCardGroup(type = type, items = items)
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

@Composable
fun RichCardStrip(
    group: RichCardGroup,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val (icon, categoryLabel) = categoryBadge(group.type)
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(group.items) { idx, item ->
            RichCardTile(
                item = item,
                icon = icon,
                categoryLabel = categoryLabel,
                onClick = {
                    if (WebFetchHelper.isSafeHttpUrl(item.url)) {
                        onOpenUrl(item.url)
                    }
                },
                modifier = Modifier.testTag("rich_card_item_$idx")
            )
        }
    }
}

@Composable
private fun RichCardTile(
    item: RichCardItem,
    icon: ImageVector,
    categoryLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ratingBg = Color(0xFFFFB300).copy(alpha = 0.16f)
    val ratingFg = Color(0xFFD97706)

    Surface(
        modifier = modifier
            .width(232.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = categoryLabel,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Text(
                        text = categoryLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }

                if (item.rating.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = ratingBg
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = "评分",
                                tint = ratingFg,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = item.rating,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ratingFg,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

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
                    lineHeight = 17.sp
                )
            } else {
                Spacer(Modifier.height(4.dp))
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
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
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}
