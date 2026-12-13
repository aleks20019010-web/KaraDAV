package com.filebridge.karadav.ui.threed

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlin.math.sqrt

@Immutable
data class TiltParallaxOffset(
    val x: Float = 0f,
    val y: Float = 0f
)

val LocalTiltParallax = compositionLocalOf { TiltParallaxOffset() }

/**
 * Считывает наклон телефона (акселерометр / датчик гравитации) с плавной автокалибровкой
 * относительно текущего положения в руке, возвращая нормализованный параллакс [-1f..1f].
 */
@Composable
fun rememberDeviceTiltParallax(): TiltParallaxOffset {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var tilt by remember { mutableStateOf(TiltParallaxOffset()) }

    DisposableEffect(context, lifecycleOwner) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        if (sensorManager == null || sensor == null) {
            return@DisposableEffect onDispose {}
        }

        var initialized = false
        var baseX = 0f
        var baseY = 0f
        var smoothX = 0f
        var smoothY = 0f
        var isRegistered = false

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                val norm = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1f)
                val nx = (ax / norm).coerceIn(-1f, 1f)
                val ny = (ay / norm).coerceIn(-1f, 1f)

                if (!initialized) {
                    baseX = nx
                    baseY = ny
                    initialized = true
                } else {
                    // Медленно подстраиваем нейтральную точку под естественный угол удержания
                    baseX += (nx - baseX) * 0.015f
                    baseY += (ny - baseY) * 0.015f
                }

                // Дельта наклона относительно комфортной позы
                val targetX = (-(nx - baseX) * 2.6f).coerceIn(-1f, 1f)
                val targetY = ((ny - baseY) * 2.6f).coerceIn(-1f, 1f)

                smoothX += (targetX - smoothX) * 0.16f
                smoothY += (targetY - smoothY) * 0.16f

                FileBridge3DController.parallaxX = smoothX
                FileBridge3DController.parallaxY = smoothY
                tilt = TiltParallaxOffset(x = smoothX, y = smoothY)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        fun register() {
            if (!isRegistered) {
                sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
                isRegistered = true
            }
        }

        fun unregister() {
            if (isRegistered) {
                sensorManager.unregisterListener(listener)
                isRegistered = false
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> register()
                Lifecycle.Event.ON_PAUSE -> unregister()
                else -> Unit
            }
        }

        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            register()
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            unregister()
        }
    }

    return tilt
}
