package com.hawkii.jevwatcher.ui

import android.content.ContentUris
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.animation.Animation
import android.view.animation.ScaleAnimation
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.hawkii.jevwatcher.guard.SelfActivityTracker
import com.hawkii.jevwatcher.guard.WatcherConfig
import java.util.concurrent.Executors

/**
 * Full-screen Editorial Cooldown Overlay with optional Local Gallery Photo Shuffle:
 *  - Shuffles & crossfades through user-picked photos or device gallery images
 *    behind a dark glass scrim (100% local, zero network).
 *  - Falls back to The Watcher's Jet Black + Electric Yellow + Burnt Orange theme.
 */
class TimeLockOverlayActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_CATEGORY = "extra_category"
        const val EXTRA_REASON = "extra_reason"
        const val EXTRA_SECONDS = "extra_seconds"
        private const val SHUFFLE_INTERVAL_MS = 3500L
    }

    private var timer: CountDownTimer? = null
    private var canDismiss = false
    private lateinit var subtitleView: TextView
    private lateinit var countdownView: TextView
    private lateinit var dismissBtn: TextView
    private lateinit var progressBar: View
    private lateinit var photoLayerA: ImageView
    private lateinit var photoLayerB: ImageView
    private lateinit var photoScrim: View

    private val handler = Handler(Looper.getMainLooper())
    private val photoExecutor = Executors.newSingleThreadExecutor()
    private var photoUris: List<Uri> = emptyList()
    private var photoIdx = 0
    private var showingLayerA = true
    private var activeBitmapA: Bitmap? = null
    private var activeBitmapB: Bitmap? = null

    private val shuffleRunnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || photoUris.isEmpty()) return
            showNextShuffledPhoto()
            if (photoUris.size > 1) {
                handler.postDelayed(this, SHUFFLE_INTERVAL_MS)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (canDismiss) finish()
            }
        })

        val dp = { v: Int -> WatcherTheme.dp(this, v) }

        val frameRoot = FrameLayout(this).apply {
            setBackgroundColor(WatcherTheme.BG_ROOT)
        }

        // 1. Crossfading Gallery Photo Backdrop Layers
        photoLayerA = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        photoLayerB = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        // Dark translucent glass scrim so countdown & copy stay crisp over any photo
        photoScrim = View(this).apply {
            setBackgroundColor(Color.parseColor("#B80A0A0A"))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        frameRoot.addView(photoLayerA)
        frameRoot.addView(photoLayerB)
        frameRoot.addView(photoScrim)

        // 2. Centered Content Column
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(48), dp(28), dp(48))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }

        val badge = TextView(this).apply {
            text = "THE WATCHER • ON-DEVICE"
            setTextColor(WatcherTheme.BG_ROOT)
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = WatcherTheme.roundedBg(this@TimeLockOverlayActivity, WatcherTheme.ACCENT_YELLOW, dp(999), WatcherTheme.ACCENT_YELLOW)
            setPadding(dp(14), dp(5), dp(14), dp(5))
        }

        val title = TextView(this).apply {
            text = "Pause & Breathe"
            setTextColor(Color.WHITE)
            textSize = 32f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, dp(10))
        }

        subtitleView = TextView(this).apply {
            setTextColor(WatcherTheme.TEXT_SECONDARY)
            textSize = 14.5f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(28))
        }

        countdownView = TextView(this).apply {
            setTextColor(WatcherTheme.ACCENT_ORANGE)
            textSize = 60f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(32))
        }

        dismissBtn = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(28), dp(13), dp(28), dp(13))
            setOnClickListener {
                if (canDismiss) finish()
            }
        }

        content.addView(badge)
        content.addView(title)
        content.addView(subtitleView)
        content.addView(countdownView)
        content.addView(dismissBtn)
        frameRoot.addView(content)

        // 3. Bottom Shrinking Progress Bar
        progressBar = View(this).apply {
            setBackgroundColor(WatcherTheme.ACCENT_YELLOW)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dp(6),
                Gravity.BOTTOM,
            )
        }
        frameRoot.addView(progressBar)

        setContentView(frameRoot)
        applyIntentAndStartTimer(intent)
        loadGalleryShufflePhotos()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntentAndStartTimer(intent)
    }

    private fun applyIntentAndStartTimer(intent: Intent) {
        timer?.cancel()
        canDismiss = false
        val dp = { v: Int -> WatcherTheme.dp(this, v) }
        val category = intent.getStringExtra(EXTRA_CATEGORY) ?: "nsfw_block"
        val reason = intent.getStringExtra(EXTRA_REASON) ?: "Explicit content blocked locally"
        val seconds = intent.getIntExtra(EXTRA_SECONDS, 30).coerceIn(3, 300)

        subtitleView.text = "$reason\n($category)"
        countdownView.text = "${seconds}s"
        dismissBtn.isEnabled = false
        dismissBtn.text = "Cooldown Active..."
        dismissBtn.setTextColor(WatcherTheme.TEXT_SECONDARY)
        dismissBtn.background = WatcherTheme.roundedBg(this, WatcherTheme.BG_CARD_ALT, dp(14), WatcherTheme.BORDER_SUBTLE)

        progressBar.clearAnimation()
        val shrink = ScaleAnimation(
            1f, 0f, 1f, 1f,
            Animation.RELATIVE_TO_SELF, 0f,
            Animation.RELATIVE_TO_SELF, 0.5f,
        ).apply {
            duration = seconds * 1000L
            fillAfter = true
        }
        progressBar.startAnimation(shrink)

        timer = object : CountDownTimer(seconds * 1000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val rem = (millisUntilFinished / 1000L) + 1
                countdownView.text = "${rem}s"
            }

            override fun onFinish() {
                canDismiss = true
                countdownView.text = "Ready"
                dismissBtn.isEnabled = true
                dismissBtn.text = "Return Safely"
                dismissBtn.setTextColor(WatcherTheme.BG_ROOT)
                dismissBtn.background = WatcherTheme.roundedBg(
                    this@TimeLockOverlayActivity,
                    WatcherTheme.ACCENT_YELLOW,
                    dp(14),
                    WatcherTheme.ACCENT_YELLOW,
                )
            }
        }.start()
    }

    private fun loadGalleryShufflePhotos() {
        photoExecutor.execute {
            val collected = mutableListOf<Uri>()
            // 1. User-picked favorite photos (always preferred when selected)
            val picked = WatcherConfig.getOverlayPickedUris(applicationContext)
            for (u in picked) {
                runCatching { Uri.parse(u) }.getOrNull()?.let { collected.add(it) }
            }

            // 2. Full Device Gallery Shuffle (when enabled & permission granted)
            if (collected.isEmpty() && WatcherConfig.isOverlayGalleryShuffleEnabled(applicationContext)) {
                try {
                    val projection = arrayOf(MediaStore.Images.Media._ID)
                    val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC"
                    contentResolver.query(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        projection,
                        null,
                        null,
                        sortOrder,
                    )?.use { cursor ->
                        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                        var count = 0
                        while (cursor.moveToNext() && count < 60) {
                            val id = cursor.getLong(idCol)
                            collected.add(
                                ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                            )
                            count++
                        }
                    }
                } catch (_: Exception) {
                }
            }

            if (collected.isNotEmpty()) {
                collected.shuffle()
                handler.post {
                    if (isFinishing || isDestroyed) return@post
                    photoUris = collected
                    photoIdx = 0
                    photoScrim.visibility = View.VISIBLE
                    handler.removeCallbacks(shuffleRunnable)
                    handler.post(shuffleRunnable)
                }
            }
        }
    }

    private fun showNextShuffledPhoto() {
        if (photoUris.isEmpty()) return
        val uri = photoUris[photoIdx % photoUris.size]
        photoIdx++

        photoExecutor.execute {
            val bmp = decodeSampledUri(uri, 1080) ?: return@execute
            handler.post {
                if (isFinishing || isDestroyed) {
                    bmp.recycle()
                    return@post
                }
                if (showingLayerA) {
                    val old = activeBitmapA
                    activeBitmapA = bmp
                    photoLayerA.setImageBitmap(bmp)
                    photoLayerA.animate().alpha(1f).setDuration(650L).start()
                    photoLayerB.animate().alpha(0f).setDuration(650L).withEndAction {
                        old?.let { if (!it.isRecycled && it !== activeBitmapA) it.recycle() }
                    }.start()
                } else {
                    val old = activeBitmapB
                    activeBitmapB = bmp
                    photoLayerB.setImageBitmap(bmp)
                    photoLayerB.animate().alpha(1f).setDuration(650L).start()
                    photoLayerA.animate().alpha(0f).setDuration(650L).withEndAction {
                        old?.let { if (!it.isRecycled && it !== activeBitmapB) it.recycle() }
                    }.start()
                }
                showingLayerA = !showingLayerA
            }
        }
    }

    private fun decodeSampledUri(uri: Uri, maxDim: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            var sample = 1
            while ((opts.outWidth / sample) > maxDim || (opts.outHeight / sample) > maxDim) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        } catch (_: Exception) {
            null
        }
    }

    override fun onResume() {
        super.onResume()
        SelfActivityTracker.onActivityResumed()
    }

    override fun onPause() {
        SelfActivityTracker.onActivityPaused()
        super.onPause()
    }

    override fun onDestroy() {
        timer?.cancel()
        handler.removeCallbacks(shuffleRunnable)
        photoExecutor.shutdownNow()
        activeBitmapA?.let { if (!it.isRecycled) it.recycle() }
        activeBitmapB?.let { if (!it.isRecycled) it.recycle() }
        activeBitmapA = null
        activeBitmapB = null
        super.onDestroy()
    }
}
