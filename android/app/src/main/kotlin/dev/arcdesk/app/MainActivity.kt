package dev.arcdesk.app

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.arcdesk.app.display.AndroidDisplays

/**
 * The phone side for now (execution plan 5.1): start and stop drawing on the glasses, and the
 * service's status. The control panel comes in 5.9. For scripts, the extras `start` and `stop`
 * do what the buttons do: `am start -n dev.arcdesk.app/.MainActivity --ez start true`; `scene`
 * `still` and `hud` are passed on to [ArcDeskService].
 */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private var service: ArcDeskService? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = (binder as? ArcDeskService.LocalBinder)?.service
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    private val refresh = object : Runnable {
        override fun run() {
            status.text = service?.statusText() ?: idleText()
            main.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setPadding(pad, pad, pad, pad)
        }
        val start = Button(this).apply {
            setText(R.string.start_glasses)
            setOnClickListener { startGlasses() }
        }
        val stop = Button(this).apply {
            setText(R.string.stop_glasses)
            setOnClickListener { ArcDeskService.stop(this@MainActivity) }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply { text = AppInfo.summary(); setPadding(pad, 0, pad, pad) })
            addView(start)
            addView(stop)
            addView(ScrollView(this@MainActivity).apply { addView(status) })
        }
        // Android 15 and later draw apps edge to edge (targetSdk 35+): keep clear of the system bars
        root.setOnApplyWindowInsetsListener { v, insets -> padForBars(v, insets, pad); insets }
        setContentView(root)
        handleExtras(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleExtras(intent)
    }

    override fun onStart() {
        super.onStart()
        // flags 0: connect if the service runs or starts later, without starting it
        bindService(Intent(this, ArcDeskService::class.java), connection, 0)
        main.post(refresh)
    }

    override fun onStop() {
        main.removeCallbacks(refresh)
        unbindService(connection)
        service = null
        super.onStop()
    }

    private fun padForBars(v: View, insets: WindowInsets, pad: Int) {
        if (Build.VERSION.SDK_INT >= 30) {
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(pad + b.left, pad + b.top, pad + b.right, pad + b.bottom)
        } else {
            @Suppress("DEPRECATION")
            v.setPadding(
                pad + insets.systemWindowInsetLeft, pad + insets.systemWindowInsetTop,
                pad + insets.systemWindowInsetRight, pad + insets.systemWindowInsetBottom,
            )
        }
    }

    private fun handleExtras(intent: Intent?) {
        if (intent?.getBooleanExtra("start", false) == true) {
            startGlasses(intent.getStringExtra("scene"), intent.getBooleanExtra("still", false), intent.getStringExtra("hud"))
        }
        if (intent?.getBooleanExtra("stop", false) == true) ArcDeskService.stop(this)
    }

    private fun startGlasses(scene: String? = null, still: Boolean = false, hud: String? = null) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            // the service runs either way; the permission only lets its notification show
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        ArcDeskService.start(this, scene, still, hud)
    }

    private fun idleText(): String = buildString {
        appendLine("service=stopped")
        for (d in AndroidDisplays.all(getSystemService(DisplayManager::class.java))) {
            appendLine("display ${d.id} \"${d.name}\"${if (d.presentation) " presentation" else ""} current=${d.currentMode}")
        }
    }
}
