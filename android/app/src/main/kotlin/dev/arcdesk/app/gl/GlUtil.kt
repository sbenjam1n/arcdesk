package dev.arcdesk.app.gl

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Small GLES 3 helpers (the counterpart of the desktop `gl.py`). All calls on the GL thread. */
object Gl {
    fun program(vs: String, fs: String): Int {
        fun shader(src: String, kind: Int): Int {
            val s = GLES30.glCreateShader(kind)
            GLES30.glShaderSource(s, src)
            GLES30.glCompileShader(s)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) {
                val log = GLES30.glGetShaderInfoLog(s)
                GLES30.glDeleteShader(s)
                throw IllegalStateException("shader compile failed: $log")
            }
            return s
        }
        val v = shader(vs, GLES30.GL_VERTEX_SHADER)
        val f = shader(fs, GLES30.GL_FRAGMENT_SHADER)
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, v)
        GLES30.glAttachShader(p, f)
        GLES30.glLinkProgram(p)
        GLES30.glDeleteShader(v)
        GLES30.glDeleteShader(f)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "program link failed: ${GLES30.glGetProgramInfoLog(p)}" }
        return p
    }

    fun texture2D(filter: Int = GLES30.GL_LINEAR): Int {
        val t = IntArray(1)
        GLES30.glGenTextures(1, t, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return t[0]
    }

    fun deleteTexture(t: Int) {
        if (t != 0) GLES30.glDeleteTextures(1, intArrayOf(t), 0)
    }

    fun direct(bytes: ByteArray): ByteBuffer =
        ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply { put(bytes); position(0) }

    fun direct(floats: FloatArray): ByteBuffer =
        ByteBuffer.allocateDirect(floats.size * 4).order(ByteOrder.nativeOrder()).apply { asFloatBuffer().put(floats); position(0) }
}

/** Uniform locations by name, looked up once. */
class Uniforms(private val program: Int) {
    private val cache = HashMap<String, Int>()
    operator fun get(name: String): Int = cache.getOrPut(name) { GLES30.glGetUniformLocation(program, name) }
}

/** A triangle strip in a vertex array (desktop `Mesh`). [layout]: (attribute location, float count) pairs. */
class StripMesh(data: FloatArray, private val strideFloats: Int, layout: List<Pair<Int, Int>>) {
    private val vao: Int
    private val vbo: Int
    private var count = data.size / strideFloats

    init {
        val ids = IntArray(1)
        GLES30.glGenVertexArrays(1, ids, 0)
        vao = ids[0]
        GLES30.glGenBuffers(1, ids, 0)
        vbo = ids[0]
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, Gl.direct(data), GLES30.GL_DYNAMIC_DRAW)
        var off = 0
        for ((loc, n) in layout) {
            GLES30.glEnableVertexAttribArray(loc)
            GLES30.glVertexAttribPointer(loc, n, GLES30.GL_FLOAT, false, strideFloats * 4, off * 4)
            off += n
        }
        GLES30.glBindVertexArray(0)
    }

    fun update(data: FloatArray) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, Gl.direct(data), GLES30.GL_DYNAMIC_DRAW)
        count = data.size / strideFloats
    }

    fun draw() {
        GLES30.glBindVertexArray(vao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, count)
    }

    fun delete() {
        GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
        GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
    }
}
