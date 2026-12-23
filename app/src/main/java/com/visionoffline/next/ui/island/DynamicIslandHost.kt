package com.visionoffline.next.ui.island

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.visionoffline.next.notification.NotificationChange
import com.visionoffline.next.notification.NotificationEvent
import com.visionoffline.next.notification.NotificationEventStore
import com.visionoffline.next.notification.NotificationUpdate
import kotlinx.coroutines.delay

/**
 * In-app preview mirrors the external overlay: black capsule, spring entrance,
 * tap-to-expand and the same five-second auto-dismiss behavior.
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
                NotificationChange.POSTED -> {
                    latest = update.event
                    expanded = false
                }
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

    LaunchedEffect(latest?.key, expanded) {
        if (latest != null) {
            delay(5_000)
            latest = null
            expanded = false
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AnimatedVisibility(
            visible = latest != null,
            enter = fadeIn(tween(180)) + scaleIn(
                initialScale = 0.86f,
                animationSpec = spring(stiffness = 520f)
            ),
            exit = fadeOut(tween(160)) + scaleOut(
                targetScale = 0.88f,
                animationSpec = spring(stiffness = 520f)
            )
        ) {
            latest?.let { event ->
                val title = event.title?.takeIf { it.isNotBlank() } ?: event.packageName
                val body = event.text?.takeIf { it.isNotBlank() }
                Surface(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .widthIn(min = 164.dp, max = 280.dp)
                        .clickable {
                            expanded = !expanded
                            onIslandClick(event)
                        }
                        .animateContentSize(spring(stiffness = 480f)),
                    color = Color.Black,
                    contentColor = Color.White,
                    shape = RoundedCornerShape(50),
                    shadowElevation = 8.dp
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (!expanded && body != null) "$title · $body" else title,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = if (expanded) 2 else 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (expanded && body != null) {
                            Text(
                                text = body,
                                color = Color.White,
                                fontSize = 12.sp,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
