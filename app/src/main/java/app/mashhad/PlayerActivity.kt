package app.mashhad
import android.net.Uri
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.core.view.*
import org.videolan.libvlc.*
import org.videolan.libvlc.util.VLCVideoLayout
import org.videolan.libvlc.interfaces.IMedia
import java.io.File
import kotlin.concurrent.thread

class PlayerActivity : ComponentActivity() {
  private lateinit var vlc: LibVLC
  private lateinit var player: MediaPlayer
  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    WindowCompat.setDecorFitsSystemWindows(window, false)
    WindowInsetsControllerCompat(window, window.decorView).apply {
      systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      hide(WindowInsetsCompat.Type.systemBars())
    }
    vlc = LibVLC(this, arrayListOf("--network-caching=2000", "--subsdec-encoding=UTF-8"))
    player = MediaPlayer(vlc)
    val video = VLCVideoLayout(this)
    val root = FrameLayout(this).apply { addView(video) }
    val bar = LinearLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR; setBackgroundColor(0x99000000.toInt()); setPadding(32, 8, 32, 8) }
    fun button(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() }; bar.addView(this, 150, -2) }
    button("-10") { player.time = maxOf(0, player.time - 10000) }
    button("⏯") { if (player.isPlaying) player.pause() else player.play() }
    button("+10") { player.time += 10000 }
    val seek = SeekBar(this).apply { max = 1000 }
    bar.addView(seek, LinearLayout.LayoutParams(0, -2, 1f))
    // التنقل بين مسارات الصوت والترجمة
    button("صوت") { player.audioTracks?.let { t -> player.audioTrack = t[(t.indexOfFirst { it.id == player.audioTrack } + 1) % t.size].id } }
    button("CC") { player.spuTracks?.let { t -> player.spuTrack = t[(t.indexOfFirst { it.id == player.spuTrack } + 1) % t.size].id } }
    root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    video.setOnClickListener { bar.visibility = if (bar.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
    seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
      override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) { if (user) player.position = v / 1000f }
      override fun onStartTrackingTouch(s: SeekBar) {}
      override fun onStopTrackingTouch(s: SeekBar) {}
    })
    setContentView(root)
    player.attachViews(video, null, true, false)
    player.setEventListener { e ->
      if (e.type == MediaPlayer.Event.PositionChanged) runOnUiThread { seek.progress = (e.positionChanged * 1000).toInt() }
      if (e.type == MediaPlayer.Event.EncounteredError) runOnUiThread { Toast.makeText(this, "تعذر التشغيل", Toast.LENGTH_LONG).show() }
    }
    onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
      override fun handleOnBackPressed() = finish()
    })
    if (intent.data != null || intent.getStringExtra("type") == "live") { start(null); return }
    val loading = TextView(this).apply { text = "جاري تحميل الترجمة…"; setTextColor(-1) }
    root.addView(loading, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
    fun x(k: String) = intent.getStringExtra(k) ?: ""
    val w = Watch(x("url"), x("name"), x("id"), x("tmdb"), x("season"), x("episode"))
    thread {
      val file = runCatching { Subs.fetch(this, w) }.getOrNull()
      runOnUiThread {
        if (isDestroyed || isFinishing) return@runOnUiThread
        root.removeView(loading)
        if (file == null) Toast.makeText(this, "ما لگيت ترجمة عربية", Toast.LENGTH_SHORT).show()
        start(file)
      }
    }
  }
  private var started = false
  private fun start(sub: File?) {
    started = true
    val local = intent.data
    val media = if (local != null) Media(vlc, contentResolver.openAssetFileDescriptor(local, "r")!!)
      else Media(vlc, Uri.parse(intent.getStringExtra("url")))
    media.setHWDecoderEnabled(true, false)
    val resume = intent.getIntExtra("resume", 0)
    if (resume > 0) media.addOption(":start-time=$resume")
    player.media = media; media.release(); player.play()
    sub?.let { player.addSlave(IMedia.Slave.Type.Subtitle, Uri.fromFile(it), true) }
  }
  override fun finish() {
    if (started) setResult(RESULT_OK, android.content.Intent()
      .putExtra("pos", player.time / 1000).putExtra("dur", player.length / 1000))
    super.finish()
  }
  override fun onStop() { super.onStop(); if (started) player.pause() else finish() }
  override fun onDestroy() { super.onDestroy(); player.setEventListener(null); player.stop(); player.detachViews(); player.release(); vlc.release() }
}
