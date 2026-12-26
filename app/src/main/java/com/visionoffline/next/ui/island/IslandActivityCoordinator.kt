package com.visionoffline.next.ui.island

/**
 * Pure-Kotlin state machine coordinating Dynamic Island presentation,
 * prioritization, split live activities (primary pill + secondary bubble),
 * and gesture interaction rules.
 *
 * Works strictly on top of existing [com.visionoffline.next.notification.NotificationEventStore]
 * without duplicating notification storage.
 */
enum class IslandActivityType {
    IDLE,
    NOTIF,
    MEDIA,
    TIMER,
    DASHBOARD,
    STACKED
}

enum class SwipeDirection {
    LEFT,
    RIGHT,
    UP
}

sealed class InteractionEffect {
    data object None : InteractionEffect()
    data class OpenActivity(val type: IslandActivityType) : InteractionEffect()
    data class ExpandActivity(val type: IslandActivityType) : InteractionEffect()
    data object Collapse : InteractionEffect()
    data class StateChanged(val state: IslandState) : InteractionEffect()
}

data class ActiveActivitiesSnapshot(
    val hasNotification: Boolean = false,
    val notificationKey: String? = null,
    val hasMedia: Boolean = false,
    val isMediaPlaying: Boolean = false,
    val hasTimer: Boolean = false,
    val isTimerRunning: Boolean = false
)

data class IslandState(
    val primary: IslandActivityType = IslandActivityType.IDLE,
    val secondary: IslandActivityType? = null,
    val isExpanded: Boolean = false,
    val expandedActivity: IslandActivityType? = null,
    val activeNotificationKey: String? = null,
    val userPreferredLiveActivity: IslandActivityType? = null
) {
    val isSplit: Boolean get() = !isExpanded && secondary != null
}

class IslandActivityCoordinator {
    var state: IslandState = IslandState()
        private set

    /**
     * Reconciles current island state when underlying activities change.
     *
     * Rules:
     * - Persistent live activities (TIMER, MEDIA) are never permanently replaced
     *   by a temporary notification banner.
     * - When both TIMER and MEDIA exist, one occupies primary and the other
     *   occupies the compact secondary bubble.
     * - When expanded, updates keep the panel open unless the expanded live
     *   activity itself disappeared.
     */
    fun syncWith(snapshot: ActiveActivitiesSnapshot): IslandState {
        val livePool = buildLivePool(snapshot)

        val currentNotifKey = if (snapshot.hasNotification) {
            state.activeNotificationKey?.takeIf { it == snapshot.notificationKey }
                ?: snapshot.notificationKey
        } else {
            null
        }

        // Preserve user preference only if that activity is still alive
        val preferred = state.userPreferredLiveActivity?.takeIf { it in livePool }

        if (state.isExpanded) {
            val targetExpanded = when (state.expandedActivity) {
                IslandActivityType.DASHBOARD, IslandActivityType.STACKED -> state.expandedActivity
                IslandActivityType.TIMER -> if (snapshot.hasTimer) IslandActivityType.TIMER else fallbackResting(livePool, preferred).first
                IslandActivityType.MEDIA -> if (snapshot.hasMedia) IslandActivityType.MEDIA else fallbackResting(livePool, preferred).first
                IslandActivityType.NOTIF -> if (snapshot.hasNotification) IslandActivityType.NOTIF else fallbackResting(livePool, preferred).first
                else -> IslandActivityType.DASHBOARD
            }
            val shouldStayExpanded = targetExpanded != IslandActivityType.IDLE
            state = if (shouldStayExpanded) {
                state.copy(
                    primary = targetExpanded ?: IslandActivityType.DASHBOARD,
                    secondary = null,
                    isExpanded = true,
                    expandedActivity = targetExpanded,
                    activeNotificationKey = currentNotifKey,
                    userPreferredLiveActivity = preferred
                )
            } else {
                IslandState(
                    primary = IslandActivityType.IDLE,
                    secondary = null,
                    isExpanded = false,
                    expandedActivity = null,
                    activeNotificationKey = null,
                    userPreferredLiveActivity = null
                )
            }
            return state
        }

        // If a transient notification banner is currently showing and still valid
        if (state.primary == IslandActivityType.NOTIF && currentNotifKey != null) {
            val secondary = pickHighestPriority(livePool, preferred)
            state = state.copy(
                primary = IslandActivityType.NOTIF,
                secondary = secondary,
                activeNotificationKey = currentNotifKey,
                userPreferredLiveActivity = preferred
            )
            return state
        }

        val (restingPrimary, restingSecondary) = fallbackResting(livePool, preferred)
        state = state.copy(
            primary = restingPrimary,
            secondary = restingSecondary,
            isExpanded = false,
            expandedActivity = null,
            activeNotificationKey = null,
            userPreferredLiveActivity = preferred
        )
        return state
    }

    /**
     * Shows a newly posted notification temporarily while preserving ongoing
     * live activity in the secondary bubble (when not currently in an expanded panel).
     */
    fun onIncomingNotification(
        notificationKey: String,
        snapshot: ActiveActivitiesSnapshot
    ): IslandState {
        val livePool = buildLivePool(snapshot)
        val preferred = state.userPreferredLiveActivity?.takeIf { it in livePool }

        if (state.isExpanded) {
            state = state.copy(activeNotificationKey = notificationKey)
            return state
        }

        val secondary = pickHighestPriority(livePool, preferred)
        state = IslandState(
            primary = IslandActivityType.NOTIF,
            secondary = secondary,
            isExpanded = false,
            expandedActivity = null,
            activeNotificationKey = notificationKey,
            userPreferredLiveActivity = preferred
        )
        return state
    }

    /**
     * Dismisses the transient notification banner and restores resting live activities.
     */
    fun onNotificationTimeoutOrDismiss(snapshot: ActiveActivitiesSnapshot): IslandState {
        if (state.primary == IslandActivityType.NOTIF) {
            val livePool = buildLivePool(snapshot)
            val preferred = state.userPreferredLiveActivity?.takeIf { it in livePool }
            val (restingPrimary, restingSecondary) = fallbackResting(livePool, preferred)
            state = IslandState(
                primary = restingPrimary,
                secondary = restingSecondary,
                isExpanded = false,
                expandedActivity = null,
                activeNotificationKey = null,
                userPreferredLiveActivity = preferred
            )
        }
        return state
    }

    /**
     * Single-tap interaction on the main pill.
     * - When [tapToExpand] is `false` (iOS default): opens the related app/activity
     *   (or opens Dashboard/Stacked if idle).
     * - When [tapToExpand] is `true` (Nexa legacy mode): expands the panel.
     */
    fun onPrimarySingleTap(
        tapToExpand: Boolean,
        snapshot: ActiveActivitiesSnapshot
    ): InteractionEffect {
        if (state.isExpanded) {
            return InteractionEffect.None
        }

        return when (state.primary) {
            IslandActivityType.IDLE -> {
                val target = if (snapshot.hasNotification) {
                    IslandActivityType.STACKED
                } else {
                    IslandActivityType.DASHBOARD
                }
                expandTo(target)
                InteractionEffect.ExpandActivity(target)
            }
            IslandActivityType.NOTIF -> {
                if (tapToExpand) {
                    expandTo(IslandActivityType.STACKED)
                    InteractionEffect.ExpandActivity(IslandActivityType.STACKED)
                } else {
                    InteractionEffect.OpenActivity(IslandActivityType.NOTIF)
                }
            }
            IslandActivityType.MEDIA -> {
                if (tapToExpand) {
                    expandTo(IslandActivityType.MEDIA)
                    InteractionEffect.ExpandActivity(IslandActivityType.MEDIA)
                } else {
                    InteractionEffect.OpenActivity(IslandActivityType.MEDIA)
                }
            }
            IslandActivityType.TIMER -> {
                if (tapToExpand) {
                    expandTo(IslandActivityType.TIMER)
                    InteractionEffect.ExpandActivity(IslandActivityType.TIMER)
                } else {
                    InteractionEffect.OpenActivity(IslandActivityType.TIMER)
                }
            }
            IslandActivityType.DASHBOARD, IslandActivityType.STACKED -> InteractionEffect.None
        }
    }

    /**
     * Long-press expands the currently focused activity (iOS default behavior),
     * or collapses if already expanded.
     */
    fun onLongPress(snapshot: ActiveActivitiesSnapshot): InteractionEffect {
        if (state.isExpanded) {
            collapse(snapshot)
            return InteractionEffect.Collapse
        }
        val target = when (state.primary) {
            IslandActivityType.MEDIA -> IslandActivityType.MEDIA
            IslandActivityType.TIMER -> IslandActivityType.TIMER
            IslandActivityType.NOTIF -> IslandActivityType.NOTIF
            IslandActivityType.IDLE -> if (snapshot.hasNotification) {
                IslandActivityType.STACKED
            } else {
                IslandActivityType.DASHBOARD
            }
            IslandActivityType.DASHBOARD -> IslandActivityType.DASHBOARD
            IslandActivityType.STACKED -> IslandActivityType.STACKED
        }
        expandTo(target)
        return InteractionEffect.ExpandActivity(target)
    }

    /**
     * Single tap on the compact secondary bubble in split mode.
     * Swaps it into the primary position or opens/expands it cleanly.
     */
    fun onSecondaryTap(
        tapToExpand: Boolean,
        snapshot: ActiveActivitiesSnapshot
    ): InteractionEffect {
        val secondary = state.secondary ?: return InteractionEffect.None
        if (tapToExpand) {
            state = state.copy(userPreferredLiveActivity = secondary)
            expandTo(secondary)
            return InteractionEffect.ExpandActivity(secondary)
        }
        return if (state.primary == IslandActivityType.NOTIF) {
            // Promote the live activity ahead of transient notification
            val livePool = buildLivePool(snapshot)
            val newSecondary = livePool.firstOrNull { it != secondary }
            state = IslandState(
                primary = secondary,
                secondary = newSecondary,
                isExpanded = false,
                expandedActivity = null,
                activeNotificationKey = state.activeNotificationKey,
                userPreferredLiveActivity = secondary
            )
            InteractionEffect.StateChanged(state)
        } else {
            // Swap primary and secondary smoothly
            val oldPrimary = state.primary
            state = state.copy(
                primary = secondary,
                secondary = oldPrimary,
                userPreferredLiveActivity = secondary
            )
            InteractionEffect.StateChanged(state)
        }
    }

    fun onSecondaryLongPress(): InteractionEffect {
        val secondary = state.secondary ?: return InteractionEffect.None
        state = state.copy(userPreferredLiveActivity = secondary)
        expandTo(secondary)
        return InteractionEffect.ExpandActivity(secondary)
    }

    /**
     * Horizontal swipe switches between active live activities (compact mode) or
     * cycles Dashboard / Stacked / live activity panels (expanded mode).
     * Vertical swipe UP collapses an expanded panel.
     */
    fun onSwipe(
        direction: SwipeDirection,
        snapshot: ActiveActivitiesSnapshot
    ): InteractionEffect {
        if (direction == SwipeDirection.UP && state.isExpanded) {
            collapse(snapshot)
            return InteractionEffect.Collapse
        }

        if (state.isExpanded) {
            val cycle = buildList {
                if (snapshot.hasTimer) add(IslandActivityType.TIMER)
                if (snapshot.hasMedia) add(IslandActivityType.MEDIA)
                add(IslandActivityType.DASHBOARD)
                add(IslandActivityType.STACKED)
            }.distinct()
            if (cycle.size <= 1) return InteractionEffect.None
            val currentIdx = cycle.indexOf(state.expandedActivity).coerceAtLeast(0)
            val step = if (direction == SwipeDirection.LEFT) 1 else -1
            val next = cycle[(currentIdx + step + cycle.size) % cycle.size]
            state = state.copy(
                primary = next,
                expandedActivity = next,
                userPreferredLiveActivity = if (next == IslandActivityType.TIMER || next == IslandActivityType.MEDIA) {
                    next
                } else {
                    state.userPreferredLiveActivity
                }
            )
            return InteractionEffect.StateChanged(state)
        }

        // Compact mode: swipe swaps primary <-> secondary live activities
        val livePool = buildLivePool(snapshot)
        if (state.primary == IslandActivityType.NOTIF) {
            // Dismiss transient notification on horizontal swipe
            return if (livePool.isNotEmpty()) {
                val (restingPrimary, restingSecondary) = fallbackResting(livePool, state.userPreferredLiveActivity)
                state = IslandState(
                    primary = restingPrimary,
                    secondary = restingSecondary,
                    isExpanded = false,
                    expandedActivity = null,
                    activeNotificationKey = null,
                    userPreferredLiveActivity = state.userPreferredLiveActivity
                )
                InteractionEffect.StateChanged(state)
            } else {
                state = IslandState()
                InteractionEffect.StateChanged(state)
            }
        }

        val secondary = state.secondary ?: return InteractionEffect.None
        val oldPrimary = state.primary
        state = state.copy(
            primary = secondary,
            secondary = oldPrimary,
            userPreferredLiveActivity = secondary
        )
        return InteractionEffect.StateChanged(state)
    }

    fun expandTo(target: IslandActivityType) {
        state = state.copy(
            primary = target,
            secondary = null,
            isExpanded = true,
            expandedActivity = target,
            userPreferredLiveActivity = if (target == IslandActivityType.TIMER || target == IslandActivityType.MEDIA) {
                target
            } else {
                state.userPreferredLiveActivity
            }
        )
    }

    fun collapse(snapshot: ActiveActivitiesSnapshot): IslandState {
        val livePool = buildLivePool(snapshot)
        val preferred = state.userPreferredLiveActivity?.takeIf { it in livePool }
        val (restingPrimary, restingSecondary) = fallbackResting(livePool, preferred)
        state = IslandState(
            primary = restingPrimary,
            secondary = restingSecondary,
            isExpanded = false,
            expandedActivity = null,
            activeNotificationKey = null,
            userPreferredLiveActivity = preferred
        )
        return state
    }

    private fun buildLivePool(snapshot: ActiveActivitiesSnapshot): List<IslandActivityType> {
        val pool = mutableListOf<IslandActivityType>()
        if (snapshot.hasTimer && snapshot.isTimerRunning) pool.add(IslandActivityType.TIMER)
        if (snapshot.hasMedia && snapshot.isMediaPlaying) pool.add(IslandActivityType.MEDIA)
        if (snapshot.hasTimer && !snapshot.isTimerRunning) pool.add(IslandActivityType.TIMER)
        if (snapshot.hasMedia && !snapshot.isMediaPlaying) pool.add(IslandActivityType.MEDIA)
        return pool.distinct()
    }

    private fun pickHighestPriority(
        livePool: List<IslandActivityType>,
        preferred: IslandActivityType?
    ): IslandActivityType? {
        if (livePool.isEmpty()) return null
        return if (preferred != null && preferred in livePool) preferred else livePool.first()
    }

    private fun fallbackResting(
        livePool: List<IslandActivityType>,
        preferred: IslandActivityType?
    ): Pair<IslandActivityType, IslandActivityType?> {
        if (livePool.isEmpty()) return IslandActivityType.IDLE to null
        val primary = pickHighestPriority(livePool, preferred) ?: IslandActivityType.IDLE
        val secondary = livePool.firstOrNull { it != primary }
        return primary to secondary
    }
}
