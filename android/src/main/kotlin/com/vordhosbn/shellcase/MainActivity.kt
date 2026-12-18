package com.vordhosbn.shellcase

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.vordhosbn.shellcase.runtime.CortexRuntime
import com.vordhosbn.shellcase.tools.AndroidAccess
import com.vordhosbn.shellcase.ui.HostScreen

class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var screen: HostScreen
    private val tick = object : Runnable {
        override fun run() {
            screen.refresh()
            main.postDelayed(this, 350)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runtime = CortexRuntime(this)
        screen = HostScreen(this, HostService.sessions, runtime.workspace, { runtime.ready },
            ::start, savedInstanceState?.getInt("page") ?: 0)
        setContentView(screen.root)
    }

    private fun start(job: Job, input: String) {
        HostService.launch(this, job, input)
        if (job == Job.SERVE) AndroidAccess.requestNotifications(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("page", screen.page)
        super.onSaveInstanceState(outState)
    }

    // Re-read installed files when returning to the UI, including after process death.
    override fun onResume() {
        super.onResume()
        screen.refresh(force = true)
        main.postDelayed(tick, 350)
    }

    override fun onPause() {
        main.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        screen.dismiss()
        super.onDestroy()
    }
}
