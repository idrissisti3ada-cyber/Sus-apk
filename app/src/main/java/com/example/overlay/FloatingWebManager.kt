package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.abs

class FloatingWebManager(
    private val context: Context,
    private val windowManager: WindowManager,
    private val scope: CoroutineScope
) {
    private val webViews = LinkedHashMap<String, WebView>()
    private val pendingCodesByPage = LinkedHashMap<String, String>()
    private val loadedPages = HashSet<String>()

    private var windowRoot: LinearLayout? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var tabsRow: LinearLayout? = null
    private var webContainer: FrameLayout? = null
    private var statusLabel: TextView? = null
    private var dragHintLabel: TextView? = null

    private var webBubbleView: FrameLayout? = null
    private var webBubbleParams: WindowManager.LayoutParams? = null

    private var isShown = false
    private var isCollapsed = false

    private val overlayType: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    init {
        scope.launch(Dispatchers.Main) {
            OverlayStateStore.webPages.collectLatest { pages ->
                syncWebViews(pages)
                refreshTabs(pages, OverlayStateStore.activeWebPageId.value)
            }
        }
        scope.launch(Dispatchers.Main) {
            OverlayStateStore.activeWebPageId.collectLatest { activeId ->
                showSelectedWebView(activeId)
                refreshTabs(OverlayStateStore.webPages.value, activeId)
            }
        }
    }

    fun showWindow() {
        if (isShown && !isCollapsed) return
        removeWebBubble()
        ensureWindowCreated()
        isShown = true
        isCollapsed = false
        OverlayStateStore.setWebWindowState(visible = true, collapsedBubble = false)
        syncWebViews(OverlayStateStore.webPages.value)
        showSelectedWebView(OverlayStateStore.activeWebPageId.value)
    }

    fun collapseToBorderBubble(dockLeft: Boolean) {
        removeWindowOnly()
        ensureWebBubbleCreated(dockLeft)
        isShown = true
        isCollapsed = true
        OverlayStateStore.setWebWindowState(visible = true, collapsedBubble = true)
    }

    fun hideAll() {
        removeWindowOnly()
        removeWebBubble()
        isShown = false
        isCollapsed = false
        OverlayStateStore.setWebWindowState(visible = false, collapsedBubble = false)
    }

    fun destroy() {
        hideAll()
        webViews.values.forEach { wv ->
            wv.stopLoading()
            wv.destroy()
        }
        webViews.clear()
        loadedPages.clear()
        pendingCodesByPage.clear()
    }

    fun reloadPage(pageId: String) {
        loadedPages.remove(pageId)
        webViews[pageId]?.loadUrl(TARGET_REDEEM_URL)
    }

    fun dispatchCodeToPage(pageId: String, code: String, onResult: (Boolean) -> Unit) {
        // Ensure WebView exists even if floating window is hidden or collapsed
        val slot = OverlayStateStore.webPages.value.firstOrNull { it.id == pageId }
        val wv = getOrCreateWebView(pageId, slot?.url ?: TARGET_REDEEM_URL)
        pendingCodesByPage[pageId] = code
        if (loadedPages.contains(pageId)) {
            injectPasteAndConfirm(wv, pageId, code, onResult)
        } else {
            // Will auto-inject inside onPageFinished; also try short delayed fallback
            wv.postDelayed({
                val pending = pendingCodesByPage[pageId]
                if (pending == code) {
                    injectPasteAndConfirm(wv, pageId, code, onResult)
                }
            }, 1500L)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun getOrCreateWebView(pageId: String, url: String): WebView {
        webViews[pageId]?.let { return it }
        val wv = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = false

                override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                    super.onPageFinished(view, loadedUrl)
                    loadedPages.add(pageId)
                    val pendingCode = pendingCodesByPage[pageId]
                    if (pendingCode != null && view != null) {
                        injectPasteAndConfirm(view, pageId, pendingCode) { confirmed ->
                            OverlayStateStore.markPageDispatchResult(pageId, pendingCode, confirmed)
                        }
                    }
                }
            }
            loadUrl(url)
        }
        webViews[pageId] = wv
        return wv
    }

    private fun injectPasteAndConfirm(
        webView: WebView,
        pageId: String,
        code: String,
        onResult: (Boolean) -> Unit
    ) {
        val safeCode = JSONObject.quote(code)
        val js = """
            (function() {
              try {
                var code = $safeCode;
                var inputs = Array.from(document.querySelectorAll('input, textarea')).filter(function(el) {
                  var t = (el.type || '').toLowerCase();
                  if (t === 'hidden' || t === 'submit' || t === 'button' || t === 'checkbox' || t === 'radio') return false;
                  var rect = el.getBoundingClientRect();
                  return rect.width > 0 && rect.height > 0;
                });
                var target = inputs.find(function(el) {
                  var hint = ((el.placeholder || '') + ' ' + (el.name || '') + ' ' + (el.id || '')).toLowerCase();
                  return /code|codigo|código|redeem|resgatar|cupom|key|pin|token/.test(hint);
                }) || inputs[0];

                if (!target) {
                  return JSON.stringify({ pasted: false, clicked: false });
                }

                target.focus();
                var proto = target.tagName === 'TEXTAREA' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
                var descriptor = Object.getOwnPropertyDescriptor(proto, 'value');
                if (descriptor && descriptor.set) {
                  descriptor.set.call(target, code);
                } else {
                  target.value = code;
                }
                target.dispatchEvent(new Event('input', { bubbles: true }));
                target.dispatchEvent(new Event('change', { bubbles: true }));
                target.dispatchEvent(new KeyboardEvent('keyup', { bubbles: true, key: 'Enter' }));

                var buttons = Array.from(document.querySelectorAll('button, input[type="submit"], input[type="button"], [role="button"], a'));
                var confirmBtn = buttons.find(function(btn) {
                  var txt = ((btn.innerText || btn.textContent || btn.value || btn.getAttribute('aria-label') || '')).toLowerCase().trim();
                  return txt.indexOf('confirmar') !== -1 || txt === 'confirm';
                }) || buttons.find(function(btn) {
                  return (btn.type || '').toLowerCase() === 'submit';
                });

                if (confirmBtn) {
                  confirmBtn.click();
                  return JSON.stringify({ pasted: true, clicked: true });
                }
                return JSON.stringify({ pasted: true, clicked: false });
              } catch (e) {
                return JSON.stringify({ pasted: false, clicked: false, error: String(e) });
              }
            })();
        """.trimIndent()

        webView.post {
            webView.evaluateJavascript(js) { raw ->
                pendingCodesByPage.remove(pageId)
                val success = try {
                    val cleaned = raw?.trim()?.removeSurrounding("\"")
                        ?.replace("\\\"", "\"")
                        ?.replace("\\\\", "\\") ?: "{}"
                    val obj = JSONObject(cleaned)
                    obj.optBoolean("pasted", false)
                } catch (_: Exception) {
                    false
                }
                OverlayStateStore.markPageDispatchResult(pageId, code, success)
                onResult(success)
            }
        }
    }

    private fun syncWebViews(pages: List<WebPageSlot>) {
        val activeIds = pages.map { it.id }.toSet()
        val removed = webViews.keys.filter { it !in activeIds }
        for (id in removed) {
            webViews.remove(id)?.let { wv ->
                webContainer?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            }
            loadedPages.remove(id)
            pendingCodesByPage.remove(id)
        }
        for (page in pages) {
            getOrCreateWebView(page.id, page.url)
        }
        if (isShown && !isCollapsed) {
            showSelectedWebView(OverlayStateStore.activeWebPageId.value)
        }
    }

    private fun showSelectedWebView(activeId: String) {
        val container = webContainer ?: return
        val wv = webViews[activeId] ?: return
        if (wv.parent !== container) {
            (wv.parent as? FrameLayout)?.removeView(wv)
            container.removeAllViews()
            container.addView(
                wv,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }
        val activeSlot = OverlayStateStore.webPages.value.firstOrNull { it.id == activeId }
        statusLabel?.text = when {
            activeSlot?.assignedCode != null -> "P${activeSlot.pageNumber} · ${activeSlot.assignedCode} (${activeSlot.status.name})"
            else -> "P${activeSlot?.pageNumber ?: 1} · Ready"
        }
    }

    private fun ensureWindowCreated() {
        if (windowRoot != null) return

        val metrics = context.resources.displayMetrics
        val initW = (metrics.widthPixels * 0.84f).toInt().coerceAtLeast(dp(260f).toInt())
        val initH = (metrics.heightPixels * 0.50f).toInt().coerceAtLeast(dp(240f).toInt())

        val params = WindowManager.LayoutParams(
            initW,
            initH,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (metrics.widthPixels - initW) / 2
            y = (metrics.heightPixels - initH) / 3
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#121826"))
                cornerRadius = dp(16f)
                setStroke(dp(1.5f).toInt(), Color.parseColor("#00E5FF"))
            }
            elevation = dp(12f)
        }

        // Draggable header bar (drag to screen border collapses to bubble!)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#171F30"))
            setPadding(dp(10f).toInt(), dp(6f).toInt(), dp(6f).toInt(), dp(6f).toInt())
        }

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTxt = TextView(context).apply {
            text = "Redeem Multi-Page"
            setTextColor(Color.parseColor("#00E5FF"))
            textSize = 12f
        }
        val subTxt = TextView(context).apply {
            text = "Drag to edge to bubble"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 10f
        }
        statusLabel = subTxt
        dragHintLabel = titleTxt
        titleCol.addView(titleTxt)
        titleCol.addView(subTxt)
        header.addView(titleCol)

        fun headerBtn(label: String, colorHex: String, onClick: () -> Unit): TextView {
            return TextView(context).apply {
                text = label
                setTextColor(Color.parseColor(colorHex))
                textSize = 12f
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#243049"))
                    cornerRadius = dp(8f)
                }
                val lp = LinearLayout.LayoutParams(dp(30f).toInt(), dp(28f).toInt()).apply {
                    marginStart = dp(4f).toInt()
                }
                layoutParams = lp
                setOnClickListener { onClick() }
            }
        }

        header.addView(headerBtn("↻", "#F1F5F9") {
            reloadPage(OverlayStateStore.activeWebPageId.value)
        })
        header.addView(headerBtn("—", "#FFB300") {
            collapseToBorderBubble(dockLeft = (params.x + params.width / 2) < metrics.widthPixels / 2)
        })
        header.addView(headerBtn("✕", "#FF5252") {
            hideAll()
        })

        // Drag header to move; dropping near left/right edge collapses to floating bubble
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        header.setOnTouchListener { _, event ->
            val screenW = context.resources.displayMetrics.widthPixels
            val screenH = context.resources.displayMetrics.heightPixels
            val edgeMargin = dp(26f).toInt()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (startX + (event.rawX - downRawX).toInt())
                        .coerceIn(-params.width / 2, screenW - params.width / 2)
                    params.y = (startY + (event.rawY - downRawY).toInt())
                        .coerceIn(0, screenH - dp(80f).toInt())
                    windowManager.updateViewLayout(root, params)

                    val nearLeft = params.x <= -edgeMargin
                    val nearRight = (params.x + params.width) >= (screenW + edgeMargin)
                    dragHintLabel?.text = if (nearLeft || nearRight) {
                        "Release to collapse to bubble"
                    } else {
                        "Redeem Multi-Page"
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val nearLeft = params.x <= -edgeMargin
                    val nearRight = (params.x + params.width) >= (screenW + edgeMargin)
                    if (nearLeft || nearRight) {
                        collapseToBorderBubble(dockLeft = nearLeft)
                    } else {
                        dragHintLabel?.text = "Redeem Multi-Page"
                    }
                    true
                }
                else -> false
            }
        }
        root.addView(header)

        // Page Tab Strip
        val tabScroller = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#0D121D"))
            setPadding(dp(6f).toInt(), dp(4f).toInt(), dp(6f).toInt(), dp(4f).toInt())
        }
        val tabContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabsRow = tabContainer
        tabScroller.addView(tabContainer)
        root.addView(tabScroller)

        // WebView Container
        val webBox = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setBackgroundColor(Color.WHITE)
        }
        webContainer = webBox
        root.addView(webBox)

        // Bottom resize bar with right-corner resize grip
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#171F30"))
            setPadding(dp(10f).toInt(), dp(4f).toInt(), dp(8f).toInt(), dp(4f).toInt())
        }
        val urlBadge = TextView(context).apply {
            text = "reedem.privateproject.com.br"
            setTextColor(Color.parseColor("#64748B"))
            textSize = 10f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val resizeHandle = TextView(context).apply {
            text = "⤡ Resize"
            setTextColor(Color.parseColor("#00E5FF"))
            textSize = 11f
            setPadding(dp(10f).toInt(), dp(4f).toInt(), dp(6f).toInt(), dp(4f).toInt())
        }
        var resRawX = 0f
        var resRawY = 0f
        var resW = 0
        var resH = 0
        resizeHandle.setOnTouchListener { _, event ->
            val minW = dp(240f).toInt()
            val minH = dp(220f).toInt()
            val maxW = context.resources.displayMetrics.widthPixels
            val maxH = (context.resources.displayMetrics.heightPixels * 0.88f).toInt()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    resRawX = event.rawX
                    resRawY = event.rawY
                    resW = params.width
                    resH = params.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.width = (resW + (event.rawX - resRawX).toInt()).coerceIn(minW, maxW)
                    params.height = (resH + (event.rawY - resRawY).toInt()).coerceIn(minH, maxH)
                    windowManager.updateViewLayout(root, params)
                    true
                }
                else -> false
            }
        }
        footer.addView(urlBadge)
        footer.addView(resizeHandle)
        root.addView(footer)

        windowRoot = root
        windowParams = params
        windowManager.addView(root, params)
        refreshTabs(OverlayStateStore.webPages.value, OverlayStateStore.activeWebPageId.value)
    }

    private fun refreshTabs(pages: List<WebPageSlot>, activeId: String) {
        val row = tabsRow ?: return
        row.removeAllViews()
        for (page in pages) {
            val isSelected = page.id == activeId
            val statusDot = when (page.status) {
                DispatchStatus.READY -> ""
                DispatchStatus.PASTING -> "…"
                DispatchStatus.CONFIRMED -> "✓"
                DispatchStatus.INPUT_NOT_FOUND -> "!"
            }
            val pill = TextView(context).apply {
                text = "P${page.pageNumber}$statusDot"
                textSize = 11f
                setTextColor(
                    Color.parseColor(
                        when {
                            isSelected -> "#001F26"
                            page.status == DispatchStatus.CONFIRMED -> "#00E676"
                            else -> "#F1F5F9"
                        }
                    )
                )
                background = GradientDrawable().apply {
                    setColor(
                        Color.parseColor(
                            if (isSelected) "#00E5FF" else "#1C2438"
                        )
                    )
                    cornerRadius = dp(8f)
                }
                setPadding(dp(10f).toInt(), dp(5f).toInt(), dp(10f).toInt(), dp(5f).toInt())
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(6f).toInt()
                }
                layoutParams = lp
                setOnClickListener {
                    OverlayStateStore.setActiveWebPage(page.id)
                }
                setOnLongClickListener {
                    if (pages.size > 1) {
                        OverlayStateStore.removeWebPage(page.id)
                    }
                    true
                }
            }
            row.addView(pill)
        }

        val addBtn = TextView(context).apply {
            text = "+ Page"
            textSize = 11f
            setTextColor(Color.parseColor("#FFB300"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#3A2900"))
                cornerRadius = dp(8f)
            }
            setPadding(dp(10f).toInt(), dp(5f).toInt(), dp(10f).toInt(), dp(5f).toInt())
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(6f).toInt()
            }
            layoutParams = lp
            setOnClickListener {
                OverlayStateStore.addWebPage()
            }
        }
        row.addView(addBtn)

        val resetBtn = TextView(context).apply {
            text = "Reset"
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1C2438"))
                cornerRadius = dp(8f)
            }
            setPadding(dp(9f).toInt(), dp(5f).toInt(), dp(9f).toInt(), dp(5f).toInt())
            setOnClickListener {
                OverlayStateStore.resetPageBatch()
            }
        }
        row.addView(resetBtn)

        val activeSlot = pages.firstOrNull { it.id == activeId }
        statusLabel?.text = when {
            activeSlot?.assignedCode != null -> "P${activeSlot.pageNumber} · ${activeSlot.assignedCode} (${activeSlot.status.name})"
            else -> "P${activeSlot?.pageNumber ?: 1} · Ready (${pages.size} pages)"
        }
    }

    private fun ensureWebBubbleCreated(dockLeft: Boolean) {
        if (webBubbleView != null) return
        val sizePx = dp(52f).toInt()
        val screenW = context.resources.displayMetrics.widthPixels
        val screenH = context.resources.displayMetrics.heightPixels

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (dockLeft) dp(6f).toInt() else screenW - sizePx - dp(6f).toInt()
            y = (screenH * 0.42f).toInt()
        }

        val bubble = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#121826"))
                setStroke(dp(2.5f).toInt(), Color.parseColor("#FFB300"))
            }
            elevation = dp(10f)
        }

        val label = TextView(context).apply {
            text = "WEB\n${OverlayStateStore.webPages.value.size}P"
            setTextColor(Color.parseColor("#FFB300"))
            textSize = 10f
            gravity = Gravity.CENTER
        }
        bubble.addView(
            label,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        bubble.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > 10f || abs(dy) > 10f) moved = true
                    params.x = (startX + dx.toInt()).coerceIn(0, screenW - sizePx)
                    params.y = (startY + dy.toInt()).coerceIn(0, screenH - sizePx)
                    windowManager.updateViewLayout(bubble, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        showWindow()
                    }
                    true
                }
                else -> false
            }
        }

        webBubbleView = bubble
        webBubbleParams = params
        windowManager.addView(bubble, params)
    }

    private fun removeWindowOnly() {
        windowRoot?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        windowRoot = null
        windowParams = null
        tabsRow = null
        webContainer = null
        statusLabel = null
        dragHintLabel = null
    }

    private fun removeWebBubble() {
        webBubbleView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        webBubbleView = null
        webBubbleParams = null
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)
}
