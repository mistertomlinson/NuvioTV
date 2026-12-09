package com.nuvio.tv.ui.screens.home

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember

@Composable
internal fun rememberProjectivyHeldSemanticsAllowed(
    context: Context
): Boolean {
    val optedOut = remember(context) {
        context.getExternalFilesDir("diagnostics")
            ?.resolve("disable-held-semantics-optimization.enabled")
            ?.isFile == true
    }
    val eligible = remember(context) { mutableStateOf(false) }

    DisposableEffect(context, optedOut) {
        val manager = context.getSystemService(
            AccessibilityManager::class.java
        )

        val cleanup =
            if (!optedOut && manager != null &&
                Build.VERSION.SDK_INT >= 33
            ) {
                observeProjectivyAccessibility(manager) {
                    eligible.value = it
                }
            } else {
                eligible.value = false
                null
            }

        onDispose { cleanup?.invoke() }
    }

    return eligible.value
}

@RequiresApi(33)
private fun observeProjectivyAccessibility(
    manager: AccessibilityManager,
    onChanged: (Boolean) -> Unit
): () -> Unit {
    fun refresh() {
        val allowed = runCatching {
            val service = manager.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK
            ).singleOrNull()

            val info = service?.resolveInfo?.serviceInfo
            val expectedEvents =
                AccessibilityEvent.TYPE_VIEW_FOCUSED or
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED

            manager.isEnabled &&
                !manager.isTouchExplorationEnabled &&
                service != null &&
                info?.packageName == "com.spocky.projengmenu" &&
                info?.name ==
                    "com.spocky.projengmenu.services.ProjectivyAccessibilityService" &&
                service.eventTypes == expectedEvents &&
                service.feedbackType ==
                    AccessibilityServiceInfo.FEEDBACK_HAPTIC &&
                !service.isAccessibilityTool
        }.getOrDefault(false)

        onChanged(allowed)
        Log.i("NuvioHeldSemantics", "Optimization eligible=$allowed")
    }

    val servicesListener =
        AccessibilityManager.AccessibilityServicesStateChangeListener {
            refresh()
        }

    val stateListener =
        AccessibilityManager.AccessibilityStateChangeListener {
            refresh()
        }

    val touchListener =
        AccessibilityManager.TouchExplorationStateChangeListener {
            refresh()
        }

    manager.addAccessibilityServicesStateChangeListener(servicesListener)
    manager.addAccessibilityStateChangeListener(stateListener)
    manager.addTouchExplorationStateChangeListener(touchListener)

    refresh()

    return {
        manager.removeAccessibilityServicesStateChangeListener(servicesListener)
        manager.removeAccessibilityStateChangeListener(stateListener)
        manager.removeTouchExplorationStateChangeListener(touchListener)
    }
}
