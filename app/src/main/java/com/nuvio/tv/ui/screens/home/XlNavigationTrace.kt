package com.nuvio.tv.ui.screens.home

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable

@Suppress("UNUSED_PARAMETER", "NOTHING_TO_INLINE")
internal object XlNavigationTrace {
    const val enabled: Boolean = false
    const val active: Boolean = false
    const val frameNumber: Long = 0L

    var backdrop: XlBackdropPresentation? = null

    fun configure(context: Context) = Unit

    fun key(
        action: Int,
        code: Int,
        repeat: Int,
        eventTime: Long,
        downTime: Long,
        rowKey: String?
    ) = Unit

    fun nextFrame() = Unit

    inline fun event(
        name: String,
        fields: () -> String
    ) = Unit

    fun emit(name: String, fields: String) = Unit
}

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun ObserveXlNavigationTrace(
    scene: XlSceneState,
    list: LazyListState
) = Unit
