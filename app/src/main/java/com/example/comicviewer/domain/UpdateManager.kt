package com.example.comicviewer.domain

import android.app.Activity
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import com.example.comicviewer.R
import com.example.comicviewer.ui.col
import com.example.comicviewer.ui.createSheet
import com.example.comicviewer.ui.dp
import com.example.comicviewer.ui.pillButton
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** GitHub 릴리스 최신 버전 확인 및 APK 다운로드·설치 관리 */
class UpdateManager(
    private val activity: Activity,
    private val sheetWidth: () -> Int
) {
    private val relBase = "https://github.com/mbt030809-debug/comic-viewer2/releases/download/latest/"
    private var receiver: BroadcastReceiver? = null

    fun check() {
        Thread {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(relBase + "version.txt").openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val remote = conn.inputStream.bufferedReader().use { it.readText() }.trim().toIntOrNull() ?: return@Thread
                @Suppress("DEPRECATION")
                val cur = activity.packageManager.getPackageInfo(activity.packageName, 0).versionCode
                if (remote > cur) {
                    activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed) showSheet() }
                }
            } catch (_: Exception) {
                // 오프라인 등: 조용히 넘어감
            } finally {
                conn?.disconnect()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun showSheet() {
        val ui = activity.createSheet("새 버전", null, sheetWidth(), ViewGroup.LayoutParams.WRAP_CONTENT)
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(activity.dp(16), activity.dp(4), activity.dp(16), activity.dp(20))
        }
        row.addView(
            activity.pillButton("나중에", R.drawable.bg_btn_tonal, activity.col(R.color.txt)).apply {
                setOnClickListener { ui.dialog.dismiss() }
            },
            LinearLayout.LayoutParams(0, activity.dp(50), 1f).apply { marginEnd = activity.dp(8) }
        )
        row.addView(
            activity.pillButton("업데이트", R.drawable.bg_btn_accent, activity.col(R.color.on_accent)).apply {
                setOnClickListener { ui.dialog.dismiss(); startDownload() }
            },
            LinearLayout.LayoutParams(0, activity.dp(50), 1.4f)
        )
        ui.root.addView(row)
        ui.dialog.show()
    }

    private fun startDownload() {
        try {
            File(activity.getExternalFilesDir(null), "update.apk").delete()
            val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val mime = "application/vnd.android.package-archive"
            val id = dm.enqueue(
                DownloadManager.Request(Uri.parse(relBase + "comic-viewer.apk"))
                    .setTitle("만화 뷰어 업데이트")
                    .setMimeType(mime)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalFilesDir(activity, null, "update.apk")
            )
            Toast.makeText(activity, "내려받는 중", Toast.LENGTH_SHORT).show()
            unregister()
            val r = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, i: Intent) {
                    if (i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1) != id) return
                    unregister()
                    val uri = dm.getUriForDownloadedFile(id)
                    if (uri == null) {
                        Toast.makeText(activity, "내려받기 실패", Toast.LENGTH_SHORT).show()
                        return
                    }
                    activity.startActivity(
                        Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, mime)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
            receiver = r
            val f = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
            if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(r, f, Context.RECEIVER_EXPORTED)
            else activity.registerReceiver(r, f)
        } catch (_: Exception) {
            Toast.makeText(activity, "업데이트 실패", Toast.LENGTH_SHORT).show()
        }
    }

    fun unregister() {
        receiver?.let { try { activity.unregisterReceiver(it) } catch (_: Exception) {} }
        receiver = null
    }
}
