package com.example.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class WatchReticleView(context: Context) : View(context) {
    private var regionNorm: RectF? = null

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(24, 0, 229, 255)
        style = Paint.Style.FILL
    }

    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFB300")
        style = Paint.Style.STROKE
        strokeWidth = dp(4f)
        strokeCap = Paint.Cap.ROUND
    }

    fun setNormalizedRegion(rect: RectF?) {
        regionNorm = rect?.let { RectF(it) }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val norm = regionNorm ?: return
        val left = norm.left * width
        val top = norm.top * height
        val right = norm.right * width
        val bottom = norm.bottom * height
        val box = RectF(left, top, right, bottom)
        canvas.drawRect(box, fillPaint)
        canvas.drawRect(box, borderPaint)

        val cornerLen = min(dp(20f), min(box.width(), box.height()) / 3f)
        // Top-left
        canvas.drawLine(left, top, left + cornerLen, top, cornerPaint)
        canvas.drawLine(left, top, left, top + cornerLen, cornerPaint)
        // Top-right
        canvas.drawLine(right - cornerLen, top, right, top, cornerPaint)
        canvas.drawLine(right, top, right, top + cornerLen, cornerPaint)
        // Bottom-left
        canvas.drawLine(left, bottom - cornerLen, left, bottom, cornerPaint)
        canvas.drawLine(left, bottom, left + cornerLen, bottom, cornerPaint)
        // Bottom-right
        canvas.drawLine(right - cornerLen, bottom, right, bottom, cornerPaint)
        canvas.drawLine(right, bottom - cornerLen, right, bottom, cornerPaint)
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)
}

class AreaSelectorContainer(
    context: Context,
    initialRegion: RectF?,
    private val onConfirm: (RectF) -> Unit,
    private val onFullScreen: () -> Unit,
    private val onCancel: () -> Unit
) : FrameLayout(context) {

    private val drawSurface = SelectionCanvasView(context, initialRegion)

    init {
        addView(
            drawSurface,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                setColor(Color.argb(235, 18, 24, 38))
                cornerRadius = dp(18f)
                setStroke(dp(1f).toInt(), Color.parseColor("#28334A"))
            }
            setPadding(dp(14f).toInt(), dp(10f).toInt(), dp(14f).toInt(), dp(12f).toInt())
        }

        val hint = TextView(context).apply {
            text = "Drag on screen to choose OCR watch area"
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 13f
            gravity = Gravity.CENTER
        }
        bar.addView(hint)

        val buttonsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8f).toInt(), 0, 0)
        }

        fun makeBtn(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): Button {
            return Button(context).apply {
                text = label
                isAllCaps = false
                textSize = 12f
                setTextColor(Color.parseColor(fgHex))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(bgHex))
                    cornerRadius = dp(10f)
                }
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(38f).toInt()
                ).apply {
                    marginStart = dp(4f).toInt()
                    marginEnd = dp(4f).toInt()
                }
                layoutParams = lp
                setPadding(dp(12f).toInt(), 0, dp(12f).toInt(), 0)
                setOnClickListener { onClick() }
            }
        }

        buttonsRow.addView(makeBtn("Cancel", "#1C2438", "#94A3B8") { onCancel() })
        buttonsRow.addView(makeBtn("Full Screen", "#3A2900", "#FFB300") { onFullScreen() })
        buttonsRow.addView(makeBtn("Watch Area", "#00E5FF", "#001F26") {
            drawSurface.getNormalizedRect()?.let(onConfirm) ?: onFullScreen()
        })

        bar.addView(buttonsRow)

        val barParams = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(36f).toInt()
        }
        addView(bar, barParams)
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

    private class SelectionCanvasView(
        context: Context,
        private val initialNorm: RectF?
    ) : View(context) {

        private var selectionPx: RectF? = null
        private var startX = 0f
        private var startY = 0f

        private val dimPaint = Paint().apply {
            color = Color.argb(130, 6, 10, 18)
            style = Paint.Style.FILL
        }
        private val clearBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(32, 0, 229, 255)
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5FF")
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (selectionPx == null && w > 0 && h > 0) {
                selectionPx = if (initialNorm != null) {
                    RectF(
                        initialNorm.left * w,
                        initialNorm.top * h,
                        initialNorm.right * w,
                        initialNorm.bottom * h
                    )
                } else {
                    RectF(w * 0.15f, h * 0.25f, w * 0.85f, h * 0.55f)
                }
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    selectionPx = RectF(startX, startY, startX, startY)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val left = min(startX, event.x).coerceIn(0f, width.toFloat())
                    val top = min(startY, event.y).coerceIn(0f, height.toFloat())
                    val right = max(startX, event.x).coerceIn(0f, width.toFloat())
                    val bottom = max(startY, event.y).coerceIn(0f, height.toFloat())
                    selectionPx = RectF(left, top, right, bottom)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val r = selectionPx
                    if (r != null && (abs(r.width()) < 40f || abs(r.height()) < 40f)) {
                        // Tap without dragging keeps a sensible box centered on tap
                        val halfW = width * 0.3f
                        val halfH = height * 0.12f
                        val cx = event.x.coerceIn(halfW, max(halfW, width - halfW))
                        val cy = event.y.coerceIn(halfH, max(halfH, height - halfH))
                        selectionPx = RectF(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
                        invalidate()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
            val box = selectionPx ?: return
            if (box.width() > 4f && box.height() > 4f) {
                canvas.drawRect(box, clearBoxPaint)
                canvas.drawRect(box, strokePaint)
            }
        }

        fun getNormalizedRect(): RectF? {
            val box = selectionPx ?: return null
            if (width <= 0 || height <= 0) return null
            if (box.width() < 24f || box.height() < 24f) return null
            return RectF(
                (box.left / width).coerceIn(0f, 1f),
                (box.top / height).coerceIn(0f, 1f),
                (box.right / width).coerceIn(0f, 1f),
                (box.bottom / height).coerceIn(0f, 1f)
            )
        }
    }
}
