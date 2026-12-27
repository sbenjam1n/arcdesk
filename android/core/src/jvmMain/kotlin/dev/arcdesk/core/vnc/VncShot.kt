// Headless demo tool (execution plan 3.13): connect to a VNC server, optionally request a monitor
// layout, and write one PNG per remote screen plus a summary.
//
//   ./gradlew :core:vncShot -Pargs="127.0.0.1 5901 out/ [--layout 3x1920x1080] [--seconds 3] [--encodings hextile,raw] [--pointer X,Y]"
//   --pointer: point there first, exactly where the cursor already is (another client put it there).
//   TigerVNC draws the cursor into the pixels it sends a client that hasn't pointed where the cursor
//   is; a client that has gets the shape to draw itself. No nudge (placePointer): moving the cursor
//   would make the server draw it for the other client, and only clean that up with a later change.
//   (the password, if any, comes from the VNC_PASSWORD environment variable)
package dev.arcdesk.core.vnc

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    if (args.size < 3) {
        System.err.println("usage: VncShot HOST PORT OUTDIR [--layout NxWxH] [--seconds S]")
        exitProcess(2)
    }
    val (host, port, outDir) = Triple(args[0], args[1].toInt(), File(args[2]))
    val opts = args.drop(3).chunked(2).associate { it[0] to it.getOrElse(1) { "" } }
    val layout = opts["--layout"]?.split("x")?.map { it.toInt() }
    val seconds = opts["--seconds"]?.toDouble() ?: 2.0
    val pointer = opts["--pointer"]?.split(",")?.map { it.trim().toInt() }
    val byName = mapOf("raw" to Encoding.RAW, "copyrect" to Encoding.COPY_RECT, "hextile" to Encoding.HEXTILE,
                       "zlib" to Encoding.ZLIB, "trle" to Encoding.TRLE, "zrle" to Encoding.ZRLE)
    val encodings = opts["--encodings"]?.split(",")?.map { byName[it.lowercase()] ?: error("unknown encoding $it") }
    outDir.mkdirs()

    val t0 = System.nanoTime()
    val transport = SocketTransport(host, port)
    val c = if (encodings != null) RfbClient(transport, password = { System.getenv("VNC_PASSWORD") }, preferred = encodings)
            else RfbClient(transport, password = { System.getenv("VNC_PASSWORD") })
    c.handshake()
    println("connected: ${c.serverVersion}, security ${c.securityType}, \"${c.desktopName}\", ${c.fb.width}x${c.fb.height}")
    println("server pixel format: ${c.serverPixelFormat}")
    pointer?.let { (x, y) -> c.pointer(x, y, 0) }
    c.requestUpdate(incremental = false)
    var layoutSent = false
    val deadline = t0 + (seconds * 1e9).toLong()
    // a still desktop sends nothing after the first update, and the read below would wait forever:
    // at the deadline, ask for a full update, which every server answers
    Thread {
        Thread.sleep(maxOf(0L, (deadline - System.nanoTime()) / 1_000_000))
        runCatching { c.requestUpdate(incremental = false) }
    }.apply { isDaemon = true; start() }
    var firstFrameMs = -1.0
    while (System.nanoTime() < deadline) {
        when (val ev = c.readMessage()) {
            is ServerEvent.Update -> {
                if (firstFrameMs < 0) firstFrameMs = (System.nanoTime() - t0) / 1e6
                if (ev.resized) println("layout: ${c.fb.width}x${c.fb.height}, screens ${c.fb.screens}")
                if (layout != null && !layoutSent && Encoding.EXTENDED_DESKTOP_SIZE in c.serverSupports) {
                    val (n, w, h) = layout
                    c.setDesktopSize(n * w, h, (0 until n).map { RemoteScreen(it + 1L, it * w, 0, w, h) })
                    layoutSent = true
                    println("requested layout ${n}x${w}x$h")
                }
                c.requestUpdate(incremental = !ev.resized)
            }
            else -> println("server: $ev")
        }
    }
    c.fb.screens.forEachIndexed { i, s ->
        val img = BufferedImage(s.w, s.h, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until s.h) img.setRGB(0, y, s.w, 1, c.fb.pixels, (s.y + y) * c.fb.width + s.x, c.fb.width)
        val f = File(outDir, "screen$i.png")
        ImageIO.write(img, "png", f)
        // CRC-32 over red, green and blue, row by row: the app's texture digest (execution plan 5.6)
        val crc = java.util.zip.CRC32()
        val row = ByteArray(s.w * 3)
        for (y in 0 until s.h) {
            for (x in 0 until s.w) {
                val p = c.fb.pixels[(s.y + y) * c.fb.width + s.x + x]
                row[x * 3] = (p shr 16).toByte(); row[x * 3 + 1] = (p shr 8).toByte(); row[x * 3 + 2] = p.toByte()
            }
            crc.update(row)
        }
        println("wrote $f (${s.w}x${s.h} at ${s.x},${s.y}) crc=${"%08x".format(crc.value)}")
    }
    println("first frame after ${"%.1f".format(firstFrameMs)} ms; updates ${c.updates}; bytes ${c.bytesReceived}")
    println("encodings seen: " + c.encodingsSeen.entries.joinToString { "${Encoding.name(it.key)}=${it.value}" })
    println("resize status: ${c.lastResizeStatus}; cursor: ${c.fb.cursor?.let { "${it.w}x${it.h}" }}")
    c.close()
}
