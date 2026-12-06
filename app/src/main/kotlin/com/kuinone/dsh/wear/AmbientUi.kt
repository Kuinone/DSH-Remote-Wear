package com.kuinone.dsh.wear

import android.app.Activity
import androidx.lifecycle.LifecycleOwner
import androidx.wear.ambient.AmbientLifecycleObserver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Ambient (always-on) mode bridge. When the display drops into ambient the UI switches to a
 * dimmed, motion-free rendering and — if the user asked for it — hides conversation content.
 */
class AmbientUi(private val activity: Activity) {

    private val _isAmbient = MutableStateFlow(false)
    val isAmbient: StateFlow<Boolean> = _isAmbient.asStateFlow()

    private val callback = object : AmbientLifecycleObserver.AmbientLifecycleCallback {
        override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) {
            _isAmbient.value = true
        }

        override fun onUpdateAmbient() = Unit

        override fun onExitAmbient() {
            _isAmbient.value = false
        }
    }

    private val observer = AmbientLifecycleObserver(activity, callback)

    fun start() {
        (activity as LifecycleOwner).lifecycle.addObserver(observer)
    }
}
