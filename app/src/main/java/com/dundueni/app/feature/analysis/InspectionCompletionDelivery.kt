package com.dundueni.app.feature.analysis

import androidx.lifecycle.Lifecycle

internal enum class InspectionCompletionTarget { FOREGROUND, OVERLAY }

internal fun inspectionCompletionTarget(
    visibility: Lifecycle.State,
    movingToBackground: Boolean,
): InspectionCompletionTarget? = when (visibility) {
    Lifecycle.State.RESUMED -> if (movingToBackground) null else InspectionCompletionTarget.FOREGROUND
    Lifecycle.State.CREATED -> InspectionCompletionTarget.OVERLAY
    else -> null
}

/** Main-thread bookkeeping retained with the inspection ViewModel. */
class InspectionCompletionDelivery {
    private val delivered = mutableSetOf<String>()
    fun isDelivered(id: String): Boolean = id in delivered
    fun claim(id: String): Boolean = delivered.add(id)

    /** Check, show and commit in the same main-thread turn. A failed show leaves the result available. */
    fun deliver(id: String, show: () -> Boolean): Boolean =
        !isDelivered(id) && show() && claim(id)
}
