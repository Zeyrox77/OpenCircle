package org.opencircle.members

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import org.opencircle.core.model.CircleMember

/**
 * Renders a member's real profile picture via Coil with an instant initials fallback
 * and a color-coded status ring (charging, driving, low battery, or member accent).
 */
@Composable
fun MemberAvatar(
    member: CircleMember,
    size: Dp = 48.dp,
    showStatusRing: Boolean = true,
    modifier: Modifier = Modifier
) {
    val accent = runCatching { Color(android.graphics.Color.parseColor(member.avatarColorHex)) }
        .getOrDefault(MaterialTheme.colorScheme.primary)
    val ringColor = when {
        member.isCharging -> Color(0xFF059669)
        member.location?.isDriving == true -> Color(0xFF2563EB)
        (member.batteryPercent ?: 100) <= 20 -> MaterialTheme.colorScheme.error
        else -> accent
    }
    val context = LocalContext.current

    Box(
        modifier = modifier
            .size(size)
            .then(
                if (showStatusRing) {
                    Modifier
                        .border(width = 2.5.dp, color = ringColor, shape = CircleShape)
                        .padding(3.dp)
                } else {
                    Modifier
                }
            )
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.2f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = member.initials,
            color = accent,
            fontWeight = FontWeight.Bold,
            style = if (size >= 56.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall
        )
        val url = member.avatarUrl
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(url)
                    .crossfade(true)
                    .build(),
                contentDescription = "${member.displayName} profile photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            )
        }
    }
}
