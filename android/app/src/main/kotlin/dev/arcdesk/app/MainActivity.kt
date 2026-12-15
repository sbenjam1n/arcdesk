package dev.arcdesk.app

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

/** Placeholder until the app structure (execution plan 5.1): shows what the linked core offers. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = AppInfo.summary()
            textSize = 18f
            setPadding(48, 96, 48, 48)
        })
    }
}
