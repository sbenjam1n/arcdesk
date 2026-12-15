// Several head-tracking sources at once (index R§27.2, execution plan task 1.11).
//
// One primary rotation source, the IMU through OrientationFilter, sets every frame's rotation.
// A secondary *absolute* yaw reference (camera head pose, L6, or a magnetometer) only nudges a slowly
// varying yaw offset that cancels the gyro's yaw drift. Each reference sample is compared with the
// IMU orientation at the moment the sample was taken (from a short history), never with the current
// one, so the reference's latency is not added to head motion.
//
// Every source has its own device clock; ClockOffsetEstimator maps it onto the host clock.
package dev.arcdesk.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Maps a source's device clock onto the host clock: tHost = tDevice + offset.
 *
 * Two kinds of observation:
 * - **One-way** ([observe]): every received sample gives offset + transport latency. Latency is never
 *   negative, so the lower envelope over a sliding [windowS] window estimates the offset plus the
 *   *minimum* latency. A constant pipeline delay (for example camera processing) can't be told apart
 *   from clock offset this way, so sources that can should stamp in host time or answer pings.
 * - **Round trip** ([observeRoundTrip], the ADIM ping/pong of `arcdesk imu-bridge`): the classic
 *   NTP estimate from the exchange with the smallest round-trip time in the window, accurate to
 *   half that round trip. Once any round trip is seen, it takes precedence.
 *
 * The window lets the estimate follow slow drift between the two clocks.
 */
class ClockOffsetEstimator(private val windowS: Double = 10.0) {
    // (host receive time, observed offset), kept increasing in offset: a monotonic deque for the min.
    private val window = ArrayDeque<Pair<Double, Double>>()
    // (host receive time, round-trip time, offset), kept increasing in round-trip time.
    private val trips = ArrayDeque<Triple<Double, Double, Double>>()
    var samples = 0L
        private set

    val offset: Double? get() = trips.firstOrNull()?.third ?: window.firstOrNull()?.second

    /** Uncertainty of [offset] from round trips (half the best round trip), or null for one-way only. */
    val uncertainty: Double? get() = trips.firstOrNull()?.second?.let { it / 2 }

    /** A ping sent at host [tSend], answered with device time [tDevice], received at host [tRecv]. */
    fun observeRoundTrip(tSend: Double, tDevice: Double, tRecv: Double) {
        if (tRecv < tSend) return
        val rtt = tRecv - tSend
        val o = (tSend + tRecv) / 2 - tDevice
        while (trips.isNotEmpty() && trips.last().second >= rtt) trips.removeLast()
        trips.addLast(Triple(tRecv, rtt, o))
        while (trips.first().first < tRecv - windowS) trips.removeFirst()
    }

    fun observe(tDevice: Double, tHostReceived: Double) {
        val o = tHostReceived - tDevice
        while (window.isNotEmpty() && window.last().second >= o) window.removeLast()
        window.addLast(tHostReceived to o)
        while (window.first().first < tHostReceived - windowS) window.removeFirst()
        samples++
    }

    /** Host time of a device timestamp, or null before the first observation. */
    fun toHost(tDevice: Double): Double? = offset?.let { tDevice + it }
}

/** Orientation history by host time, for looking up where the head pointed when a reference sample was taken. */
class OrientationHistory(private val spanS: Double = 2.0) {
    private val times = ArrayDeque<Double>()
    private val quats = ArrayDeque<Quat>()

    val oldest: Double? get() = times.firstOrNull()
    val newest: Double? get() = times.lastOrNull()

    fun add(t: Double, q: Quat) {
        if (times.isNotEmpty() && t < times.last()) return          // ignore out-of-order samples
        times.addLast(t); quats.addLast(q)
        while (times.first() < t - spanS) { times.removeFirst(); quats.removeFirst() }
    }

    /**
     * Orientation at host time [t] (slerped between neighbours), or null outside the stored span.
     * Times up to [aheadS] past the newest sample get the newest orientation.
     */
    fun at(t: Double, aheadS: Double = 0.05): Quat? {
        if (times.isEmpty() || t < times.first() || t > times.last() + aheadS) return null
        if (t >= times.last()) return quats.last()
        var lo = 0
        var hi = times.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (times[mid] <= t) lo = mid else hi = mid
        }
        val t0 = times[lo]
        val t1 = times[hi]
        if (t1 <= t0) return quats[lo]
        return Quat.slerp(quats[lo], quats[hi], (t - t0) / (t1 - t0))
    }
}

/** Yaw about world up (+y) of the gaze direction (-z in the body frame); a world-frame R_y(a) adds a. */
fun gazeYaw(q: Quat): Double {
    val f = q.rotate(Vec3(0.0, 0.0, -1.0))
    return atan2(-f.x, -f.z)
}

/** Sine of the gaze elevation; yaw is meaningless when looking nearly straight up or down. */
fun gazeElevationSin(q: Quat): Double = q.rotate(Vec3(0.0, 0.0, -1.0)).y

fun wrapPi(a: Double): Double {
    var x = (a + PI) % (2 * PI)
    if (x < 0) x += 2 * PI
    return x - PI
}

/**
 * Slowly pulls the IMU's yaw towards an absolute reference.
 *
 * At the first usable reference sample, the constant yaw difference between the reference's frame
 * and the IMU's frame is captured. Afterwards, any change in that difference is drift, and
 * [correction] follows it with time constant [tauS], weighted by confidence and limited to
 * [maxRateDps] so the correction is never visible as motion. Samples far from the current estimate
 * are treated as outliers; if they persist for [realignS] the reference has changed frame (for
 * example the camera lost and re-found the face) and the frames are re-captured without a jump.
 */
class YawCorrector(
    val tauS: Double = 20.0,
    val minConfidence: Double = 0.5,
    val maxRateDps: Double = 0.5,
    val outlierDeg: Double = 15.0,
    val realignS: Double = 2.0,
    val maxElevationDeg: Double = 60.0,
) {
    /** Yaw (radians) to add to the IMU orientation, about world up. */
    var correction = 0.0
        private set
    var accepted = 0L
        private set
    var rejected = 0L
        private set
    var realigns = 0
        private set

    private var frameOffset: Double? = null
    private var lastT: Double? = null
    private var outlierSince: Double? = null

    /**
     * Feed one reference sample: [qRef] from the reference source and [qImuThen], the IMU orientation
     * at the same host time [t]. Returns true if the sample was used.
     */
    fun update(qRef: Quat, qImuThen: Quat, confidence: Double, t: Double): Boolean {
        if (confidence < minConfidence ||
            abs(gazeElevationSin(qImuThen)) > sin(rad(maxElevationDeg)) ||
            abs(gazeElevationSin(qRef)) > sin(rad(maxElevationDeg))) {
            rejected++
            return false
        }
        val diff = wrapPi(gazeYaw(qRef) - gazeYaw(qImuThen))
        val fo = frameOffset
        if (fo == null) {
            frameOffset = diff - correction
            lastT = t
            accepted++
            return true
        }
        val target = wrapPi(diff - fo)                       // the drift-cancelling yaw the reference asks for
        val err = wrapPi(target - correction)
        if (abs(err) > rad(outlierDeg)) {
            val since = outlierSince ?: t.also { outlierSince = it }
            if (t - since >= realignS) {                     // persistent: the reference's frame moved
                frameOffset = diff - correction
                outlierSince = null
                realigns++
            }
            rejected++
            return false
        }
        outlierSince = null
        val dt = (t - (lastT ?: t)).coerceIn(0.0, 1.0)
        lastT = t
        val k = 1.0 - exp(-dt * confidence / tauS)
        val maxStep = rad(maxRateDps) * dt
        correction = wrapPi(correction + (k * err).coerceIn(-maxStep, maxStep))
        accepted++
        return true
    }

    fun apply(q: Quat): Quat = if (correction == 0.0) q else (Quat.fromRotvec(0.0, correction, 0.0) * q).normalized()

    fun reset() {
        correction = 0.0; frameOffset = null; lastT = null; outlierSince = null
    }
}

/**
 * The primary IMU filter plus secondary references, presented as one [OrientationSource] so the
 * pose controller and renderer need not know how many sources there are.
 */
class MultiSourceFusion(
    val filter: OrientationFilter = OrientationFilter(),
    val yaw: YawCorrector = YawCorrector(),
    historyS: Double = 2.0,
) : OrientationSource {
    private val history = OrientationHistory(historyS)
    private val clocks = HashMap<String, ClockOffsetEstimator>()
    var stale = 0L
        private set

    fun onImu(s: ImuSample) {
        filter.update(s)
        history.add(filter.state.tHost, filter.state.q)
    }

    /** Clock estimator for a source (created on first use). */
    fun clock(sourceId: String): ClockOffsetEstimator = clocks.getOrPut(sourceId) { ClockOffsetEstimator() }

    /**
     * An absolute orientation from a secondary source, stamped with the source's own clock.
     * Returns true if it was used for yaw correction.
     */
    fun onReference(sourceId: String, q: Quat, confidence: Double, tDevice: Double, tHostReceived: Double): Boolean {
        val c = clock(sourceId)
        c.observe(tDevice, tHostReceived)
        return onReferenceAt(q, confidence, c.toHost(tDevice)!!)
    }

    /** An absolute orientation already stamped in host time (e.g. a camera frame's capture time). */
    fun onReferenceAt(q: Quat, confidence: Double, tHost: Double): Boolean {
        val then = history.at(tHost)
        if (then == null) { stale++; return false }
        return yaw.update(q, then, confidence, tHost)
    }

    override val state: FilterState get() = filter.state.let { it.copy(q = yaw.apply(it.q)) }

    override fun predict(at: Double, extra: Double): Quat = yaw.apply(filter.predict(at, extra))
}

/** Seconds of history needed to cover a reference with [latencyS] of delay, with margin. */
fun historyFor(latencyS: Double): Double = min(10.0, 2.0 * latencyS + 0.5)
