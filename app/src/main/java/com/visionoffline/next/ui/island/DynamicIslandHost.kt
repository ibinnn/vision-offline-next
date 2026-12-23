package com.visionoffline.next.ui.island

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.visionoffline.next.notification.NotificationChange
import com.visionoffline.next.notification.NotificationEvent
import com.visionoffline.next.notification.NotificationEventStore
import com.visionoffline.next.notification.NotificationUpdate

/**
 * In-app Dynamic Island presentation prototype.
 *
 * This is deliberately a Compose component, not an overlay window service yet.
 * It can be hosted in the app while overlay permission/lifecycle behavior is
 * implemented and tested independently.
 */
@Composable
fun DynamicIslandHost(
    modifier: Modifier = Modifier,
    onIslandClick: (NotificationEvent) -> Unit = {}
) {
    var latest by remember { mutableStateOf<NotificationEvent?>(null) }
    var expanded by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        latest = NotificationEventStore.activeSnapshot().lastOrNull()
        val observer = NotificationEventStore.Observer { update: NotificationUpdate ->
            when (update.change) {
                NotificationChange.POSTED -> latest = update.event
                NotificationChange.REMOVED -> {
                    if (latest?.key == update.event.key) {
                        latest = NotificationEventStore.activeSnapshot().lastOrNull()
                        expanded = false
                    }
                }
            }
        }
        NotificationEventStore.addObserver(observer)
        onDispose { NotificationEventStore.removeObserver(observer) }
    }

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter
    ) {
        AnimatedVisibility(
            visible = latest != null,
            enter = fadeIn(spring(stiffness = 500f)),
            exit = fadeOut(spring(stiffness = 500f))
        ) {
            latest?.let { event ->
                NotificationIsland(
                    event = event,
                    expanded = expanded,
                    onClick = {
                        expanded = !expanded
                        onIslandClick(event)
                    }
                )
            }
        }
    }
}

@Composable
private fun NotificationIsland(
    event: NotificationEvent,
    expanded: Boolean,
    onClick: () -> Unit
) {
    val horizontalPadding by animateDpAsState(
        targetValue = if (expanded) 18.dp else 16.dp,
        animationSpec = spring(stiffness = 520f),
        label = "islandHorizontalPadding"
    )

    Surface(
        modifier = Modifier
            .padding(top = 8.dp)
            .fillMaxWidth(0.78f)
            .clip(RoundedCornerShape(if (expanded) 28.dp else 24.dp))
            .clickable(onClick = onClick)
            .animateContentSize(spring(stiffness = 450f)),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(if (expanded) 28.dp else 24.dp),
        shadowElevation = 8.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = horizontalPadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = event.title ?: event.packageName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!expanded) {
                        event.text?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Text(
                    text = if (expanded) "−" else "+",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    event.text?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 5,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = event.packageName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
