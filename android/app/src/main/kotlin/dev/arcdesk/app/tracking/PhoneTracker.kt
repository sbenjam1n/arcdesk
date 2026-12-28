package dev.arcdesk.app.tracking

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.view.Display
import dev.arcdesk.core.Capability
import dev.arcdesk.core.HeadTracker
import dev.arcdesk.core.PhoneMotion
import dev.arcdesk.core.TrackerOutput

/**
 * The phone's own motion sensor as the head tracker (the fallback ladder's L7, execution plan
 * 12.5): the config's tracker `phone`. Tilt and turn the phone to look round the workspace; it
 * steers through the same filter and pose as the glasses' sensor. Readings arrive on a thread of
 * their own at 200 Hz, stamped with [clockNanos] on arrival, as the other trackers' samples are.
 */
class PhoneTracker(context: Context, private val clockNanos: () -> Long) : HeadTracker {
    override val id = "phone"
    override val level = "L7"
    override val capabilities = setOf(Capability.IMU)
    @Volatile override var connected = false
        private set
    /** Why it isn't steering, if it can't (no gyroscope, say). */
    @Volatile var note = ""
        private set
    val samples: Long get() = motion.samples

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
    private val motion = PhoneMotion()
    private var thread: HandlerThread? = null
    private var listener: SensorEventListener? = null

    override fun start(sink: (TrackerOutput) -> Unit) {
        val gyro = sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val accel = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (gyro == null || accel == null) {
            note = "this phone has no ${if (gyro == null) "gyroscope" else "accelerometer"}"
            return
        }
        val t = HandlerThread("phone-motion").also { it.start() }
        thread = t
        motion.reset()
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val v = e.values
                when (e.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> motion.accel(v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
                    Sensor.TYPE_GYROSCOPE -> motion.gyro(
                        v[0].toDouble(), v[1].toDouble(), v[2].toDouble(), e.timestamp, clockNanos() / 1e9, display?.rotation ?: 0,
                    )?.let { sink(TrackerOutput.Imu(it)) }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
        }
        listener = l
        connected = true
        note = ""
        sink(TrackerOutput.Event("connected", mapOf("tracker" to id)))
        val handler = Handler(t.looper)
        sensors.registerListener(l, accel, PERIOD_US, handler)
        sensors.registerListener(l, gyro, PERIOD_US, handler)
    }

    override fun stop() {
        listener?.let { sensors?.unregisterListener(it) }
        listener = null
        thread?.quitSafely()
        thread = null
        connected = false
    }

    fun statusLine(view: dev.arcdesk.core.Quat): String {
        val (yaw, pitch, _) = view.yawPitchRoll()
        return "phoneTracker connected=$connected samples=$samples yaw=${"%.1f".format(-Math.toDegrees(yaw))}" +
            " pitch=${"%.1f".format(Math.toDegrees(pitch))}" + (note.takeIf { it.isNotEmpty() }?.let { " note=${it.replace(' ', '_')}" } ?: "")
    }

    private companion object {
        /** 200 Hz: the fastest rate Android allows without the high-sampling-rate permission. */
        const val PERIOD_US = 5_000
    }
}
