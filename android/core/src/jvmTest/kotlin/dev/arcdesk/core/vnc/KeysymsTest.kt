package dev.arcdesk.core.vnc

import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeysymsTest {
    @Test fun characters() {
        assertEquals('a'.code.toLong(), Keysym.forChar('a'.code))
        assertEquals('~'.code.toLong(), Keysym.forChar('~'.code))
        assertEquals(0xE9L, Keysym.forChar('é'.code))                        // Latin-1 maps directly
        assertEquals(0x10020ACL, Keysym.forChar('€'.code))                    // other Unicode: 0x01000000 + code point
        assertEquals(0x101F600L, Keysym.forChar(0x1F600))
        assertEquals(Keysym.RETURN, Keysym.forChar('\n'.code))
        assertEquals(Keysym.TAB, Keysym.forChar('\t'.code))
        assertEquals(Keysym.BACKSPACE, Keysym.forChar('\b'.code))
        assertEquals(Keysym.ESCAPE, Keysym.forChar(0x1B))
        assertNull(Keysym.forChar(0x01)); assertNull(Keysym.forChar(0x85)); assertNull(Keysym.forChar(0xD800))
        assertEquals(listOf('H'.code.toLong(), 0x101F600L, '!'.code.toLong(), Keysym.RETURN), Keysym.forText("H😀!\n"))
        assertEquals(listOf('x'.code.toLong()), Keysym.forText("\u0001x\uD800"))           // unmappable dropped
    }

    @Test fun androidKeys() {
        val k = AndroidKeyCode
        assertEquals(Keysym.RETURN, Keysym.fromAndroid(k.ENTER, '\n'.code))
        assertEquals(Keysym.BACKSPACE, Keysym.fromAndroid(k.DEL))
        assertEquals(Keysym.DELETE, Keysym.fromAndroid(k.FORWARD_DEL))
        assertEquals(Keysym.UP, Keysym.fromAndroid(k.DPAD_UP))
        assertEquals(Keysym.F1 + 11, Keysym.fromAndroid(k.F12))
        assertEquals(Keysym.CONTROL_L, Keysym.fromAndroid(k.CTRL_LEFT))
        assertEquals(Keysym.SUPER_R, Keysym.fromAndroid(k.META_RIGHT))
        assertEquals('A'.code.toLong(), Keysym.fromAndroid(k.A, 'A'.code))            // shifted letter: the character
        assertEquals('!'.code.toLong(), Keysym.fromAndroid(k.NUM_0 + 1, '!'.code))
        assertEquals('c'.code.toLong(), Keysym.fromAndroid(k.A + 2))                    // Ctrl+C: no character, base key
        assertEquals('/'.code.toLong(), Keysym.fromAndroid(k.SLASH))
        assertEquals(Keysym.KP_0 + 7, Keysym.fromAndroid(k.NUMPAD_0 + 7, '7'.code))   // Num Lock on
        assertEquals(Keysym.KP_HOME, Keysym.fromAndroid(k.NUMPAD_0 + 7))               // Num Lock off
        assertEquals(Keysym.KP_DECIMAL, Keysym.fromAndroid(k.NUMPAD_DOT, '.'.code))
        assertEquals(Keysym.KP_DELETE, Keysym.fromAndroid(k.NUMPAD_DOT))
        assertEquals(0xE9L, Keysym.fromAndroid(k.A + 4, 'é'.code))                          // dead-key or AltGr result
        assertNull(Keysym.fromAndroid(24))                                              // KEYCODE_VOLUME_UP
    }

    /** Every AndroidKeyCode constant equals KeyEvent.KEYCODE_<name> in the SDK's android.jar (skipped without an SDK). */
    @Test fun androidKeyCodesMatchTheSdk() {
        val sdk = listOfNotNull(System.getenv("ANDROID_HOME"), System.getenv("ANDROID_SDK_ROOT"), System.getProperty("user.home") + "/Library/Android/sdk")
            .map(::File).firstOrNull { File(it, "platforms").isDirectory } ?: return
        val jar = File(sdk, "platforms").listFiles()!!.map { File(it, "android.jar") }.filter { it.isFile }.maxByOrNull { it.parentFile.name } ?: return
        val javap = File(System.getProperty("java.home"), "bin/javap").takeIf { it.canExecute() }?.path ?: "javap"
        val p = ProcessBuilder(javap, "-classpath", jar.path, "-constants", "android.view.KeyEvent").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(60, TimeUnit.SECONDS)
        val sdkCodes = Regex("""int KEYCODE_([A-Z0-9_]+) = (\d+);""").findAll(out).associate { it.groupValues[1] to it.groupValues[2].toInt() }
        assertTrue(sdkCodes.size > 200, "could not read KeyEvent constants from $jar")
        val aliases = mapOf("NUM_0" to "0", "NUM_9" to "9")
        val ours = AndroidKeyCode::class.java.declaredFields.filter { it.type == Int::class.javaPrimitiveType && java.lang.reflect.Modifier.isStatic(it.modifiers) }
        assertTrue(ours.size > 50)
        for (f in ours) {
            val name = aliases[f.name] ?: f.name
            assertEquals(sdkCodes[name], f.getInt(null), "KEYCODE_$name")
        }
    }

    @Test fun wheelAndTypingMessages() {
        val srv = Srv().bytes("RFB 003.008\n".toByteArray()).u8(1).u8(SecurityType.NONE).s32(0).serverInit(100, 100)
        val t = ScriptedTransport(srv.toByteArray())
        val c = RfbClient(t).also { it.handshake() }
        t.sent.reset()
        c.pointer(10, 20, 1)                       // left held
        c.scroll(10, 20, dy = -2, dx = 1)          // two steps down, one right, left still held
        assertEquals(1, c.buttons)
        val b = t.sent.toByteArray().map { it.toInt() and 0xFF }.chunked(6).map { it[1] }
        assertEquals(listOf(1, 1 or 16, 1, 1 or 16, 1, 1 or 64, 1), b)
        t.sent.reset()
        assertEquals(3, c.typeText("Hi\n"))
        val k = t.sent.toByteArray().map { it.toInt() and 0xFF }.chunked(8).map { it[1] to ((it[6] shl 8) or it[7]) }
        assertEquals(listOf(1 to 0xFFE1, 1 to 'H'.code, 0 to 'H'.code, 0 to 0xFFE1, 1 to 'i'.code, 0 to 'i'.code, 1 to 0xFF0D, 0 to 0xFF0D), k)
        t.sent.reset()
        c.typeText("H!", shiftHint = false)
        assertEquals(4 * 8, t.sent.size())
        assertTrue(Keysym.shiftedOnUsLayout('!'.code.toLong()) && Keysym.shiftedOnUsLayout('"'.code.toLong()) && Keysym.shiftedOnUsLayout('Z'.code.toLong()))
        assertTrue(!Keysym.shiftedOnUsLayout('z'.code.toLong()) && !Keysym.shiftedOnUsLayout('/'.code.toLong()) && !Keysym.shiftedOnUsLayout(0xE9L))
    }

    @Test fun placePointerMovesAsideThenOnTheNextUpdate() {
        val srv = Srv().bytes("RFB 003.008\n".toByteArray()).u8(1).u8(SecurityType.NONE).s32(0).serverInit(100, 100).update(0).update(0)
        val t = ScriptedTransport(srv.toByteArray())
        val c = RfbClient(t).also { it.handshake() }
        t.sent.reset()
        c.placePointer(50, 60)
        assertEquals(listOf(5, 0, 0, 49, 0, 60), t.sent.toByteArray().map { it.toInt() and 0xFF })
        c.readMessage()
        assertEquals(listOf(5, 0, 0, 49, 0, 60, 5, 0, 0, 50, 0, 60), t.sent.toByteArray().map { it.toInt() and 0xFF })
        c.readMessage()
        assertEquals(12, t.sent.size())                       // sent once only
    }
}
