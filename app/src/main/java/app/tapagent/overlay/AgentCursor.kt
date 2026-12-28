package app.tapagent.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import app.tapagent.R
import kotlin.math.roundToInt

/**
 * Ajan imleci ("ajan mause"). Joyride'ın (MIT, Copyright (c) 2026 Thomas Dimson and contributors)
 * SkydivePointer + CursorIdle tasarımından uyarlanmıştır: imleç ucu, nabız ve enjekte edilen
 * dokunma aynı ekran koordinatını paylaşır. Yalnızca görseller hareket eder; jest teslimi
 * animasyonu beklemez.
 *
 * - [setActive] true: imleç ekranın sol-orta üstünde (x=%38, y=1/3) belirir ve hafifçe sallanır;
 *   false: solar, sallanma durur.
 * - [point]: imleci hedefe süzdürür; press=true ise varışta nabız ve basma hareketi verir.
 * - [swipe]: başlangıca yerleşir, süre boyunca sona süzülür, varışta nabız verir.
 * - [label]: imlecin yanında kısa bir durum etiketi gösterir (ör. "Yazıyor").
 */
class AgentCursor(context: Context) : FrameLayout(context) {
    private val d = resources.displayMetrics.density
    private val glide = PathInterpolator(.2f, 0f, .15f, 1f)
    private val ink = 0xff161522.toInt()
    // Yalnızca görsel konum; giriş yetkisi ve jest koordinatları geçerli pencereye aittir.
    private var destination: PointF? = null
    private var available = false
    // 44dp kutu içinde imlecin yuvarlak ucu (4dp, 4dp).
    private val cursor = ImageView(context).apply {
        setImageResource(R.drawable.cursor)
        setLayerType(LAYER_TYPE_SOFTWARE, Paint().apply {
            setShadowLayer(2.5f * d, 0f, 1f * d, 0xbd10142c.toInt())
        })
    }
    // Yalnızca dönüşü canlandır (uç etrafında). Süzülme ve basma kendi öteleme/ölçeğini yönetir.
    private val idle = CursorIdle()
    private val rocking = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = CursorIdle.PERIOD_MS
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { cursor.rotation = idle.angle(it.currentPlayTime) }
    }
    private val pulse = object : View(context) {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        override fun onDraw(canvas: Canvas) {
            pen.color = ink
            pen.strokeWidth = 5 * d
            canvas.drawCircle(width / 2f, height / 2f, 27 * d, pen)
            pen.color = Color.WHITE
            pen.strokeWidth = 3 * d
            canvas.drawCircle(width / 2f, height / 2f, 27 * d, pen)
        }
    }
    private var labelView: TextView? = null
    private val hideLabel = Runnable { fadeLabel() }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        clipChildren = false
        layoutDirection = LAYOUT_DIRECTION_LTR
        addView(pulse, (62 * d).toInt(), (62 * d).toInt())
        addView(cursor, (44 * d).toInt(), (44 * d).toInt())
        cursor.pivotX = 4 * d
        cursor.pivotY = 4 * d
        setActive(false)
    }

    /** Ajan etkin (dinliyor ya da komut çalışıyor) olduğunda imleci gösterir; değilse gizler. */
    fun setActive(active: Boolean) {
        available = active
        pulse.animate().cancel()
        pulse.alpha = 0f
        if (active) {
            showIfReady()
        } else {
            dismissLabel()
            cursor.animate().cancel()
            cursor.alpha = 0f
            stopIdle()
        }
    }

    private fun stopIdle() {
        rocking.cancel()
        cursor.rotation = 0f
        idle.reset()
    }

    override fun onDetachedFromWindow() {
        stopIdle()
        removeCallbacks(hideLabel)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw > 0 && oldh > 0) {
            cursor.animate().cancel()
            cursor.alpha = 0f
            destination = null
            dismissLabel()
        }
        showIfReady()
    }

    private fun showIfReady() {
        if (!available || width == 0 || height == 0) return
        if (cursor.alpha == 0f) {
            val last = destination
            // Park konumu: ekranın sol tarafında, kürenin yanı (başlık ve metinlerin üstünü kapatmaz).
            val startX = width * .13f
            val startY = height * .20f
            move(last?.x ?: startX, last?.y ?: startY, false, 0)
        }
        if (!rocking.isStarted && ValueAnimator.areAnimatorsEnabled()) rocking.start()
    }

    /** Dokunma hedefi: imleç hedefe süzülür; press ise nabız atar. */
    fun point(x: Float, y: Float, press: Boolean = false, travelMs: Long = 100L) {
        if (!available || !x.isFinite() || !y.isFinite()) return
        dismissLabel()
        move(x, y, press, travelMs)
    }

    /** Kaydırma: başlangıca yerleşir, süre boyunca sona süzülür ve varışta nabız atar. */
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        if (!available) return
        if (!x1.isFinite() || !y1.isFinite() || !x2.isFinite() || !y2.isFinite()) return
        if (width == 0 || height == 0) return
        dismissLabel()
        cursor.animate().cancel()
        cursor.scaleX = if (x1 + 41 * d > width) -1f else 1f
        cursor.scaleY = if (y1 + 41 * d > height) -1f else 1f
        cursor.translationX = x1 - cursor.pivotX
        cursor.translationY = y1 - cursor.pivotY
        cursor.alpha = 1f
        destination = PointF(x2, y2)
        val travel = durationMs.coerceIn(80L, 2000L)
        if (rocking.isStarted) idle.move(rocking.currentPlayTime, travel)
        val sx = if (x2 + 41 * d > width) -1f else 1f
        val sy = if (y2 + 41 * d > height) -1f else 1f
        cursor.animate().translationX(x2 - cursor.pivotX).translationY(y2 - cursor.pivotY)
            .setDuration(travel).setInterpolator(glide)
            .withEndAction { pressAt(x2, y2, sx, sy) }
            .start()
    }

    private fun move(x: Float, y: Float, press: Boolean, travelMs: Long) {
        val moved = destination?.equals(x, y) != true
        if (moved) destination = PointF(x, y)
        if (width == 0 || height == 0) return
        if (rocking.isStarted && (moved || press)) {
            idle.move(rocking.currentPlayTime, if (press) maxOf(travelMs, PRESS_MS) else travelMs)
        }
        val left = x - cursor.pivotX
        val top = y - cursor.pivotY
        val sx = if (x + 41 * d > width) -1f else 1f
        val sy = if (y + 41 * d > height) -1f else 1f
        // Taşma durumunda imleç aynalanır; iki eksen bağımsız ölçeklenir ki basma, yola çıkan
        // süzülmeyi iptal etmesin ya da enjekte edilen jesti geciktirmesin.
        if (moved || cursor.alpha == 0f) {
            cursor.animate().cancel()
            cursor.scaleX = sx
            cursor.scaleY = sy
            if (cursor.alpha == 0f) {
                cursor.translationX = left
                cursor.translationY = top
                cursor.alpha = 1f
            } else {
                cursor.animate().translationX(left).translationY(top)
                    .setDuration(travelMs.coerceAtLeast(0L)).setInterpolator(glide).start()
            }
        }
        if (!press) return
        pressAt(x, y, sx, sy)
    }

    private fun pressAt(x: Float, y: Float, sx: Float, sy: Float) {
        pulse.animate().cancel()
        pulse.translationX = x - 31 * d
        pulse.translationY = y - 31 * d
        pulse.alpha = 1f
        pulse.scaleX = .25f
        pulse.scaleY = .25f
        pulse.animate().scaleX(1f).scaleY(1f).alpha(0f).setDuration(310).start()
        cursor.scaleX = sx * .82f
        cursor.scaleY = sy * .74f
        cursor.animate().scaleX(sx).scaleY(sy).setDuration(PRESS_MS)
            .setInterpolator(OvershootInterpolator(2f)).start()
    }

    /** İmlecin yanında kısa bir durum etiketi gösterir (ör. "Yazıyor", "Uygulama açılıyor…"). */
    fun label(text: String) {
        val clean = text.trim().take(MAX_LABEL)
        if (clean.isEmpty() || !available || width == 0 || height == 0) return
        val view = labelView ?: TextView(context).apply {
            background = GradientDrawable().apply {
                setColor(0xf2101014.toInt())
                cornerRadius = 18 * d
                setStroke(maxOf(1, d.toInt()), 0x55ffffff)
            }
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            includeFontPadding = false
            gravity = Gravity.CENTER
            setPadding((14 * d).roundToInt(), (8 * d).roundToInt(), (14 * d).roundToInt(), (8 * d).roundToInt())
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            alpha = 0f
        }.also { labelView = it }
        view.text = clean
        if (view.parent == null) {
            addView(view, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START))
        }
        view.animate().cancel()
        view.alpha = 0f
        view.measure(
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
        val tipX = destination?.x ?: (width * .38f)
        val tipY = destination?.y ?: (height / 3f)
        val margin = 8 * d
        val lx = (tipX + 30 * d).coerceAtMost(width - view.measuredWidth - margin).coerceAtLeast(margin)
        val ly = (tipY - view.measuredHeight / 2f).coerceAtLeast(margin)
            .coerceAtMost((height - view.measuredHeight - margin).coerceAtLeast(margin))
        view.translationX = lx
        view.translationY = ly
        view.animate().alpha(1f).setDuration(140).start()
        removeCallbacks(hideLabel)
        postDelayed(hideLabel, LABEL_MS)
    }

    private fun fadeLabel() {
        labelView?.animate()?.alpha(0f)?.setDuration(300)?.start()
    }

    private fun dismissLabel() {
        removeCallbacks(hideLabel)
        labelView?.let {
            it.animate().cancel()
            it.alpha = 0f
        }
    }

    private companion object {
        const val PRESS_MS = 190L
        const val LABEL_MS = 1800L
        const val MAX_LABEL = 48
    }
}
