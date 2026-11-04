package com.munshi_ai.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.munshi_ai.ui.theme.extra

/** The standard card: white (or dark) surface, soft corners and a very light shadow. */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    val elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    val shape = RoundedCornerShape(16.dp)
    if (onClick != null) {
        Card(onClick = onClick, modifier = modifier, shape = shape, colors = colors, elevation = elevation) {
            Column(content = content)
        }
    } else {
        Card(modifier = modifier, shape = shape, colors = colors, elevation = elevation) {
            Column(content = content)
        }
    }
}

/** A number with a title and a short caption, used for the dashboard and report summaries. */
@Composable
fun StatCard(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    caption: String? = null,
    icon: ImageVector? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
    tintContainer: Color = MaterialTheme.colorScheme.primaryContainer,
    onClick: (() -> Unit)? = null,
) {
    SurfaceCard(modifier = modifier, onClick = onClick) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(tintContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (caption != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = caption,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

enum class ChipKind { SUCCESS, WARNING, ERROR, INFO, NEUTRAL }

/** A small status label. The text always carries the meaning; the colour only supports it. */
@Composable
fun StatusChip(text: String, kind: ChipKind, modifier: Modifier = Modifier) {
    val extra = MaterialTheme.extra
    val scheme = MaterialTheme.colorScheme
    val background: Color
    val foreground: Color
    when (kind) {
        ChipKind.SUCCESS -> {
            background = extra.successContainer
            foreground = extra.onSuccessContainer
        }
        ChipKind.WARNING -> {
            background = extra.warningContainer
            foreground = extra.onWarningContainer
        }
        ChipKind.ERROR -> {
            background = scheme.errorContainer
            foreground = scheme.onErrorContainer
        }
        ChipKind.INFO -> {
            background = extra.infoContainer
            foreground = extra.onInfoContainer
        }
        ChipKind.NEUTRAL -> {
            background = scheme.surfaceVariant
            foreground = scheme.onSurfaceVariant
        }
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            color = foreground,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** A coloured notice box with an icon-free, text-first message (warnings, tips, "not connected" notes). */
@Composable
fun NoticeCard(
    message: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    kind: ChipKind = ChipKind.INFO,
) {
    val extra = MaterialTheme.extra
    val scheme = MaterialTheme.colorScheme
    val background = when (kind) {
        ChipKind.SUCCESS -> extra.successContainer
        ChipKind.WARNING -> extra.warningContainer
        ChipKind.ERROR -> scheme.errorContainer
        ChipKind.INFO -> extra.infoContainer
        ChipKind.NEUTRAL -> scheme.surfaceVariant
    }
    val foreground = when (kind) {
        ChipKind.SUCCESS -> extra.onSuccessContainer
        ChipKind.WARNING -> extra.onWarningContainer
        ChipKind.ERROR -> scheme.onErrorContainer
        ChipKind.INFO -> extra.onInfoContainer
        ChipKind.NEUTRAL -> scheme.onSurfaceVariant
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(background)
            .padding(14.dp),
    ) {
        if (title != null) {
            Text(title, color = foreground, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
        }
        Text(message, color = foreground, style = MaterialTheme.typography.bodyMedium)
    }
}
