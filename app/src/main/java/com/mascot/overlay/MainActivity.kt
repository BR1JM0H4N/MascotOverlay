package com.mascot.overlay

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import java.io.File
import java.io.InputStream
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("m", MODE_PRIVATE) }
    private val dir by lazy { File(filesDir, "clips").apply { mkdirs() } }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 0)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }
        fun button(t: String, f: () -> Unit) = box.addView(Button(this).apply { text = t; setOnClickListener { f() } })

        button("Start / refresh overlay") { start() }
        button("Stop overlay") { stopService(Intent(this, OverlayService::class.java)) }
        button("Import MP4 file") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("video/mp4").addCategory(Intent.CATEGORY_OPENABLE), 1)
        }
        button("Import from URL") {
            val input = EditText(this).apply { hint = "https://…/clip.mp4" }
            AlertDialog.Builder(this).setView(input).setPositiveButton("Download") { _, _ ->
                val url = input.text.toString().trim()
                save { URL(url).openStream() }
            }.show()
        }
        button("Choose mascot") {
            val files = dir.listFiles().orEmpty().sortedBy { it.name }
            AlertDialog.Builder(this).setItems(files.map { it.name }.toTypedArray()) { _, i ->
                prefs.edit().putString("clip", files[i].name).apply(); start()
            }.show()
        }
        box.addView(TextView(this).apply { text = "Size (applies on release)" })
        box.addView(SeekBar(this).apply {
            max = 90
            progress = prefs.getInt("size", 35) - 10
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {}
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {
                    prefs.edit().putInt("size", s.progress + 10).apply(); start()
                }
            })
        })
        setContentView(box)
    }

    private fun start() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } else if (dir.listFiles().isNullOrEmpty()) {
            toast("Import a clip first")
        } else startForegroundService(Intent(this, OverlayService::class.java))
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (req == 1 && res == RESULT_OK) save { contentResolver.openInputStream(uri)!! }
    }

    private fun save(open: () -> InputStream) = thread {
        val name = "clip_${System.currentTimeMillis()}.mp4"
        val tmp = File(cacheDir, name)
        val ok = runCatching {
            open().use { i -> tmp.outputStream().use { i.copyTo(it) } }
            check(tmp.renameTo(File(dir, name)))
        }.isSuccess
        runOnUiThread {
            if (ok) { prefs.edit().putString("clip", name).apply(); start() } else toast("Import failed")
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
