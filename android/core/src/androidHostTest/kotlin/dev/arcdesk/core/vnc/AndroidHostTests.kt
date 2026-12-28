package dev.arcdesk.core.vnc

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The recorded sessions replayed through the Android target, with Android's own JPEG decoder: under
 * Robolectric's native graphics, BitmapFactory is the real Skia and libjpeg-turbo, built for the host.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AndroidRfbFixtureReplayTest : RfbFixtureReplay() {
    override val jpeg: JpegDecoder = AndroidJpegDecoder
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AndroidJpegDecoderTest {
    private fun jpeg(w: Int, h: Int, quality: Int = 95): Pair<ByteArray, IntArray> {
        val px = IntArray(w * h) { i -> val x = i % w; val y = i / w; (0xFF shl 24) or ((x * 255 / w) shl 16) or ((y * 255 / h) shl 8) or 0x40 }
        val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray() to px
    }

    @Test fun decodesToOpaqueArgbCloseToTheSource() {
        val (data, src) = jpeg(96, 64)
        val out = IntArray(96 * 64)
        AndroidJpegDecoder.decode(data, 96, 64, out)
        assertTrue(out.all { it ushr 24 == 0xFF }, "alpha must be opaque")
        var err = 0L
        for (i in out.indices) for (s in intArrayOf(0, 8, 16)) err += abs(((out[i] ushr s) and 0xFF) - ((src[i] ushr s) and 0xFF))
        val mean = err.toDouble() / (out.size * 3)
        assertTrue(mean < 3.0, "mean error per channel $mean")
    }

    @Test fun refusesAWrongSizeOrNoJpegAtAll() {
        val (data, _) = jpeg(32, 16)
        assertFailsWith<RfbException> { AndroidJpegDecoder.decode(data, 16, 16, IntArray(256)) }
        assertFailsWith<RfbException> { AndroidJpegDecoder.decode(ByteArray(100) { it.toByte() }, 10, 10, IntArray(100)) }
        assertFailsWith<RfbException> { AndroidJpegDecoder.decode(data.copyOf(40), 32, 16, IntArray(512)) }
    }
}

/** VeNCrypt TLS tests with Android's TLS (Robolectric installs Conscrypt): pins, CA chains, host names. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidTlsTest : TlsTests()

/** Apple Remote Desktop login with Android's MD5, AES and BigInteger (Robolectric: Conscrypt first). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidArdTest : ArdTests()

/**
 * SSH with Android's security providers in place (Robolectric: Conscrypt first, and Android's own "BC"
 * where the SDK has one): sshj must still get the bundled BouncyCastle (decision D4).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidSshTest : dev.arcdesk.core.ssh.SshTests()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidSshKeysTest : dev.arcdesk.core.ssh.SshKeysTests()

/** The terminal recordings (execution plan 4.6) through the Android target's build of the emulator. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidTermFixtureReplayTest : dev.arcdesk.core.term.TermFixtureReplay()
