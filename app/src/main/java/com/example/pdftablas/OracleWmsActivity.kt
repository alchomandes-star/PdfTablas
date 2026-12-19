package com.example.pdftablas

import com.example.pdftablas.OracleScripts.DEBUG_DUMP_SCRIPT
import com.example.pdftablas.OracleScripts.OPEN_MENU_SCRIPT
import com.example.pdftablas.OracleScripts.CLICK_CARTONES_SCRIPT
import com.example.pdftablas.OracleScripts.CARTONES_PAGE_SCRIPT
import com.example.pdftablas.OracleScripts.CAPTURE_SESSION_CONTEXT_SCRIPT
import com.example.pdftablas.OracleScripts.DIRECT_PACKING_LIST_SCRIPT_TEMPLATE
import com.example.pdftablas.OracleScripts.LPN_INFO_SCRIPT_TEMPLATE
import com.example.pdftablas.OracleScripts.ORACLE_IDLE_SCRIPT
import com.example.pdftablas.OracleScripts.ACTIVATE_CARTONES_TAB_SCRIPT
import com.example.pdftablas.OracleScripts.FILTER_PANEL_READY_SCRIPT
import com.example.pdftablas.OracleScripts.CLEAR_FILTERS_SCRIPT
import com.example.pdftablas.OracleScripts.OPEN_FILTERS_SCRIPT
import com.example.pdftablas.OracleScripts.FILL_LPN_SCRIPT_TEMPLATE
import com.example.pdftablas.OracleScripts.CLICK_SEARCH_SCRIPT
import com.example.pdftablas.OracleScripts.FIND_ROWS_SCRIPT_TEMPLATE
import com.example.pdftablas.OracleScripts.PREPARE_CSV_EXPORT_SCRIPT
import com.example.pdftablas.OracleScripts.OPEN_CSV_EXPORT_MENU_SCRIPT
import com.example.pdftablas.OracleScripts.CLICK_EXPORT_CSV_SCRIPT
import com.example.pdftablas.OracleScripts.ACCEPT_CSV_EXPORT_SCRIPT
import com.example.pdftablas.OracleScripts.FIND_NEW_CSV_DOWNLOAD_SCRIPT
import com.example.pdftablas.OracleScripts.CLICK_CSV_DOWNLOAD_SCRIPT_TEMPLATE
import com.example.pdftablas.OracleScripts.SELECT_FIRST_RESULT_VALUE_SCRIPT_TEMPLATE
import com.example.pdftablas.OracleScripts.DOWNLOAD_WINDOW_BRIDGE_SCRIPT
import com.example.pdftablas.OracleScripts.CLICK_PACKING_LIST_SCRIPT
import com.example.pdftablas.OracleScripts.ITEM_COSTS_START_SCRIPT_TEMPLATE
import com.example.pdftablas.OracleScripts.ITEM_COSTS_POLL_SCRIPT_TEMPLATE
import android.annotation.TargetApi
import android.app.DownloadManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.Gravity
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Automatiza Oracle WMS dentro de un WebView:
 * pestaña Cartones -> limpiar filtros -> buscar por Nro LPN.
 */
class OracleWmsView(
    private val host: MainActivity,
    private val showOracle: () -> Unit,
    private val hideOracle: () -> Unit,
    private val reportStatus: (String) -> Unit,
    private val onRunningChanged: (RunningSearch?) -> Unit,
    private val onNewSearch: () -> Unit,
    private val openDocument: (Uri, String?) -> Unit,
) : FrameLayout(host) {
    private lateinit var webView: WebView
    private lateinit var lpnInput: EditText
    private lateinit var searchButton: ImageButton
    private lateinit var clearLpnButton: Button
    private lateinit var status: TextView
    private lateinit var chromeRoot: LinearLayout
    private lateinit var homeButton: Button
    private lateinit var lpnField: FrameLayout
    private val chromeIcons = mutableListOf<ImageButton>()
    private val handler = Handler(Looper.getMainLooper())

    private var flowId = 0
    private var running = false
    enum class DocumentType { CSV, PDF, CONSOLE }
    data class RunningSearch(val lpn: String, val format: DocumentType)
    private var documentType = DocumentType.CSV
    private var currentLpn = ""
    private var pendingDownloadId: Long? = null
    private var pendingDownloadMimeType = "application/pdf"
    private var downloadAttempts = 0
    private var awaitingDownloadStart = false
    private var expectedCsvUrl: String? = null
    private var packingListActionPending = false
    private var oraclePageLoaded = false
    private var oraclePageLoadFailed = false
    private var waitingForOracleLoad = false
    private var loadRetries = 0
    private var loginPromptShown = false
    private var currentPageScale: Float? = null
    private var initialPageScale: Float? = null
    private var initialPageWidth = 0
    private var pageGeneration = 0
    val isBusy: Boolean get() = running || pendingDownloadId != null
    val needsLogin: Boolean get() = loginPromptShown

    private val sessionCheck = Runnable {
        if (running && waitingForOracleLoad && oraclePageLoaded) checkOracleSession(flowId)
    }

    private val downloadStartTimeout = Runnable {
        if (running && awaitingDownloadStart && pendingDownloadId == null) {
            endFlow(stepError("download", "Oracle no inició la descarga."))
            vibrate(success = false)
        }
    }

    private val downloadPoll = object : Runnable {
        override fun run() {
            pollDownload()
        }
    }

    private val oracleLoadRetry = Runnable {
        if (running && waitingForOracleLoad && oraclePageLoadFailed) {
            if (loadRetries < MAX_LOAD_RETRIES) {
                loadRetries++
                status.text = "Reintentando cargar Oracle ($loadRetries/$MAX_LOAD_RETRIES)..."
                webView.reload()
            } else {
                endFlow("Oracle no cargó tras $MAX_LOAD_RETRIES intentos. Revisa tu conexión.")
            }
        }
    }

    private val downloadListener = DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
        onDownloadRequested(url, userAgent, contentDisposition, mimeType)
    }

    init {
        deleteOldDownloads()
        buildUi()
        configureWebView()
        webView.loadUrl(WMS_URL)
    }

    private fun recreateWebView(dead: WebView) {
        if (dead !== webView) return
        val message = "El visor de Oracle se cerró y se volvió a abrir. Repite la búsqueda."
        pageGeneration++
        oraclePageLoaded = false
        oraclePageLoadFailed = false
        initialPageScale = null
        currentPageScale = null
        // Una descarga en curso no depende del visor: se deja terminar.
        if (running && pendingDownloadId == null) endFlow(message) else status.text = message
        chromeRoot.removeView(dead)
        dead.destroy()
        webView = WebView(host)
        chromeRoot.addView(webView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))
        configureWebView()
        webView.loadUrl(WMS_URL)
    }

    /** Borra descargas propias con mas de 7 dias. */
    private fun deleteOldDownloads() {
        val limit = System.currentTimeMillis() - OLD_DOWNLOAD_AGE_MS
        host.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?.listFiles()
            ?.filter { it.name.startsWith("ListaEmpaque_") && it.lastModified() < limit }
            ?.forEach { it.delete() }
    }

    fun destroy() {
        flowId++
        pageGeneration++
        running = false
        pendingDownloadId?.let {
            (host.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(it)
        }
        handler.removeCallbacksAndMessages(null)
        webView.stopLoading()
        // Quitar el WebView de su padre antes de destruirlo evita fugas de memoria.
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    // ---------------------------------------------------------------- Utilidades puras

    /** Quita espacios y comas finales. Devuelve null si queda vacío. */
    private fun normalizeLpn(value: String?): String? =
        value?.trim()?.trimEnd(',')?.trim()?.takeIf(String::isNotEmpty)

    // ------------------------------------------------ Costos de productos

    sealed class ItemCostResult {
        /** [costs]: código -> unit_cost tal como lo devolvió Oracle (coincidencia exacta de código). */
        data class Success(val costs: Map<String, String>, val truncated: Boolean) : ItemCostResult()
        data class Failure(val message: String) : ItemCostResult()
    }

    private class CostFetch(
        val id: Int,
        val batches: List<List<String>>,
        val onProgress: (done: Int, total: Int) -> Unit,
        val onDone: (ItemCostResult) -> Unit,
    ) {
        val total = batches.sumOf { it.size }
        val costs = HashMap<String, String>()
        var truncated = false
        var nextBatch = 0
        var inFlight = 0
        var doneCodes = 0
    }

    private var costFetchId = 0

    fun cancelItemCostFetch() {
        costFetchId++
    }

    /**
     * Consulta search_items en Oracle por grupos de [COST_BATCH_SIZE] códigos, hasta
     * [COST_PARALLEL_BATCHES] grupos a la vez.
     * No usa la automatización de LPN: solo necesita la sesión de Oracle abierta en el WebView,
     * así que también funciona mientras hay una búsqueda de LPN en curso.
     */
    fun fetchItemCosts(
        codes: List<String>,
        onProgress: (done: Int, total: Int) -> Unit,
        onDone: (ItemCostResult) -> Unit,
    ) {
        if (codes.isEmpty()) {
            onDone(ItemCostResult.Success(emptyMap(), false))
            return
        }
        val fetch = CostFetch(++costFetchId, codes.chunked(COST_BATCH_SIZE), onProgress, onDone)
        fetch.onProgress(0, fetch.total)
        pumpCostFetch(fetch)
    }

    /** Lanza grupos hasta llenar el paralelismo y termina cuando no queda ninguno pendiente. */
    private fun pumpCostFetch(fetch: CostFetch) {
        if (fetch.id != costFetchId) return
        while (fetch.inFlight < COST_PARALLEL_BATCHES && fetch.nextBatch < fetch.batches.size) {
            val index = fetch.nextBatch++
            fetch.inFlight++
            startCostBatch(fetch, index)
        }
        if (fetch.inFlight == 0 && fetch.nextBatch >= fetch.batches.size) {
            costFetchId++
            fetch.onDone(ItemCostResult.Success(fetch.costs, fetch.truncated))
        }
    }

    private fun failCostFetch(fetch: CostFetch, message: String) {
        if (fetch.id != costFetchId) return
        costFetchId++
        fetch.onDone(ItemCostResult.Failure(message))
    }

    private fun startCostBatch(fetch: CostFetch, index: Int) {
        if (fetch.id != costFetchId) return
        val request = "c${fetch.id}_$index"
        val script = ITEM_COSTS_START_SCRIPT_TEMPLATE
            .replace(COST_CODES_PLACEHOLDER, JSONArray(fetch.batches[index]).toString())
            .replace(COST_REQUEST_PLACEHOLDER, jsQuote(request))
        webView.evaluateJavascript(script) { raw ->
            if (fetch.id != costFetchId) return@evaluateJavascript
            when (decodeJs(raw)) {
                "started" -> pollCostBatch(fetch, index, request, SystemClock.uptimeMillis())
                "not-ready" -> failCostFetch(
                    fetch, "Oracle no está listo: abre Oracle WMS e inicia sesión."
                )
                else -> failCostFetch(fetch, "No pude consultar Oracle.")
            }
        }
    }

    private fun pollCostBatch(fetch: CostFetch, index: Int, request: String, startedAt: Long) {
        handler.postDelayed({
            if (fetch.id != costFetchId) return@postDelayed
            val script = ITEM_COSTS_POLL_SCRIPT_TEMPLATE.replace(COST_REQUEST_PLACEHOLDER, jsQuote(request))
            webView.evaluateJavascript(script) { raw ->
                if (fetch.id != costFetchId) return@evaluateJavascript
                val json = try {
                    decodeJs(raw)?.let { JSONObject(it) }
                } catch (error: JSONException) {
                    null
                }
                if (json == null) {
                    failCostFetch(fetch, "Respuesta no válida de Oracle.")
                    return@evaluateJavascript
                }
                when (json.optString("state")) {
                    "ok" -> {
                        val wanted = fetch.batches[index].toSet()
                        val rows = json.optJSONArray("rows")
                        if (rows != null) {
                            for (i in 0 until rows.length()) {
                                val row = rows.optJSONObject(i) ?: continue
                                val code = row.optString("code").trim()
                                // Coincidencia exacta: Oracle podría devolver códigos que empiezan igual.
                                if (code in wanted && code !in fetch.costs) {
                                    fetch.costs[code] = row.optString("cost")
                                }
                            }
                        }
                        if (json.optBoolean("truncated")) fetch.truncated = true
                        fetch.inFlight--
                        fetch.doneCodes += fetch.batches[index].size
                        fetch.onProgress(fetch.doneCodes, fetch.total)
                        pumpCostFetch(fetch)
                    }
                    "error" -> failCostFetch(fetch, json.optString("message", "Oracle devolvió un error."))
                    "pending" ->
                        if (SystemClock.uptimeMillis() - startedAt > COST_TIMEOUT_MS) {
                            failCostFetch(fetch, "Oracle tardó demasiado en responder.")
                        } else {
                            pollCostBatch(fetch, index, request, startedAt)
                        }
                    else -> failCostFetch(fetch, "Respuesta no válida de Oracle.")
                }
            }
        }, COST_POLL_MS)
    }

    // ---------------------------------------------------------------- UI

    private fun buildUi() {
        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(245, 247, 250))
            isClickable = true
        }
        chromeRoot = root

        val heading = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        homeButton = Button(host).apply {
            text = "Oracle WMS"
            textSize = 17f
            isAllCaps = false
            setTextColor(Color.rgb(24, 38, 58))
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(8), 0, dp(8), 0)
            contentDescription = "Abrir página principal de Oracle WMS"
            setOnClickListener { openOracleHome() }
        }
        heading.addView(homeButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
        heading.addView(View(host), LinearLayout.LayoutParams(0, dp(40), 1f))
        heading.addView(makeIconButton(android.R.drawable.ic_popup_sync, "Recargar página") {
            reloadOraclePage()
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        heading.addView(makeIconButton(android.R.drawable.ic_menu_zoom, "Restablecer zoom de Oracle") {
            resetOracleZoom()
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        heading.addView(makeIconButton(android.R.drawable.ic_menu_revert, "Volver") {
            returnToMain()
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(heading)

        val controls = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        lpnInput = EditText(host).apply {
            hint = "Código LPN"
            isSingleLine = true
            textSize = 14f
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(dp(10), 0, dp(34), 0)
            setBackgroundColor(Color.TRANSPARENT)
            setOnEditorActionListener { _, _, _ ->
                startLpnSearch()
                true
            }
        }
        lpnField = FrameLayout(host).apply {
            setBackgroundColor(Color.WHITE)
            addView(lpnInput, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ))
        }
        clearLpnButton = Button(host).apply {
            text = "X"
            textSize = 14f
            setTextColor(Color.rgb(70, 80, 95))
            setBackgroundColor(Color.TRANSPARENT)
            minimumWidth = 0
            minWidth = 0
            setPadding(0, 0, 0, 0)
            contentDescription = "Borrar LPN"
            setOnClickListener { clearLpn() }
        }
        val lpnActions = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(clearLpnButton, LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.MATCH_PARENT))
        }
        lpnField.addView(lpnActions, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.END or Gravity.CENTER_VERTICAL,
        ))
        controls.addView(lpnField, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
            marginEnd = dp(6)
        })
        fun addScanButton(icon: Int, description: String, onClick: () -> Unit) {
            controls.addView(ImageButton(host).apply {
                setImageResource(icon)
                chromeIcons.add(this)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(7), dp(7), dp(7), dp(7))
                setBackgroundColor(Color.TRANSPARENT)
                contentDescription = description
                setOnClickListener { onClick() }
            }, LinearLayout.LayoutParams(dp(36), dp(44)))
        }
        addScanButton(R.drawable.ic_camera_scan, "Escanear LPN para Oracle WMS") {
            host.startBarcodeCameraSearch()
        }
        addScanButton(R.drawable.ic_gallery_scan, "Buscar LPN desde una imagen") {
            host.startBarcodeGallerySearch()
        }
        addScanButton(R.drawable.ic_text_scan, "Buscar LPN desde texto") {
            host.chooseTextImageSource()
        }
        searchButton = ImageButton(host).apply {
            setImageResource(R.drawable.ic_buscar_lpn)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = LABEL_SEARCH
            setOnClickListener {
                if (running) cancelSearch()
                else host.chooseLpnFormat { format -> startLpnSearch(format) }
            }
        }
        controls.addView(searchButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(controls)

        status = TextView(host).apply {
            text = "Inicia sesión en Oracle WMS. La página oficial se abre aquí."
            textSize = 12f
            setTextColor(Color.rgb(78, 94, 112))
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        root.addView(status, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))

        webView = WebView(host)
        root.addView(webView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))
        addView(root, LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        applyTheme()
    }

    fun applyTheme() {
        val style = if (host.darkTheme) android.R.style.Theme_Material_NoActionBar
        else android.R.style.Theme_Material_Light_NoActionBar
        val themedContext = ContextThemeWrapper(host.applicationContext, style)
        val defaultInput = EditText(themedContext)
        chromeRoot.setBackgroundColor(host.themeBackgroundColor)
        homeButton.background = Button(themedContext).background
        homeButton.setTextColor(host.themed(Color.rgb(24, 38, 58), host.themeTextColor))
        lpnField.setBackgroundColor(host.themeSurfaceColor)
        lpnInput.setTextColor(defaultInput.textColors)
        lpnInput.setHintTextColor(defaultInput.hintTextColors)
        clearLpnButton.setTextColor(host.themed(Color.rgb(70, 80, 95), host.themeTextColor))
        status.setTextColor(host.themeMutedColor)
        chromeIcons.forEach { it.setColorFilter(host.themeIconColor) }
    }

    private val wideViewportScript: String
        get() = """(function(){var m=document.querySelector('meta[name=viewport]');if(!m){m=document.createElement('meta');m.name='viewport';(document.head||document.documentElement).appendChild(m);}m.setAttribute('content','width=$WIDE_VIEWPORT_WIDTH');})();"""

    /** Solo se permite navegar por https hacia los dominios de Oracle. */
    private fun isAllowedNavigation(uri: Uri): Boolean {
        if (uri.scheme != "https") return false
        val hostName = uri.host?.lowercase(Locale.ROOT) ?: return false
        return ALLOWED_HOST_SUFFIXES.any { suffix ->
            hostName == suffix || hostName.endsWith(".$suffix")
        }
    }

    @Suppress("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            // Siempre la vista de PC: es con la que se probaron los comandos.
            userAgentString = DESKTOP_USER_AGENT
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            javaScriptCanOpenWindowsAutomatically = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
        }
        CookieManager.getInstance().setAcceptCookie(true)

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                pageGeneration++
                initialPageScale = null
                currentPageScale = null
                oraclePageLoaded = false
                oraclePageLoadFailed = false
            }

            override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) {
                super.onScaleChanged(view, oldScale, newScale)
                currentPageScale = newScale
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                val allowed = isAllowedNavigation(request.url)
                if (!allowed) {
                    // Si el inicio de sesión de tu empresa usa otro dominio, agrégalo en ALLOWED_HOST_SUFFIXES.
                    Log.w(TAG, "Navegación bloqueada: ${request.url.host}")
                    status.text = "Se bloqueó la navegación a ${request.url.host}."
                }
                return !allowed
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                // Sin esto, la pagina de error se toma como cargada y se anula el reintento.
                if (oraclePageLoadFailed) return
                loadRetries = 0
                view.evaluateJavascript(DOWNLOAD_WINDOW_BRIDGE_SCRIPT, null)
                view.evaluateJavascript(ORACLE_IDLE_SCRIPT, null)
                view.evaluateJavascript(CAPTURE_SESSION_CONTEXT_SCRIPT, null)
                if (isWideScreen()) view.evaluateJavascript(wideViewportScript, null)
                oraclePageLoaded = true
                oraclePageLoadFailed = false
                val generation = pageGeneration
                view.postDelayed({ logViewportDiagnostics() }, 1200L)
                view.postDelayed({
                    if (generation == pageGeneration && oraclePageLoaded && view.width > 0) {
                        @Suppress("DEPRECATION")
                        val scale = currentPageScale ?: view.scale
                        if (scale > 0f) {
                            currentPageScale = scale
                            initialPageScale = scale
                            initialPageWidth = view.width
                        }
                    }
                }, 800L)
                handler.removeCallbacks(oracleLoadRetry)
                if (running && waitingForOracleLoad) {
                    handler.removeCallbacks(sessionCheck)
                    checkOracleSession(flowId)
                    return
                }
                if (!running && pendingDownloadId == null) {
                    status.text = "Página Oracle cargada. Inicia sesión si hace falta y luego ingresa un LPN."
                }
            }

            @TargetApi(Build.VERSION_CODES.M)
            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (request.isForMainFrame) {
                    Log.w(TAG, "Error de red: ${error.description}")
                    oraclePageLoaded = false
                    oraclePageLoadFailed = true
                    if (running && waitingForOracleLoad) {
                        status.text = "Oracle no cargó; esperaré e intentaré de nuevo."
                        reportStatus(status.text.toString())
                        handler.removeCallbacks(oracleLoadRetry)
                        handler.postDelayed(oracleLoadRetry, ORACLE_LOAD_RETRY_DELAY_MS)
                    } else if (running) {
                        endFlow("Error de red al cargar Oracle: ${error.description}")
                    } else {
                        status.text = "Error de red: ${error.description}"
                    }
                }
            }

            @TargetApi(Build.VERSION_CODES.O)
            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail,
            ): Boolean {
                recreateWebView(view)
                return true // evita que la app se caiga
            }
        }
        webView.setDownloadListener(downloadListener)
    }

    // ---------------------------------------------------------------- Control del flujo

    private fun isCurrent(id: Int) = running && id == flowId

    private fun setRunningUi(value: Boolean) {
        searchButton.setImageResource(
            if (value) android.R.drawable.ic_menu_close_clear_cancel else R.drawable.ic_buscar_lpn,
        )
        searchButton.contentDescription = if (value) LABEL_CANCEL else LABEL_SEARCH
        clearLpnButton.isEnabled = !value
        onRunningChanged(if (value) RunningSearch(currentLpn, documentType) else null)
    }

    private fun clearLpn() {
        if (running || pendingDownloadId != null) return
        lpnInput.text.clear()
        status.text = "Ingresa un LPN."
    }

    fun scanAndSearch(format: DocumentType) {
        scanLpn(true, format)
    }

    fun searchScannedValue(value: String, format: DocumentType) {
        applyScannedValue(value, null, true, format)
    }

    fun cancelSearch() {
        if (!running) return
        onNewSearch()
        endFlow("Proceso cancelado.")
    }

    private fun scanLpn(searchAfterScan: Boolean, format: DocumentType = DocumentType.CSV) {
        if (!searchAfterScan && isBusy) {
            reportStatus("Ya hay una búsqueda de Oracle en curso.")
            return
        }
        hideKeyboard()
        status.text = "Escanea un código de barras o QR..."
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
            .build()
        GmsBarcodeScanning.getClient(host, options).startScan()
            .addOnSuccessListener { barcode ->
                Log.d(TAG, "Código detectado por el escáner (formato ${barcode.format}).")
                host.runOnUiThread {
                    if (!host.isFinishing && !host.isDestroyed) {
                        applyScannedBarcode(barcode, searchAfterScan, format)
                    }
                }
            }
            .addOnCanceledListener {
                host.runOnUiThread {
                    if (!host.isFinishing && !host.isDestroyed) status.text = "Escaneo cancelado."
                }
            }
            .addOnFailureListener { error ->
                Log.e(TAG, "No se pudo abrir el escáner de códigos", error)
                host.runOnUiThread {
                    if (!host.isFinishing && !host.isDestroyed) {
                        status.text = "No se pudo abrir el escáner: " +
                                (error.localizedMessage ?: "error desconocido")
                        reportStatus(status.text.toString())
                    }
                }
            }
    }

    private fun applyScannedBarcode(
        barcode: Barcode,
        searchAfterScan: Boolean,
        format: DocumentType,
    ) {
        applyScannedValue(barcode.rawValue, barcode.displayValue, searchAfterScan, format)
    }

    private fun applyScannedValue(
        rawValue: String?,
        displayValue: String?,
        searchAfterScan: Boolean,
        format: DocumentType,
    ) {
        val value = normalizeLpn(rawValue?.takeIf { it.isNotBlank() } ?: displayValue)
        if (value == null) {
            status.text = "Se detectó el código, pero no contiene texto legible."
            reportStatus(status.text.toString())
            return
        }
        if (searchAfterScan && isBusy) {
            endFlow(null)
            oraclePageLoaded = false
            oraclePageLoadFailed = false
            webView.stopLoading()
            webView.loadUrl(WMS_URL)
        }
        lpnInput.setText(value)
        lpnInput.setSelection(lpnInput.text.length)
        status.text = "Código escaneado."
        if (searchAfterScan) startLpnSearch(format)
    }

    /** Termina (o cancela) cualquier proceso en curso e invalida todos los callbacks pendientes. */
    private fun endFlow(message: String?) {
        flowId++
        running = false
        waitingForOracleLoad = false
        loginPromptShown = false
        awaitingDownloadStart = false
        expectedCsvUrl = null
        packingListActionPending = false
        handler.removeCallbacks(downloadPoll)
        handler.removeCallbacks(downloadStartTimeout)
        handler.removeCallbacks(oracleLoadRetry)
        handler.removeCallbacks(sessionCheck)
        pendingDownloadId?.let { id ->
            try {
                (host.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(id)
            } catch (error: RuntimeException) {
                Log.w(TAG, "No se pudo cancelar la descarga anterior.", error)
                reportStatus("No se pudo cancelar la descarga anterior.")
            }
        }
        pendingDownloadId = null
        setRunningUi(false)
        if (message != null) {
            status.text = message
            reportStatus(message)
        }
    }

    private fun fail(id: Int, message: String) {
        if (!isCurrent(id)) return
        webView.evaluateJavascript(LOGIN_VISIBLE_SCRIPT) { raw ->
            if (!isCurrent(id)) return@evaluateJavascript
            if (decodeJs(raw) == "true") {
                sessionExpired()
            } else {
                Log.w(TAG, "FALLO: $message [$viewportDiagnostics]")
                dumpUi()
                endFlow(message)
                vibrate(success = false)
            }
        }
    }

    /** Durante los pasos, detecta si Oracle volvió a pedir la contraseña. */
    private fun checkSessionExpired(id: Int) {
        webView.evaluateJavascript(LOGIN_VISIBLE_SCRIPT) { raw ->
            if (isCurrent(id) && decodeJs(raw) == "true") sessionExpired()
        }
    }

    private fun sessionExpired() {
        endFlow("La sesión de Oracle expiró. Inicia sesión y repite la búsqueda.")
        vibrate(success = false)
        showOracle()
    }

    /** Un pulso corto si terminó bien; dos pulsos si falló. */
    private fun vibrate(success: Boolean) {
        try {
            @Suppress("DEPRECATION")
            val vibrator = host.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            val pattern = if (success) longArrayOf(0, 200) else longArrayOf(0, 300, 150, 300)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        } catch (error: SecurityException) {
            Log.w(TAG, "Falta el permiso VIBRATE en el manifiesto.", error)
        }
    }

    private var viewportDiagnostics = "sin datos"

    private fun isWideScreen(): Boolean {
        val metrics = host.resources.displayMetrics
        return host.resources.configuration.smallestScreenWidthDp >= 600 ||
                metrics.widthPixels / metrics.density >= 560f
    }

    private fun logViewportDiagnostics() {
        webView.evaluateJavascript("(function(){return innerWidth+'x'+innerHeight+'@'+devicePixelRatio;})()") { raw ->
            @Suppress("DEPRECATION")
            val scale = currentPageScale ?: webView.scale
            viewportDiagnostics = "css=${decodeJs(raw)} escala=$scale vista=${webView.width}x${webView.height}"
            Log.d(TAG, "Viewport Oracle: $viewportDiagnostics")
        }
    }

    /**
     * Ejecuta [script] hasta que [accept] lo apruebe, con [maxAttempts] intentos separados por [intervalMs].
     * [onMiss] se llama tras cada intento fallido (útil para acciones de apoyo como abrir un panel).
     */
    private fun retryScript(
        id: Int,
        step: String,
        script: String,
        maxAttempts: Int,
        intervalMs: Long,
        failMessage: String,
        onMiss: ((attempt: Int, result: String?) -> Unit)? = null,
        accept: (String?) -> Boolean,
        onDone: () -> Unit,
    ) {
        val runner = object : Runnable {
            var attempt = 0
            override fun run() {
                if (!isCurrent(id)) return
                webView.evaluateJavascript(script) { raw ->
                    if (!isCurrent(id)) return@evaluateJavascript
                    val result = decodeJs(raw)
                    Log.d(TAG, "$step #$attempt -> $result")
                    if (accept(result)) {
                        onDone()
                        return@evaluateJavascript
                    }
                    attempt++
                    if (attempt >= maxAttempts) {
                        // Solo se muestra la respuesta del script si es una frase legible.
                        val detail = result?.takeIf { it.length < 120 && it.contains(' ') }
                        fail(id, stepError(step, detail ?: failMessage))
                    } else {
                        if (attempt % SESSION_CHECK_EVERY == 0) checkSessionExpired(id)
                        onMiss?.invoke(attempt, result)
                        handler.postDelayed(this, intervalMs)
                    }
                }
            }
        }
        runner.run()
    }

    private fun stepError(step: String, reason: String): String {
        val name = when (step) {
            "menu" -> "Abrir el menú ☰"
            "cartones" -> "Elegir Cartones"
            "grid" -> "Cargar la tabla Cartones"
            "filters" -> "Abrir los filtros"
            "clear" -> "Borrar los filtros"
            "fill" -> "Escribir el LPN"
            "search" -> "Buscar"
            "rows" -> "Cargar los resultados"
            "export-menu" -> "Abrir Exportar"
            "export-csv" -> "Exportar a CSV"
            "export-confirm" -> "Confirmar la exportación"
            "csv-ready" -> "Preparar el CSV"
            "first-result-select" -> "Marcar la fila del cartón"
            "packing-list-click" -> "Lista Empaque"
            "download" -> "Descargar el archivo"
            "direct-pdf" -> "Generar la Lista Empaque (consola)"
            else -> step
        }
        return "Falló en «$name»: $reason"
    }

    private fun startLpnSearch(format: DocumentType = DocumentType.CSV) {
        if (running) {
            cancelSearch()
            return
        }
        val lpn = normalizeLpn(lpnInput.text.toString())
        if (lpn == null) {
            status.text = "Ingresa un LPN."
            return
        }
        if (pendingDownloadId != null) {
            status.text = "Espera a que termine la descarga actual."
            return
        }
        hideKeyboard()
        lpnInput.setText("$lpn,")
        currentLpn = lpn
        documentType = format
        loadRetries = 0
        onNewSearch()
        running = true
        flowId++
        setRunningUi(true)
        hideOracle()
        waitingForOracleLoad = true
        if (oraclePageLoaded) {
            checkOracleSession(flowId)
        } else {
            status.text = "Esperando que Oracle termine de cargar..."
            if (oraclePageLoadFailed) {
                handler.removeCallbacks(oracleLoadRetry)
                handler.postDelayed(oracleLoadRetry, ORACLE_LOAD_RETRY_DELAY_MS)
            }
        }
    }

    private fun checkOracleSession(id: Int) {
        if (!isCurrent(id) || !waitingForOracleLoad || !oraclePageLoaded) return
        webView.evaluateJavascript(
            LOGIN_VISIBLE_SCRIPT,
        ) { raw ->
            if (!isCurrent(id) || !waitingForOracleLoad || !oraclePageLoaded) return@evaluateJavascript
            if (decodeJs(raw) == "true") {
                if (!loginPromptShown) {
                    loginPromptShown = true
                    status.text = "Inicia sesión para continuar la búsqueda."
                    reportStatus(status.text.toString())
                    showOracle()
                }
                handler.removeCallbacks(sessionCheck)
                handler.postDelayed(sessionCheck, 1000L)
            } else {
                waitingForOracleLoad = false
                if (loginPromptShown) hideOracle()
                loginPromptShown = false
                if (documentType == DocumentType.CONSOLE) requestDirectPackingList(id)
                else ensureCartonesPage(id)
            }
        }
    }

    private fun returnToMain() {
        hideOracle()
    }

    private fun openOracleHome() {
        if (isBusy && !(running && waitingForOracleLoad && pendingDownloadId == null)) {
            reportStatus("Espera a que termine la búsqueda o descarga antes de abrir Oracle.")
            return
        }
        oraclePageLoaded = false
        oraclePageLoadFailed = false
        webView.stopLoading()
        webView.loadUrl(WMS_URL)
    }

    private fun reloadOraclePage() {
        if (pendingDownloadId != null) {
            status.text = "Espera a que termine la descarga antes de recargar."
            return
        }
        if (running) endFlow("Recargando Oracle...")
        oraclePageLoaded = false
        oraclePageLoadFailed = false
        waitingForOracleLoad = false
        webView.reload()
    }

    private fun resetOracleZoom() {
        if (isBusy) {
            reportStatus("Espera a que termine la búsqueda para restablecer el zoom.")
            return
        }
        applyOracleZoom { result ->
            when (result) {
                ZoomResult.READY -> reportStatus("Zoom de Oracle restablecido.")
                ZoomResult.NOT_READY, ZoomResult.PAGE_CHANGED ->
                    reportStatus("Espera a que Oracle termine de cargar para restablecer el zoom.")
                ZoomResult.FAILED -> reportStatus("No se pudo restablecer el zoom de Oracle.")
            }
        }
    }

    private enum class ZoomResult { READY, NOT_READY, PAGE_CHANGED, FAILED }

    private fun applyOracleZoom(onComplete: (ZoomResult) -> Unit) {
        val initialScale = initialPageScale
        val currentScale = currentPageScale
        if (!oraclePageLoaded || initialScale == null || currentScale == null || initialPageWidth <= 0 ||
            webView.width <= 0 || currentScale <= 0f
        ) {
            onComplete(ZoomResult.NOT_READY)
            return
        }
        val generation = pageGeneration
        val width = webView.width
        val targetScale = initialScale * webView.width / initialPageWidth
        val factor = (targetScale / currentScale).coerceIn(0.01f, 100f)
        if (kotlin.math.abs(factor - 1f) < 0.01f) {
            onComplete(ZoomResult.READY)
            return
        }
        webView.zoomBy(factor)
        handler.postDelayed({
            if (generation != pageGeneration || !oraclePageLoaded) {
                onComplete(ZoomResult.PAGE_CHANGED)
            } else if (width != webView.width) {
                onComplete(ZoomResult.NOT_READY)
            } else {
                val actual = currentPageScale
                onComplete(if (actual != null && kotlin.math.abs(actual / targetScale - 1f) < 0.02f) {
                    ZoomResult.READY
                } else {
                    ZoomResult.FAILED
                })
            }
        }, 500L)
    }

    // ---------------------------------------------------------------- Pasos

    private fun ensureCartonesPage(id: Int) {
        status.text = "Comprobando la pestaña Cartones..."
        webView.evaluateJavascript(CARTONES_PAGE_SCRIPT) { raw ->
            if (!isCurrent(id)) return@evaluateJavascript
            if (decodeJs(raw) == "true") {
                Log.d(TAG, "La pestaña Cartones ya está activa; reutilizando la página.")
                openFilters(id)
            } else {
                activateCartonesTab(id)
            }
        }
    }

    private fun activateCartonesTab(id: Int) {
        webView.evaluateJavascript(ACTIVATE_CARTONES_TAB_SCRIPT) { raw ->
            if (!isCurrent(id)) return@evaluateJavascript
            when (decodeJs(raw)) {
                "clicked", "active" -> whenOracleIdle(id) { waitForCartonesGrid(id) }
                else -> selectCartonesTab(id)
            }
        }
    }

    private fun selectCartonesTab(id: Int) {
        status.text = "Abriendo el menú..."
        retryScript(
            id, "menu", OPEN_MENU_SCRIPT,
            maxAttempts = 120, intervalMs = 500L,
            failMessage = "No encontré el menú de Oracle.",
            accept = { it == "true" },
        ) {
            status.text = "Seleccionando Cartones..."
            retryScript(
                id, "cartones", CLICK_CARTONES_SCRIPT,
                maxAttempts = 120, intervalMs = 500L,
                failMessage = "No encontré la opción «Cartones» en el menú.",
                accept = { it == "true" },
            ) { whenOracleIdle(id) { waitForCartonesGrid(id) } }
        }
    }

    /** Sigue con [next] cuando Oracle termina de cargar; como máximo espera unos 20 s. */
    private fun whenOracleIdle(id: Int, attempt: Int = 0, next: () -> Unit) {
        handler.postDelayed({
            if (!isCurrent(id)) return@postDelayed
            webView.evaluateJavascript(ORACLE_IDLE_SCRIPT) { raw ->
                if (!isCurrent(id)) return@evaluateJavascript
                if (decodeJs(raw) == "true" || attempt >= MAX_IDLE_CHECKS) next()
                else whenOracleIdle(id, attempt + 1, next)
            }
        }, IDLE_CHECK_INTERVAL_MS)
    }

    private fun waitForCartonesGrid(id: Int) {
        status.text = "Esperando la tabla Cartones..."
        retryScript(
            id, "grid", CARTONES_PAGE_SCRIPT,
            maxAttempts = 120, intervalMs = 500L,
            failMessage = "Oracle no abrió la tabla Cartones.",
            accept = { it == "true" },
        ) { openFilters(id) }
    }

    private fun openFilters(id: Int) {
        status.text = "Comprobando los filtros..."
        webView.evaluateJavascript(FILTER_PANEL_READY_SCRIPT) { raw ->
            if (!isCurrent(id)) return@evaluateJavascript
            if (decodeJs(raw) == "true") {
                Log.d(TAG, "El panel de filtros ya está abierto.")
                clearFilters(id)
            } else {
                clickFiltersToggle(id)
            }
        }
    }

    private fun clickFiltersToggle(id: Int) {
        status.text = "Abriendo los filtros..."
        retryScript(
            id, "filters", OPEN_FILTERS_SCRIPT,
            maxAttempts = 14, intervalMs = 300L,
            failMessage = "No pude encontrar el control para abrir los filtros.",
            accept = { it == "true" },
        ) { waitForFilterPanel(id) }
    }

    private fun waitForFilterPanel(id: Int) {
        retryScript(
            id, "filters", FILTER_PANEL_READY_SCRIPT,
            maxAttempts = 11, intervalMs = 300L,
            failMessage = "No pude abrir el panel de filtros con la lupa.",
            accept = { it == "true" },
        ) { clearFilters(id) }
    }

    private fun clearFilters(id: Int) {
        status.text = "Borrando los filtros..."
        retryScript(
            id, "clear", CLEAR_FILTERS_SCRIPT,
            maxAttempts = 9, intervalMs = 250L,
            failMessage = "No encontré el botón «Borrar» en los filtros.",
            accept = { it == "ok" },
        ) { whenOracleIdle(id) { fillLpn(id) } }
    }

    private fun fillLpn(id: Int) {
        status.text = "Escribiendo el LPN en el filtro..."
        val script = FILL_LPN_SCRIPT_TEMPLATE.replace(LPN_PLACEHOLDER, jsQuote(currentLpn))
        retryScript(
            id, "fill", script,
            maxAttempts = 35, intervalMs = 400L,
            failMessage = "No encontré el filtro «Nro LPN».",
            accept = { it == "ok" },
        ) { clickSearch(id) }
    }

    private fun clickSearch(id: Int) {
        status.text = "Pulsando Buscar..."
        retryScript(
            id, "search", CLICK_SEARCH_SCRIPT,
            maxAttempts = 11, intervalMs = 300L,
            failMessage = "No encontré el botón «Buscar» junto al filtro Nro LPN.",
            accept = { it == "ok" },
        ) {
            status.text = "Esperando que cargue la tabla..."
            whenOracleIdle(id) { pollForRows(id) }
        }
    }

    private fun pollForRows(id: Int) {
        status.text = "Buscando resultados en Cartones..."
        val script = FIND_ROWS_SCRIPT_TEMPLATE.replace(LPN_PLACEHOLDER, jsQuote(currentLpn))
        retryScript(
            id, "rows", script,
            maxAttempts = 54, intervalMs = 600L,
            failMessage = "No vi filas para ese LPN. Revisa los filtros obligatorios en Oracle.",
            onMiss = { attempt, _ ->
                // Si Oracle ignoró el primer clic, se pulsa Buscar de nuevo.
                if (attempt == 19 || attempt == 37) {
                    webView.evaluateJavascript(CLICK_SEARCH_SCRIPT, null)
                }
            },
            accept = { (it?.toIntOrNull() ?: -1) > 0 },
        ) {
            when (documentType) {
                DocumentType.PDF -> selectFirstResultValue(id)
                DocumentType.CONSOLE -> Unit // la consola no pasa por la tabla Cartones
                DocumentType.CSV -> openExportMenu(id)
            }
        }
    }

    /**
     * Consola: genera la Lista Empaque pidiéndola directamente a los servicios de Oracle
     * (sin abrir Cartones, sin filtros ni botones) y descarga el PDF resultante.
     */
    private fun requestDirectPackingList(id: Int) {
        status.text = "Generando la Lista Empaque..."
        val script = DIRECT_PACKING_LIST_SCRIPT_TEMPLATE
            .replace(LPN_PLACEHOLDER, jsQuote(currentLpn))
            .replace("__FLOW_ID__", id.toString())
        var pdfUrl: String? = null
        retryScript(
            id, "direct-pdf", script,
            maxAttempts = 160, intervalMs = 400L,
            failMessage = "Oracle no generó la Lista Empaque.",
            onMiss = { _, result ->
                if (result?.startsWith("error:") == true) {
                    fail(id, stepError("direct-pdf", result.removePrefix("error:").trim()))
                } else if (result == "waiting-generate") {
                    status.text = "Generando el PDF en Oracle..."
                }
            },
            accept = { result ->
                val url = result?.takeIf { it.startsWith("pdf:") }?.removePrefix("pdf:")
                if (url != null) pdfUrl = url
                url != null
            },
        ) { downloadDirectPdf(id, pdfUrl.orEmpty()) }
    }

    data class LpnInfo(
        val lpn: String,
        val pallet: String,
        val destination: String,
        val currentLocation: String,
        val drop: String,
        val dropError: String,
        val mainLoading: Boolean = false,
        val dropLoading: Boolean = false,
        val mainError: String = "",
    )

    private var infoRequestId = 0

    private data class PendingLpnInfoRequest(
        val lpn: String,
        val callbacks: MutableList<(LpnInfo?, String?) -> Unit> = mutableListOf()
    )

    // Hasta MAX_PARALLEL_LPN_INFO consultas a la vez; el resto espera en cola.
    private val maxParallelLpnInfo = 3
    private val pendingLpnInfoRequests = mutableListOf<PendingLpnInfoRequest>()
    private val activeLpnInfoRequests = mutableListOf<PendingLpnInfoRequest>()
    private var priorityLpn: String? = null

    /**
     * LPN de la pestaña abierta: cuando se libere un hueco, su consulta pendiente va primero.
     */
    fun setLpnInfoPriority(lpn: String?) {
        priorityLpn = lpn?.let { normalizeLpn(it) }
        startNextLpnInfoRequests()
    }

    /** Descarta las consultas de ese LPN que aún no han empezado (las que corren terminan). */
    fun dropPendingLpnInfo(lpn: String?) {
        val target = lpn?.let { normalizeLpn(it) } ?: return
        pendingLpnInfoRequests.removeAll { it.lpn == target }
    }

    /**
     * Consulta a Oracle (sin abrir Cartones) el Nro Pallet, el Destino y la Ubic Actual del LPN.
     * Llama a [onResult] con los datos, o con un mensaje de error.
     */
    fun requestLpnInfo(
        lpn: String,
        onResult: (LpnInfo?, String?) -> Unit
    ) {
        requestLpnInfo(lpn, force = false, onResult = onResult)
    }

    fun requestLpnInfo(
        lpn: String,
        force: Boolean,
        onResult: (LpnInfo?, String?) -> Unit
    ) {
        val requested = normalizeLpn(lpn)
        if (requested == null) {
            onResult(null, "No hay un LPN para consultar.")
            return
        }

        // Una consulta normal se suma a la petición activa o pendiente del mismo LPN.
        // Una actualización forzada siempre se coloca como una nueva consulta.
        if (!force) {
            val existing = activeLpnInfoRequests.firstOrNull { it.lpn == requested }
                ?: pendingLpnInfoRequests.firstOrNull { it.lpn == requested }
            if (existing != null) {
                existing.callbacks += onResult
                return
            }
        }

        pendingLpnInfoRequests += PendingLpnInfoRequest(
            lpn = requested,
            callbacks = mutableListOf(onResult)
        )
        startNextLpnInfoRequests()
    }

    private fun startNextLpnInfoRequests() {
        while (activeLpnInfoRequests.size < maxParallelLpnInfo && pendingLpnInfoRequests.isNotEmpty()) {
            // La pestaña abierta tiene prioridad; si no hay, orden de llegada.
            val priorityIndex = priorityLpn
                ?.let { target -> pendingLpnInfoRequests.indexOfFirst { it.lpn == target } }
                ?: -1
            val request = pendingLpnInfoRequests.removeAt(if (priorityIndex >= 0) priorityIndex else 0)
            activeLpnInfoRequests += request

            requestLpnInfoNow(request.lpn) { info, error ->
                request.callbacks.toList().forEach { callback -> callback(info, error) }

                val finished = error != null ||
                        (info != null && !info.mainLoading && !info.dropLoading)

                if (finished && activeLpnInfoRequests.remove(request)) {
                    handler.post { startNextLpnInfoRequests() }
                }
            }
        }
    }

    private fun requestLpnInfoNow(lpn: String, onResult: (LpnInfo?, String?) -> Unit) {
        val requested = normalizeLpn(lpn)
        if (requested == null) {
            onResult(null, "No hay un LPN para consultar.")
            return
        }

        val id = ++infoRequestId
        val script = LPN_INFO_SCRIPT_TEMPLATE
            .replace(LPN_PLACEHOLDER, jsQuote(requested))
            .replace("__FLOW_ID__", id.toString())

        val maxAttempts = 480 // 2 min: MHE es lento y la Caída puede reintentarse
        var attempts = 0

        val poll = object : Runnable {
            override fun run() {
                webView.evaluateJavascript(script) { raw ->
                    val result = decodeJs(raw).orEmpty()

                    fun parseInfo(json: String): LpnInfo? {
                        return try {
                            JSONObject(json).let {
                                LpnInfo(
                                    lpn = it.optString("lpn"),
                                    pallet = it.optString("pallet"),
                                    destination = it.optString("destination"),
                                    currentLocation = it.optString("currentLocation"),
                                    drop = it.optString("drop"),
                                    dropError = it.optString("dropError"),
                                    mainLoading = it.optBoolean("mainLoading"),
                                    dropLoading = it.optBoolean("dropLoading"),
                                    mainError = it.optString("mainError")
                                )
                            }
                        } catch (error: JSONException) {
                            null
                        }
                    }

                    when {
                        result.startsWith("partial:") -> {
                            val info = parseInfo(result.removePrefix("partial:"))
                            if (info != null) {
                                onResult(info, null)
                                handler.postDelayed(this, 250L)
                            } else {
                                onResult(null, "Oracle devolvió datos parciales que no pude leer.")
                            }
                        }

                        result.startsWith("info:") -> {
                            val info = parseInfo(result.removePrefix("info:"))
                            if (info != null) onResult(info, null)
                            else onResult(null, "Oracle devolvió datos que no pude leer.")
                        }

                        result.startsWith("error:") ->
                            onResult(null, result.removePrefix("error:").trim())

                        ++attempts >= maxAttempts -> onResult(
                            null,
                            if (result == "waiting-session")
                                "Oracle no está listo. Ábrelo e inicia sesión."
                            else
                                "Oracle no respondió a tiempo."
                        )

                        else -> handler.postDelayed(this, 250L)
                    }
                }
            }
        }

        poll.run()
    }


    private fun downloadDirectPdf(id: Int, url: String) {
        if (!isCurrent(id)) return
        hideOracle()
        packingListActionPending = true
        status.text = "Descargando Lista Empaque..."
        enqueueDocumentDownload(url, webView.settings.userAgentString, "", "application/pdf")
    }

    private fun openExportMenu(id: Int) {
        status.text = "Abriendo exportación..."
        webView.evaluateJavascript(PREPARE_CSV_EXPORT_SCRIPT) { raw ->
            if (!isCurrent(id)) return@evaluateJavascript
            if (decodeJs(raw) != "ok") {
                fail(id, stepError("export-menu", "No encontré la tabla Cartones para exportar."))
                return@evaluateJavascript
            }
            retryScript(
                id, "export-menu", OPEN_CSV_EXPORT_MENU_SCRIPT,
                maxAttempts = 30, intervalMs = 350L,
                failMessage = "No encontré el botón «Exportar» de Cartones.",
                accept = { it == "open" },
            ) { clickExportCsv(id) }
        }
    }

    private fun clickExportCsv(id: Int) {
        status.text = "Solicitando exportación a CSV..."
        retryScript(
            id, "export-csv", CLICK_EXPORT_CSV_SCRIPT,
            maxAttempts = 60, intervalMs = 350L,
            failMessage = "No encontré «Exportar a CSV».",
            accept = { it == "done" },
        ) { whenOracleIdle(id) { acceptExportConfirmation(id) } }
    }

    private fun acceptExportConfirmation(id: Int) {
        status.text = "Esperando confirmación de Oracle..."
        var dialogSeen = false
        retryScript(
            id, "export-confirm", ACCEPT_CSV_EXPORT_SCRIPT,
            maxAttempts = 120, intervalMs = 500L,
            failMessage = "No pude aceptar la confirmación de exportación.",
            onMiss = { _, result ->
                if (result == "clicked" || result == "waiting-close") dialogSeen = true
            },
            accept = { dialogSeen && it == "not-visible" },
        ) { waitForCsvDownload(id) }
    }

    private fun waitForCsvDownload(id: Int) {
        status.text = "Esperando que Oracle prepare el CSV..."
        var targetUrl: String? = null
        retryScript(
            id, "csv-ready", FIND_NEW_CSV_DOWNLOAD_SCRIPT,
            maxAttempts = 180, intervalMs = 500L,
            failMessage = "Oracle no mostró un CSV nuevo para descargar.",
            accept = { result ->
                if (result != null && result.startsWith("https://")) {
                    targetUrl = result
                    true
                } else false
            },
        ) {
            val url = targetUrl ?: return@retryScript
            if (!isCurrent(id) || pendingDownloadId != null) return@retryScript
            expectedCsvUrl = url
            awaitingDownloadStart = true
            status.text = "Iniciando descarga del CSV..."
            handler.removeCallbacks(downloadStartTimeout)
            handler.postDelayed(downloadStartTimeout, DOWNLOAD_START_TIMEOUT_MS)
            val script = CLICK_CSV_DOWNLOAD_SCRIPT_TEMPLATE.replace(CSV_URL_PLACEHOLDER, jsQuote(url))
            webView.evaluateJavascript(script) { raw ->
                if (isCurrent(id) && decodeJs(raw) != "clicked" && pendingDownloadId == null) {
                    fail(id, stepError("download", "No pude pulsar el enlace del CSV."))
                }
            }
        }
    }

    private fun selectFirstResultValue(id: Int) {
        status.text = "Marcando la fila del cartón..."
        val script = SELECT_FIRST_RESULT_VALUE_SCRIPT_TEMPLATE
            .replace(LPN_PLACEHOLDER, jsQuote(currentLpn))
            .replace("__FLOW_ID__", id.toString())
        retryScript(
            id, "first-result-select", script,
            maxAttempts = 42, intervalMs = 500L,
            failMessage = "No pude seleccionar una celda y activar «Lista Empaque».",
            accept = { it == "selected-and-enabled" },
        ) { clickPackingListOnce(id) }
    }

    private fun clickPackingListOnce(id: Int) {
        status.text = "Buscando «Lista Empaque»..."
        packingListActionPending = true
        retryScript(
            id, "packing-list-click", CLICK_PACKING_LIST_SCRIPT,
            maxAttempts = 29, intervalMs = 350L,
            failMessage = "No pude encontrar «Lista Empaque» en la barra.",
            accept = { it == "clicked" },
        ) {
            if (!isCurrent(id)) return@retryScript
            hideOracle()
            if (pendingDownloadId != null) {
                status.text = "Descargando Lista Empaque..."
            } else {
                awaitingDownloadStart = true
                status.text = "Esperando el PDF de Lista Empaque..."
                handler.removeCallbacks(downloadStartTimeout)
                handler.postDelayed(downloadStartTimeout, DOWNLOAD_START_TIMEOUT_MS)
            }
        }
    }

    // ---------------------------------------------------------------- Descargas

    private fun onDownloadRequested(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
    ) {
        Log.d(TAG, "Descarga solicitada: $url ($mimeType)")
        enqueueDocumentDownload(url, userAgent, contentDisposition, mimeType)
    }

    private fun looksLikePdf(url: String, contentDisposition: String, mimeType: String): Boolean {
        if (mimeType.contains("pdf", ignoreCase = true)) return true
        val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
        if (guessed.endsWith(".pdf", ignoreCase = true)) return true
        // Oracle a veces manda application/octet-stream o sin tipo para el reporte.
        val reportPath = Uri.parse(url).path.orEmpty()
        return (mimeType.isBlank() || mimeType.contains("octet-stream", ignoreCase = true)) &&
                reportPath.contains("/get_pdf", ignoreCase = true)
    }

    private fun newDownloadName(extension: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val lpn = currentLpn.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "manual" }
        // Nombre único: DownloadManager falla si el archivo ya existe en el destino.
        return "ListaEmpaque_${lpn}_$stamp.$extension"
    }

    private fun enqueueDocumentDownload(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
    ) {
        if (pendingDownloadId != null) return

        val uri = Uri.parse(url)
        val origin = Uri.parse(WMS_URL)
        if (uri.scheme != "https" || !uri.host.equals(origin.host, ignoreCase = true)) {
            endFlow("Se bloqueó una descarga fuera del servidor seguro de Oracle.")
            return
        }
        val isCsv = uri.path.orEmpty().contains("/get_csv/", ignoreCase = true)
        if (isCsv && (!running || url != expectedCsvUrl)) {
            Log.w(TAG, "Descarga CSV anterior o no solicitada ignorada.")
            return
        }
        if (!isCsv && (!looksLikePdf(url, contentDisposition, mimeType) ||
                    (running && !((documentType == DocumentType.PDF || documentType == DocumentType.CONSOLE) &&
                            packingListActionPending)))
        ) {
            endFlow("Oracle inició una descarga que no es el archivo esperado.")
            return
        }
        val downloadMimeType = if (isCsv) "text/csv" else "application/pdf"
        val fileName = newDownloadName(if (isCsv) "csv" else "pdf")
        val request = DownloadManager.Request(uri).apply {
            setTitle(fileName)
            setDescription("Descargando Lista Empaque de Oracle WMS")
            setMimeType(downloadMimeType)
            setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED,
            )
            setDestinationInExternalFilesDir(
                host,
                Environment.DIRECTORY_DOWNLOADS,
                fileName,
            )
            addRequestHeader("User-Agent", userAgent)
            addRequestHeader("Accept", "$downloadMimeType,*/*")
            webView.url?.let { addRequestHeader("Referer", it) }
            CookieManager.getInstance().getCookie(url)?.let {
                addRequestHeader("Cookie", it)
            }
        }

        val manager = host.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        pendingDownloadMimeType = downloadMimeType
        pendingDownloadId = try {
            manager.enqueue(request)
        } catch (e: Exception) {
            Log.w(TAG, "enqueue falló", e)
            endFlow("No pude iniciar la descarga: ${e.message}")
            return
        }
        awaitingDownloadStart = false
        handler.removeCallbacks(downloadStartTimeout)
        downloadAttempts = 0
        status.text = "Descargando $fileName..."
        handler.removeCallbacks(downloadPoll)
        handler.postDelayed(downloadPoll, DOWNLOAD_POLL_INTERVAL_MS)
    }

    private fun pollDownload() {
        val id = pendingDownloadId ?: return
        downloadAttempts++
        val manager = host.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        manager.query(DownloadManager.Query().setFilterById(id)).use { cursor ->
            if (!cursor.moveToFirst()) {
                endFlow("No se pudo consultar la descarga.")
                return
            }
            when (cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    val uri = manager.getUriForDownloadedFile(id)
                    pendingDownloadId = null
                    handler.removeCallbacks(downloadPoll)
                    if (uri == null) {
                        endFlow("El archivo se descargó, pero no pude abrirlo.")
                    } else {
                        val fileType = if (pendingDownloadMimeType == "text/csv") "CSV" else "PDF"
                        val requestedLpn = if (running && pendingDownloadMimeType == "text/csv") {
                            currentLpn
                        } else null
                        endFlow("$fileType listo; abriendo tabla...")
                        vibrate(success = true)
                        openDocument(uri, requestedLpn)
                    }
                }
                DownloadManager.STATUS_FAILED -> {
                    val reason = cursor.getInt(
                        cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON),
                    )
                    endFlow("Oracle no pudo descargar el archivo (código $reason).")
                    vibrate(success = false)
                }
                else -> {
                    if (downloadAttempts >= MAX_DOWNLOAD_ATTEMPTS) {
                        endFlow("La descarga tardó demasiado.")
                        vibrate(success = false)
                    } else {
                        handler.postDelayed(downloadPoll, DOWNLOAD_POLL_INTERVAL_MS)
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- Utilidades

    private val isDebuggable: Boolean
        get() = (host.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /**
     * Si algo falla, deja en Logcat (etiqueta OracleWms) los textos visibles para ajustar los selectores.
     * Solo en builds de depuración: el texto de Oracle puede contener datos de negocio.
     */
    private fun dumpUi() {
        if (!isDebuggable || !::webView.isInitialized) return
        webView.evaluateJavascript(DEBUG_DUMP_SCRIPT) { Log.w(TAG, "UI visible: ${decodeJs(it)}") }
    }

    private fun hideKeyboard() {
        val manager = host.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        manager.hideSoftInputFromWindow(lpnInput.windowToken, 0)
    }

    private fun makeIconButton(icon: Int, description: String, action: () -> Unit) =
        ImageButton(host).apply {
            setImageResource(icon)
            chromeIcons.add(this)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = description
            setOnClickListener { action() }
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun jsQuote(value: String): String = JSONObject.quote(value)

    /** evaluateJavascript devuelve JSON: strings con comillas, booleanos/números sin ellas. */
    private fun decodeJs(value: String?): String? {
        if (value == null || value == "null") return null
        return try {
            JSONTokener(value).nextValue()?.toString()
        } catch (error: JSONException) {
            Log.w(TAG, "Respuesta JSON no válida del script.", error)
            null
        }
    }

    companion object {
        private const val TAG = "OracleWms"
        private const val LABEL_SEARCH = "Buscar LPN en Oracle"
        private const val LABEL_CANCEL = "Cancelar"
        private const val WMS_URL = "https://a15.wms.ocs.oraclecloud.com/spsa/index/"

        /**
         * Dominios por los que el WebView puede navegar (incluye subdominios).
         * Si el inicio de sesión de tu empresa usa otro dominio (por ejemplo, un SSO),
         * agrégalo aquí; de lo contrario la navegación se bloquea.
         */
        private val ALLOWED_HOST_SUFFIXES = listOf("oraclecloud.com")

        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val WIDE_VIEWPORT_WIDTH = 1280
        private const val LPN_PLACEHOLDER = "__LPN_VALUE__"
        private const val CSV_URL_PLACEHOLDER = "__CSV_URL__"
        private const val IDLE_CHECK_INTERVAL_MS = 150L
        private const val MAX_IDLE_CHECKS = 130
        private const val COST_CODES_PLACEHOLDER = "__CODES__"
        private const val COST_REQUEST_PLACEHOLDER = "__REQ_ID__"
        private const val COST_BATCH_SIZE = 50
        private const val COST_PARALLEL_BATCHES = 3
        private const val COST_POLL_MS = 250L
        private const val COST_TIMEOUT_MS = 60_000L
        private const val DOWNLOAD_POLL_INTERVAL_MS = 500L
        private const val DOWNLOAD_START_TIMEOUT_MS = 90_000L
        private const val ORACLE_LOAD_RETRY_DELAY_MS = 5000L
        private const val MAX_DOWNLOAD_ATTEMPTS = 360
        private const val MAX_LOAD_RETRIES = 5
        private const val SESSION_CHECK_EVERY = 4
        private const val LOGIN_VISIBLE_SCRIPT =
            "(function(){return Array.prototype.some.call(" +
                    "document.querySelectorAll('input[type=\"password\"]')," +
                    "function(f){return f.getClientRects().length>0;});})()"
        private const val OLD_DOWNLOAD_AGE_MS = 7L * 24 * 60 * 60 * 1000
    }
}