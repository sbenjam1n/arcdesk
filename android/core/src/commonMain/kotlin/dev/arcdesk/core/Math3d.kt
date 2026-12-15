// Quaternion / matrix helpers: a port of arcdesk/math3d.py (keep the two in step).
//
// Quaternions rotate vectors from the body frame to the world frame: v_world = q * v_body * q^-1.
// Frames (OpenGL camera space): x right, y up, z towards the viewer (you look down -z).
package dev.arcdesk.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun get(i: Int): Double = when (i) { 0 -> x; 1 -> y; 2 -> z; else -> throw IndexOutOfBoundsException() }
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = Vec3(x * k, y * k, z * k)
    fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun norm() = sqrt(x * x + y * y + z * z)
    fun toList() = listOf(x, y, z)

    companion object {
        val ZERO = Vec3(0.0, 0.0, 0.0)
        fun of(l: List<Double>) = Vec3(l[0], l[1], l[2])
    }
}

/** (w, x, y, z) */
data class Quat(val w: Double, val x: Double, val y: Double, val z: Double) {
    operator fun times(b: Quat): Quat = Quat(
        w * b.w - x * b.x - y * b.y - z * b.z,
        w * b.x + x * b.w + y * b.z - z * b.y,
        w * b.y - x * b.z + y * b.w + z * b.x,
        w * b.z + x * b.y - y * b.x + z * b.w,
    )

    fun conj() = Quat(w, -x, -y, -z)

    fun normalized(): Quat {
        val n = sqrt(w * w + x * x + y * y + z * z)
        if (n < 1e-12) return IDENTITY
        return Quat(w / n, x / n, y / n, z / n)
    }

    fun dot(b: Quat) = w * b.w + x * b.x + y * b.y + z * b.z

    /** Rotate vector v by this quaternion. */
    fun rotate(v: Vec3): Vec3 {
        val tx = 2 * (y * v.z - z * v.y)
        val ty = 2 * (z * v.x - x * v.z)
        val tz = 2 * (x * v.y - y * v.x)
        return Vec3(
            v.x + w * tx + (y * tz - z * ty),
            v.y + w * ty + (z * tx - x * tz),
            v.z + w * tz + (x * ty - y * tx),
        )
    }

    fun toList() = listOf(w, x, y, z)

    companion object {
        val IDENTITY = Quat(1.0, 0.0, 0.0, 0.0)
        fun of(l: List<Double>) = Quat(l[0], l[1], l[2], l[3])

        fun fromAxisAngle(axis: Vec3, angle: Double): Quat {
            val n = axis.norm()
            if (n < 1e-12) return IDENTITY
            val s = sin(angle / 2) / n
            return Quat(cos(angle / 2), axis.x * s, axis.y * s, axis.z * s)
        }

        /** Quaternion for a rotation vector (axis * angle, radians). */
        fun fromRotvec(wx: Double, wy: Double, wz: Double): Quat {
            val angle = sqrt(wx * wx + wy * wy + wz * wz)
            if (angle < 1e-9) return Quat(1.0, wx / 2, wy / 2, wz / 2).normalized()
            val s = sin(angle / 2) / angle
            return Quat(cos(angle / 2), wx * s, wy * s, wz * s)
        }

        fun fromYawPitchRoll(yaw: Double, pitch: Double, roll: Double = 0.0): Quat =
            fromAxisAngle(Vec3(0.0, 1.0, 0.0), yaw) * fromAxisAngle(Vec3(1.0, 0.0, 0.0), pitch) *
                fromAxisAngle(Vec3(0.0, 0.0, 1.0), roll)

        fun slerp(a: Quat, b0: Quat, t: Double): Quat {
            var b = b0
            var dot = a.dot(b)
            if (dot < 0) {
                b = Quat(-b.w, -b.x, -b.y, -b.z)
                dot = -dot
            }
            if (dot > 0.9995) {
                return Quat(a.w + t * (b.w - a.w), a.x + t * (b.x - a.x), a.y + t * (b.y - a.y), a.z + t * (b.z - a.z))
                    .normalized()
            }
            val th0 = acos(dot)
            val th = th0 * t
            val s0 = cos(th) - dot * sin(th) / sin(th0)
            val s1 = sin(th) / sin(th0)
            return Quat(s0 * a.w + s1 * b.w, s0 * a.x + s1 * b.x, s0 * a.y + s1 * b.y, s0 * a.z + s1 * b.z)
        }

        /** Angle (radians) of the rotation taking a to b. */
        fun angle(a: Quat, b: Quat): Double = 2 * acos(minOf(1.0, abs(a.dot(b))))

        /** Quaternion rotating unit vector a onto unit vector b. */
        fun shortestArc(a: Vec3, b: Vec3): Quat {
            val d = a.dot(b)
            if (d < -0.999999) {
                val o = if (abs(a.x) < 0.9) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0)
                val c = Vec3(a.y * o.z - a.z * o.y, a.z * o.x - a.x * o.z, a.x * o.y - a.y * o.x)
                return Quat(0.0, c.x, c.y, c.z).normalized()
            }
            val c = Vec3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)
            return Quat(1.0 + d, c.x, c.y, c.z).normalized()
        }
    }

    /**
     * Decompose into yaw (about +y), pitch (about +x), roll (about +z), radians.
     * Order: q = yaw * pitch * roll (intrinsic Y-X-Z).
     */
    fun yawPitchRoll(): Triple<Double, Double, Double> {
        val f = rotate(Vec3(0.0, 0.0, -1.0))
        val yaw = atan2(-f.x, -f.z)
        val pitch = asin(f.y.coerceIn(-1.0, 1.0))
        val u = rotate(Vec3(0.0, 1.0, 0.0))
        val qyp = fromAxisAngle(Vec3(0.0, 1.0, 0.0), yaw) * fromAxisAngle(Vec3(1.0, 0.0, 0.0), pitch)
        val r = qyp.conj().rotate(u)
        val roll = atan2(-r.x, r.y)
        return Triple(yaw, pitch, roll)
    }

    fun yawOnly(): Quat = fromAxisAngle(Vec3(0.0, 1.0, 0.0), yawPitchRoll().first)

    fun toMat4(): Mat4 {
        val m = Mat4.identity()
        m[0, 0] = 1 - 2 * (y * y + z * z); m[0, 1] = 2 * (x * y - z * w); m[0, 2] = 2 * (x * z + y * w)
        m[1, 0] = 2 * (x * y + z * w); m[1, 1] = 1 - 2 * (x * x + z * z); m[1, 2] = 2 * (y * z - x * w)
        m[2, 0] = 2 * (x * z - y * w); m[2, 1] = 2 * (y * z + x * w); m[2, 2] = 1 - 2 * (x * x + y * y)
        return m
    }
}

/** Row-major 4x4 matrix (like the numpy matrices on desktop); [toColumnMajor] for OpenGL. */
class Mat4(val a: DoubleArray = DoubleArray(16)) {
    operator fun get(r: Int, c: Int) = a[r * 4 + c]
    operator fun set(r: Int, c: Int, v: Double) { a[r * 4 + c] = v }

    operator fun times(b: Mat4): Mat4 {
        val out = Mat4()
        for (r in 0 until 4) for (c in 0 until 4) {
            var s = 0.0
            for (k in 0 until 4) s += this[r, k] * b[k, c]
            out[r, c] = s
        }
        return out
    }

    fun transform(v: Vec3, w: Double = 1.0): Vec3 = Vec3(
        this[0, 0] * v.x + this[0, 1] * v.y + this[0, 2] * v.z + this[0, 3] * w,
        this[1, 0] * v.x + this[1, 1] * v.y + this[1, 2] * v.z + this[1, 3] * w,
        this[2, 0] * v.x + this[2, 1] * v.y + this[2, 2] * v.z + this[2, 3] * w,
    )

    fun toColumnMajor(): FloatArray = FloatArray(16) { i -> this[i % 4, i / 4].toFloat() }

    companion object {
        fun identity() = Mat4().also { for (i in 0 until 4) it[i, i] = 1.0 }
        fun translate(x: Double, y: Double, z: Double) = identity().also { it[0, 3] = x; it[1, 3] = y; it[2, 3] = z }
        fun scale(x: Double, y: Double, z: Double = 1.0) = identity().also { it[0, 0] = x; it[1, 1] = y; it[2, 2] = z }

        fun perspective(fovyRad: Double, aspect: Double, near: Double, far: Double): Mat4 {
            val f = 1.0 / tan(fovyRad / 2)
            return Mat4().also {
                it[0, 0] = f / aspect; it[1, 1] = f
                it[2, 2] = (far + near) / (near - far); it[2, 3] = 2 * far * near / (near - far)
                it[3, 2] = -1.0
            }
        }
    }
}

fun deg(rad: Double) = rad * 180.0 / PI
fun rad(deg: Double) = deg * PI / 180.0

/** (horizontal, vertical) field of view in degrees from a diagonal one. */
fun fovFromDiagonal(diagDeg: Double, aspect: Double): Pair<Double, Double> {
    val d = tan(rad(diagDeg) / 2)
    val th = d * aspect / sqrt(1 + aspect * aspect)
    val tv = d / sqrt(1 + aspect * aspect)
    return Pair(deg(2 * atan(th)), deg(2 * atan(tv)))
}
