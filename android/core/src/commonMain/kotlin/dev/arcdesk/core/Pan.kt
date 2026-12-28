// The fallback ladder's L7 (index R§26.2, execution plan 12.5): looking round the workspace
// without head tracking, by dragging on the phone's trackpad or by tilting the phone.
package dev.arcdesk.core

/**
 * The view turned by hand, on top of whatever steers it. A drag on the trackpad turns it, and
 * moving focus by swipe turns it straight to that screen: a snap turn, as VR comfort settings do.
 * Yaw is positive to the right and pitch up, in degrees, as screens are placed. Thread-safe: the
 * phone's main thread turns it, and the GL thread reads it every frame.
 */
class PanView(val degPerDp: Double = 0.25, val maxPitch: Double = 80.0) {
    private val lock = Any()
    private var yawDeg = 0.0
    private var pitchDeg = 0.0
    /** How many times the view was turned by hand (for the status). */
    var turns = 0L; private set

    val yaw: Double get() = synchronized(lock) { yawDeg }
    val pitch: Double get() = synchronized(lock) { pitchDeg }

    /** A drag of ([dxDp], [dyDp]) dp on the trackpad: dragging right looks right, dragging up looks up. */
    fun drag(dxDp: Double, dyDp: Double) = synchronized(lock) { set(yawDeg + dxDp * degPerDp, pitchDeg - dyDp * degPerDp) }

    /** Looks straight at [screen]. */
    fun turnTo(screen: ScreenConfig) = synchronized(lock) { set(screen.yaw, screen.pitch) }

    /** Straight ahead again. */
    fun reset() = synchronized(lock) { set(0.0, 0.0) }

    private fun set(y: Double, p: Double) {
        yawDeg = ((y + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        pitchDeg = p.coerceIn(-maxPitch, maxPitch)
        turns++
    }

    /** The view to draw: [head] (a tracker's view, or straight ahead) turned by the pan. */
    fun view(head: Quat = Quat.IDENTITY): Quat {
        val (y, p) = synchronized(lock) { yawDeg to pitchDeg }
        if (y == 0.0 && p == 0.0) return head
        return Quat.fromYawPitchRoll(rad(-y), rad(p)) * head
    }
}

/**
 * The phone's own motion sensor as a tracker's samples ("tilt the phone"). Android reports the
 * gyroscope (rad/s) and the accelerometer (m/s², gravity upwards) separately, in the phone's
 * natural frame: x right, y up, z out of the screen. For a phone held upright facing you, that is
 * the body frame. Each gyroscope reading becomes a sample with the latest acceleration. [rotation]
 * is the screen's quarter turns (`Surface.ROTATION_*`), so a phone held sideways steers the same way.
 */
class PhoneMotion {
    private var accel: Vec3? = null
    private var lastGyroNs = Long.MIN_VALUE
    var samples = 0L; private set

    fun accel(x: Double, y: Double, z: Double) { accel = Vec3(x, y, z) }

    /** A gyroscope reading at sensor time [tNs]; null until the first acceleration has come. */
    fun gyro(x: Double, y: Double, z: Double, tNs: Long, tHost: Double, rotation: Int = 0): ImuSample? {
        val a = accel ?: return null
        val dt = if (lastGyroNs == Long.MIN_VALUE) 0.0 else (tNs - lastGyroNs) / 1e9
        lastGyroNs = tNs
        samples++
        return ImuSample(screenFrame(Vec3(x, y, z), rotation), screenFrame(a, rotation), dt, tHost)
    }

    /** Starts over (the sensors were registered again). */
    fun reset() { accel = null; lastGyroNs = Long.MIN_VALUE }

    companion object {
        /** A vector in the phone's natural frame, in the frame of its screen turned [rotation] quarter turns. */
        fun screenFrame(v: Vec3, rotation: Int): Vec3 = when (((rotation % 4) + 4) % 4) {
            1 -> Vec3(-v.y, v.x, v.z)       // top to the left: the screen's right is the phone's bottom
            2 -> Vec3(-v.x, -v.y, v.z)
            3 -> Vec3(v.y, -v.x, v.z)       // top to the right
            else -> v
        }
    }
}
