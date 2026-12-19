package com.example.pdftablas

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.Spannable
import android.text.SpannableString
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.util.Log
import android.view.Gravity
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.view.doOnPreDraw
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.IOException
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.ArrayDeque
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

private val OCR_ST_PATTERN = Regex("(?<![\\p{L}\\p{N}_])ST[\\p{L}\\p{N}_-]*", RegexOption.IGNORE_CASE)
private const val FOCUSED_FIRST_COLUMN_MIN_WIDTH_DP = 96
private const val TABLET_FOCUSED_ZOOM = 0.9f
private val WMS_DOWNLOAD_NAME = Regex(
    "^ListaEmpaque_[A-Za-z0-9_-]+_\\d{8}_\\d{6}\\.(pdf|csv)$",
    RegexOption.IGNORE_CASE,
)
private val SEARCH_COLUMN_OPTIONS = HEADERS.toMutableList().apply {
    // En los PDF «Codigo Alternativo» va a la izquierda de «Codigo».
    val code = indexOf("Codigo")
    val alternative = indexOf("Codigo Alternativo")
    if (code >= 0 && alternative >= 0) { this[code] = "Codigo Alternativo"; this[alternative] = "Codigo" }
    add(indexOf("Nro Cajas") + 1, "Faltantes")
}

/** Intercambia de posición «Codigo» y «Codigo Alternativo» (solo cambia el orden de las columnas). */
private fun swapCodeColumns(table: PdfTable): PdfTable {
    val code = table.headers.indexOf("Codigo")
    val alternative = table.headers.indexOf("Codigo Alternativo")
    if (code < 0 || alternative < 0) return table
    fun <T> List<T>.swapped(): List<T> = toMutableList().also {
        if (code < it.size && alternative < it.size) {
            val first = it[code]; it[code] = it[alternative]; it[alternative] = first
        }
    }
    return table.copy(
        headers = table.headers.swapped(),
        rows = table.rows.map { it.swapped() }.toMutableList(),
    )
}
private data class VerticalAnchor(
    val table: PdfTable,
    val row: Int,
    val fraction: Float,
    val viewportY: Float,
)

private class LockableHorizontalScrollView(context: Context) : HorizontalScrollView(context) {
    var horizontalScrollLocked = false
    var onViewportWidthChanged: (() -> Unit)? = null

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width > 0 && width != oldWidth &&
            (oldWidth > 0 || resources.configuration.smallestScreenWidthDp >= 600)) {
            post { onViewportWidthChanged?.invoke() }
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
        if (horizontalScrollLocked) false else super.onInterceptTouchEvent(event)

    override fun onTouchEvent(event: MotionEvent): Boolean =
        if (horizontalScrollLocked) false else super.onTouchEvent(event)
}

// ScrollView vertical que además mueve la tabla en horizontal, para poder arrastrar en diagonal.
// Con las columnas fijadas se comporta como un ScrollView normal.
private class TwoAxisScrollView(
    context: Context,
    private val horizontal: LockableHorizontalScrollView,
) : ScrollView(context) {
    private val configuration = ViewConfiguration.get(context)
    private var velocityTracker: VelocityTracker? = null
    private var pointerId = 0
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var dragging = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (horizontal.horizontalScrollLocked) {
            dragging = false
            return super.dispatchTouchEvent(event)
        }
        var flingVelocity = 0
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = false
                startTracking(event, 0)
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain()
            }
            MotionEvent.ACTION_POINTER_DOWN -> startTracking(event, event.actionIndex)
            MotionEvent.ACTION_POINTER_UP ->
                if (event.getPointerId(event.actionIndex) == pointerId) {
                    startTracking(event, if (event.actionIndex == 0) 1 else 0)
                }
        }
        velocityTracker?.addMovement(event)
        if (event.actionMasked == MotionEvent.ACTION_MOVE) {
            val index = event.findPointerIndex(pointerId)
            if (index >= 0) {
                val x = event.getX(index)
                if (!dragging && hypot(x - downX, event.getY(index) - downY) > configuration.scaledTouchSlop) {
                    dragging = true
                    lastX = x
                }
                if (dragging) {
                    val delta = (lastX - x).roundToInt()
                    horizontal.scrollBy(delta, 0)
                    lastX -= delta
                }
            }
        } else if (event.actionMasked == MotionEvent.ACTION_UP && dragging) {
            velocityTracker?.let {
                it.computeCurrentVelocity(1000, configuration.scaledMaximumFlingVelocity.toFloat())
                val velocity = it.getXVelocity(pointerId)
                if (abs(velocity) > configuration.scaledMinimumFlingVelocity) flingVelocity = -velocity.roundToInt()
            }
        }
        val handled = super.dispatchTouchEvent(event)
        if (flingVelocity != 0) horizontal.fling(flingVelocity)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            dragging = false
            velocityTracker?.recycle()
            velocityTracker = null
        }
        return handled
    }

    private fun startTracking(event: MotionEvent, index: Int) {
        pointerId = event.getPointerId(index)
        downX = event.getX(index)
        downY = event.getY(index)
        lastX = downX
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        val vertical = super.onInterceptTouchEvent(event)
        return vertical || (dragging && event.actionMasked == MotionEvent.ACTION_MOVE)
    }

    // El desplazamiento horizontal no debe quedarse solo con el gesto.
    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept && !horizontal.horizontalScrollLocked) return
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }
}

private class ActionGlyphDrawable(
    private val color: Int,
    private val glyph: String,
    private val iconWidth: Int = 24,
    private val iconHeight: Int = 24,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = this@ActionGlyphDrawable.color
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        paint.strokeWidth = minOf(w, h) * 0.085f
        when (glyph) {
            "copy" -> {
                canvas.drawRoundRect(w * 0.28f, h * 0.12f, w * 0.78f, h * 0.72f, 2f, 2f, paint)
                canvas.drawRoundRect(w * 0.12f, h * 0.28f, w * 0.62f, h * 0.88f, 2f, 2f, paint)
            }
            "dollar" -> {
                val oldStyle = paint.style
                val oldSize = paint.textSize
                paint.style = Paint.Style.FILL
                paint.textSize = h * 0.9f
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                val text = "$"
                val x = (w - paint.measureText(text)) / 2f
                val y = (h - paint.ascent() - paint.descent()) / 2f
                canvas.drawText(text, x, y, paint)
                paint.style = oldStyle
                paint.textSize = oldSize
            }
            "trash" -> {
                canvas.drawLine(w * 0.18f, h * 0.27f, w * 0.82f, h * 0.27f, paint)
                canvas.drawLine(w * 0.38f, h * 0.14f, w * 0.62f, h * 0.14f, paint)
                canvas.drawLine(w * 0.28f, h * 0.32f, w * 0.34f, h * 0.86f, paint)
                canvas.drawLine(w * 0.72f, h * 0.32f, w * 0.66f, h * 0.86f, paint)
                canvas.drawLine(w * 0.34f, h * 0.86f, w * 0.66f, h * 0.86f, paint)
                canvas.drawLine(w * 0.45f, h * 0.4f, w * 0.46f, h * 0.75f, paint)
                canvas.drawLine(w * 0.55f, h * 0.4f, w * 0.54f, h * 0.75f, paint)
            }
            else -> {
                canvas.drawLine(w * 0.2f, h * 0.2f, w * 0.8f, h * 0.8f, paint)
                canvas.drawLine(w * 0.8f, h * 0.2f, w * 0.2f, h * 0.8f, paint)
            }
        }
    }
    override fun getIntrinsicWidth() = iconWidth
    override fun getIntrinsicHeight() = iconHeight
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
private class BarcodeIcon(color: Int, private val width: Int, private val height: Int) : Drawable() {
    private val paint = Paint().apply { this.color = color }

    override fun draw(canvas: Canvas) {
        // Posiciones pares: barras; impares: espacios.
        val widths = intArrayOf(2, 1, 1, 1, 3, 1, 1, 2, 2, 1, 1, 1, 2)
        val unit = bounds.width() / widths.sum().toFloat()
        var x = bounds.left.toFloat()
        widths.forEachIndexed { index, size ->
            if (index % 2 == 0) {
                canvas.drawRect(x, bounds.top.toFloat(), x + size * unit, bounds.bottom.toFloat(), paint)
            }
            x += size * unit
        }
    }

    override fun getIntrinsicWidth() = width
    override fun getIntrinsicHeight() = height
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

class MainActivity : Activity() {
    private var appTheme = AppTheme.DARK
    internal val darkTheme: Boolean get() = appTheme.isDark
    internal fun themed(light: Int, dark: Int): Int =
        if (darkTheme) appTheme.overrides[dark] ?: dark else appTheme.overrides[light] ?: light
    internal val themeTextColor: Int get() = themed(Color.rgb(34, 45, 59), Color.rgb(232, 236, 243))
    internal val themeIconColor: Int get() = themed(Color.rgb(45, 55, 72), Color.rgb(232, 236, 243))
    internal val themeMutedColor: Int get() = themed(Color.rgb(78, 94, 112), Color.rgb(180, 193, 209))
    internal val themeBackgroundColor: Int get() = themed(Color.rgb(245, 247, 250), Color.rgb(20, 25, 33))
    internal val themeSurfaceColor: Int get() = themed(Color.WHITE, Color.rgb(36, 44, 55))
    internal val themeBorderColor: Int get() = themed(BORDER, Color.rgb(70, 81, 96))
    // El borde del encabezado se deriva de su propio color para integrarse con cada tema.
    // Carmesí conserva exactamente el borde que ya tenía.
    private val themeHeaderBorderColor: Int
        get() {
            if (appTheme == AppTheme.CARMESI) return Color.WHITE
            val header = appTheme.headerBackground
            val background = themeBackgroundColor
            val mix = 0.28f
            return Color.rgb(
                (Color.red(header) * (1f - mix) + Color.red(background) * mix).toInt(),
                (Color.green(header) * (1f - mix) + Color.green(background) * mix).toInt(),
                (Color.blue(header) * (1f - mix) + Color.blue(background) * mix).toInt(),
            )
        }
    private val tables = mutableListOf<PdfTable>()
    private val lpnInfoCache = mutableMapOf<String, OracleWmsView.LpnInfo>()
    private var selectedIndex = -1
    // La pestaña abierta es la que Oracle consulta primero cuando hay cola.
    private fun updateLpnInfoPriority() {
        oracleView?.setLpnInfoPriority(current?.cartonNumber)
    }
    private fun preloadLpnInfo(lpns: List<String>) {
        val pendientes = lpns
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .filter { lpn ->
                val cached = lpnInfoCache[lpn]
                cached == null || cached.mainLoading || cached.dropLoading
            }

        pendientes.forEach { lpn ->
            oracle().requestLpnInfo(lpn) { info, _ ->
                if (info != null) {
                    // Guardar también los resultados parciales para que la ventana
                    // pueda mostrar lo que Oracle ya encontró mientras sigue cargando.
                    lpnInfoCache[lpn] = info
                }
            }
        }
    }
    private var query = ""
    private var onlyMatches = false
    private var onlyUnmarked = false
    private var onlyMarked = false
    private var onlyShortages = false
    private var syncingShortageFilter = false
    private var syncingMarkFilters = false
    private val cartonBoxFilters = mutableSetOf<CartonBoxBand>()
    private val cartonBoxFilterButtons = mutableMapOf<CartonBoxBand, Button>()
    private var sortedRows: List<Int> = emptyList()
    private var sortedRowsCacheTable: PdfTable? = null
    private var sortedRowsCacheColumn = Int.MIN_VALUE
    private var sortedRowsCacheDescending = false
    private var sortedRowsCacheDataVersion = Long.MIN_VALUE
    private var matchOrderCacheTable: PdfTable? = null
    private var matchOrderCacheColumn = Int.MIN_VALUE
    private var matchOrderCacheDescending = false
    private var matchOrderCacheDataVersion = Long.MIN_VALUE
    private var rowsPendingRender: IntArray = intArrayOf()
    private var renderedRowsCount = 0
    private var renderedStartIndex = -1
    private var topRowsSpacer: View? = null
    private var bottomRowsSpacer: View? = null
    private var renderColumnWidths = intArrayOf()
    private var renderSearchTerms: List<String> = emptyList()
    private var renderMatchingCells: Set<CellRef> = emptySet()
    private var renderRestrictColumns = false
    private var renderFirstFocusedColumn = -1
    private var renderLastFocusedColumn = -1
    private var renderTableRef: PdfTable? = null
    private val ROWS_PER_RENDER_BATCH = 120
    private var sortedColumn: Int
        get() = current?.sortedColumn ?: -1
        set(value) { current?.sortedColumn = value }
    private var sortDescending: Boolean
        get() = current?.sortDescending ?: false
        set(value) { current?.sortDescending = value }
    private var matches = listOf<CellRef>()
    private var matchIndex = 0
    private var evaluatedQuery = ""
    private var searchColumns: Set<String>? = null
    private var suppressSearchUpdates = false
    private val searchHandler = Handler(Looper.getMainLooper())
    private var pendingSearchUpdate: Runnable? = null
    private var zoom = 1f
    private var tableColumnsFixed: Boolean
        get() = current?.columnsFixed ?: false
        set(value) { current?.columnsFixed = value }
    private val sumCellsByColumn = mutableMapOf<String, MutableSet<CellRef>>()
    private val activeSumColumns = mutableSetOf<String>()
    private val codeCells = mutableListOf<CellRef>()
    private var copySelectionMode = false
    private var itemCostFetchedAt: String? = null

    private lateinit var root: LinearLayout
    private lateinit var screen: FrameLayout
    private var oracleView: OracleWmsView? = null
    private var oracleVisible = false
    private var oracleRunningSearch: OracleWmsView.RunningSearch? = null
    private var oracleSearchGeneration = 0
    private var deletingWmsDownloads = false
    private var imageScanGeneration = 0
    private var pendingBarcodeImageFormat: OracleWmsView.DocumentType? = null
    private var pendingTextPhotoName: String? = null
    private var textCropDialog: AlertDialog? = null
    private var scrollRestoreGeneration = 0
    private var verticalAnchorGeneration = 0
    private var pendingScrollRestore: PdfTable? = null
    private var tableStatus = ""
    private lateinit var zoomLabel: TextView
    private lateinit var status: TextView
    private lateinit var oracleCancelButton: Button
    private lateinit var statusGroup: LinearLayout
    private lateinit var matchCounter: TextView
    private lateinit var searchSettingsButton: ImageButton
    private lateinit var tableTabsScroll: HorizontalScrollView
    private lateinit var tableTabs: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var onlyMatchesCheck: CheckBox
    private lateinit var onlyUnmarkedCheck: CheckBox
    private lateinit var onlyMarkedCheck: CheckBox
    private lateinit var onlyShortagesCheck: CheckBox
    private lateinit var tableContainer: LinearLayout
    private lateinit var tableScroll: ScrollView
    private lateinit var tableHorizontal: LockableHorizontalScrollView
    private lateinit var emptyState: TextView
    private lateinit var fullButton: Button
    private lateinit var adjustButton: Button
    private lateinit var shortagesButton: Button
    private lateinit var sumButton: Button
    private lateinit var cancelSumButton: Button
    private lateinit var copyCodeButton: Button
    private lateinit var cancelCodeButton: Button
    private lateinit var filterIndicator: ImageView

    private val current: PdfTable?
        get() = tables.getOrNull(selectedIndex)

    private val appPreferences by lazy { AppPreferences(this) }
    private val sounds = AppSounds()

    override fun onCreate(savedInstanceState: Bundle?) {
        appTheme = appPreferences.appTheme
        applyActivityTheme()
        super.onCreate(savedInstanceState)
        applySystemColors()
        sounds.enabled = appPreferences.soundsEnabled
        volumeControlStream = AudioManager.STREAM_MUSIC
        searchColumns = appPreferences.searchColumns
        pendingBarcodeImageFormat = OracleWmsView.DocumentType.values().firstOrNull {
            it.name == savedInstanceState?.getString(STATE_BARCODE_IMAGE_FORMAT)
        }
        pendingTextPhotoName = savedInstanceState?.getString(STATE_TEXT_PHOTO_NAME)
        PDFBoxResourceLoader.init(applicationContext)
        buildUi()
        refresh()
        if (savedInstanceState == null) openIncomingPdf(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingBarcodeImageFormat?.let { outState.putString(STATE_BARCODE_IMAGE_FORMAT, it.name) }
        pendingTextPhotoName?.let { outState.putString(STATE_TEXT_PHOTO_NAME, it) }
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openIncomingPdf(intent)
    }

    override fun onDestroy() {
        imageScanGeneration++
        textCropDialog?.dismiss()
        cancelPendingSearchUpdate()
        oracleView?.destroy()
        sounds.release()
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (oracleVisible) hideOracle()
        else if (copySelectionMode) clearCodeSelection()
        else if (sumCellsByColumn.values.any { it.isNotEmpty() } || activeSumColumns.isNotEmpty()) clearSumSelection()
        else super.onBackPressed()
    }

    private fun oracle(): OracleWmsView {
        oracleView?.let { return it }
        return OracleWmsView(
            host = this,
            showOracle = { showOracle() },
            hideOracle = { hideOracle() },
            reportStatus = { message ->
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            },
            onRunningChanged = { search ->
                oracleRunningSearch = search
                updateTableStatus()
            },
            onNewSearch = { oracleSearchGeneration++ },
            openDocument = { uri, lpn ->
                val generation = oracleSearchGeneration
                parsePdfs(listOf(uri), lpn) { generation == oracleSearchGeneration }
            },
        ).also {
            oracleView = it
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            screen.addView(it, 0, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            ))
        }
    }

    private fun showOracle() {
        val view = oracle()
        if (view.isBusy && !view.needsLogin) {
            Toast.makeText(this, "Ya hay una búsqueda de Oracle en curso.", Toast.LENGTH_SHORT).show()
            return
        }
        oracleVisible = true
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        view.bringToFront()
    }

    private fun hideOracle() {
        oracleVisible = false
        oracleView?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        root.bringToFront()
    }

    private fun applyActivityTheme() {
        val style = if (darkTheme) android.R.style.Theme_Material_NoActionBar
        else android.R.style.Theme_Material_Light_NoActionBar
        setTheme(style)
        theme.setTo(ContextThemeWrapper(applicationContext, style).theme)
    }

    @Suppress("DEPRECATION")
    private fun applySystemColors() {
        val attributes = theme.obtainStyledAttributes(intArrayOf(
            android.R.attr.statusBarColor,
            android.R.attr.navigationBarColor,
            android.R.attr.windowLightStatusBar,
        ))
        try {
            val custom = appTheme.overrides.isNotEmpty()
            window.statusBarColor = if (custom) themeBackgroundColor else attributes.getColor(0, Color.BLACK)
            window.navigationBarColor = if (custom) themeBackgroundColor else attributes.getColor(1, Color.BLACK)
            val flags = window.decorView.systemUiVisibility
            window.decorView.systemUiVisibility = if (attributes.getBoolean(2, false)) {
                flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            } else {
                flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            }
        } finally {
            attributes.recycle()
        }
    }

    /** Menú desplegable con iconos y una descripción breve de cada acción. */
    private fun showOptionsMenu(anchor: View) {
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setBackground(background(themeSurfaceColor, themed(Color.rgb(215, 222, 231), themeBorderColor), 10))
        }
        val popup = PopupWindow(
            menu, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true,
        )
        popup.elevation = dp(8).toFloat()
        fun addOption(icon: Int, description: String, action: () -> Unit): ImageView {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(8), 0, dp(16), 0)
                setBackgroundResource(android.R.drawable.list_selector_background)
                contentDescription = description
                setOnClickListener {
                    popup.dismiss()
                    action()
                }
            }
            val image = ImageView(this).apply {
                if (icon != 0) setImageResource(icon)
                setColorFilter(themeIconColor)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = null
            }
            row.addView(image, LinearLayout.LayoutParams(dp(32), dp(44)))
            row.addView(TextView(this).apply {
                text = description
                textSize = 14f
                setTextColor(themeTextColor)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, 0, 0)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
            menu.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44),
            ))
            return image
        }
        addOption(R.drawable.ic_folder_open, "Abrir") { openFiles() }
        addOption(R.drawable.ic_theme, "Tema") { showThemeDialog() }
        addOption(
            if (sounds.enabled) android.R.drawable.ic_lock_silent_mode_off
            else android.R.drawable.ic_lock_silent_mode,
            "Sonido",
        ) { toggleSounds() }
        // El icono se dibuja con el propio generador, sin archivos de imagen.
        addOption(0, "CdBrra") { showBarcode() }.apply {
            setImageDrawable(BarcodeIcon(themeIconColor, dp(28), dp(22)))
            clearColorFilter()
        }
        addOption(R.drawable.ic_lpn_info, "LpnInfo") { showLpnInfo() }
        addOption(0, "Valor") { showLpnValuation() }.apply {
            setImageDrawable(ActionGlyphDrawable(themeIconColor, "dollar", dp(32), dp(32)))
        }
        addOption(R.drawable.ic_csv, "ExprtCsv") { exportCsv() }
        addOption(0, "Borrar") { confirmDeleteWmsDownloads() }.apply {
            setImageDrawable(ActionGlyphDrawable(themeIconColor, "trash", dp(32), dp(32)))
        }
        popup.showAsDropDown(anchor)
    }

    /** Permite exportar todas las filas o el resultado de los filtros activos. */
    private fun exportCsv() {
        val table = current
        if (table == null || table.rows.isEmpty()) {
            sounds.play(AppSounds.Sound.ERROR)
            Toast.makeText(this, "No hay una tabla con filas para exportar.", Toast.LENGTH_SHORT).show()
            return
        }
        val filteredRows = visibleRows()
        val hasFilters = filteredRows.size != table.rows.size
        val options = if (hasFilters) arrayOf("Toda la tabla (${table.rows.size} filas)", "Solo filas filtradas (${filteredRows.size})")
            else arrayOf("Toda la tabla (${table.rows.size} filas)")
        AlertDialog.Builder(this).setTitle("Exportar CSV").setItems(options) { _, which ->
            val rows = if (hasFilters && which == 1) filteredRows else table.rows.indices.toList()
            shareCsv(table, rows)
        }.setNegativeButton("Cancelar", null).show()
    }

    private fun shareCsv(table: PdfTable, rowIndices: List<Int>) {
        try {
            val directory = File(cacheDir, "exports").apply { mkdirs() }
            directory.listFiles()?.forEach { it.delete() }
            val suffix = if (rowIndices.size != table.rows.size) "_filtrado" else ""
            val file = File(directory, CsvExport.fileName(table).removeSuffix(".csv") + suffix + ".csv")
            file.writeText(CsvExport.build(table, rowIndices), Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(this, "$packageName.textcapture", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "Exportar CSV"))
        } catch (error: IOException) {
            Toast.makeText(this, "No pude crear el archivo CSV.", Toast.LENGTH_LONG).show()
        } catch (error: ActivityNotFoundException) {
            Toast.makeText(this, "No hay ninguna app para compartir el CSV.", Toast.LENGTH_LONG).show()
        }
    }

    private fun toggleSounds() {
        sounds.enabled = !sounds.enabled
        appPreferences.soundsEnabled = sounds.enabled
        sounds.play(AppSounds.Sound.ON)
        Toast.makeText(
            this, if (sounds.enabled) "Sonidos activados." else "Sonidos desactivados.", Toast.LENGTH_SHORT,
        ).show()
    }

    private fun showThemeDialog() {
        val options = AppTheme.values()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setBackgroundColor(themeBackgroundColor)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }

        fun colorFor(theme: AppTheme, light: Int, dark: Int): Int {
            val base = if (theme.isDark) dark else light
            return theme.overrides[dark] ?: theme.overrides[light] ?: base
        }

        options.forEach { option ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(if (option == appTheme) themeSurfaceColor else Color.TRANSPARENT)
                    if (option == appTheme) setStroke(dp(1), themeBorderColor)
                }
                isClickable = true
                isFocusable = true
            }
            val swatches = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val previewColors = listOf(
                colorFor(option, Color.rgb(245, 247, 250), Color.rgb(20, 25, 33)),
                colorFor(option, Color.WHITE, Color.rgb(36, 44, 55)),
                colorFor(option, Color.rgb(40, 85, 130), Color.rgb(116, 172, 226)),
                option.headerBackground,
                colorFor(option, Color.rgb(190, 65, 65), Color.rgb(255, 130, 130)),
            )
            previewColors.forEach { color ->
                swatches.addView(View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(color)
                        setStroke(dp(1), if (option.isDark) Color.argb(90, 255, 255, 255) else Color.argb(55, 0, 0, 0))
                    }
                }, LinearLayout.LayoutParams(dp(17), dp(17)).apply {
                    marginEnd = dp(4)
                })
            }
            row.addView(swatches, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            row.addView(TextView(this).apply {
                text = option.label
                textSize = 15f
                setTextColor(if (option == appTheme) themeTextColor else themeMutedColor)
                typeface = if (option == appTheme) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setPadding(dp(10), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (option == appTheme) {
                row.addView(TextView(this).apply {
                    text = "✓"
                    textSize = 18f
                    setTextColor(themeTextColor)
                    typeface = Typeface.DEFAULT_BOLD
                })
            }
            row.setOnClickListener {
                themeDialog?.dismiss()
                changeTheme(option)
            }
            content.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(5) })
        }

        themeDialog = AlertDialog.Builder(this)
            .setTitle("Elige un tema")
            .setView(scroll)
            .setNegativeButton("Cerrar", null)
            .create()
        themeDialog?.setOnDismissListener { themeDialog = null }
        themeDialog?.show()
    }

    private var themeDialog: AlertDialog? = null

    private fun changeTheme(selected: AppTheme) {
        if (selected == appTheme) return
        sounds.play(AppSounds.Sound.TAP)
        saveCurrentScrollPosition()
        val previousScrollX = tableHorizontal.scrollX
        val previousOracle = oracleView
        (previousOracle?.parent as? ViewGroup)?.removeView(previousOracle)
        appTheme = selected
        appPreferences.appTheme = selected
        applyActivityTheme()
        applySystemColors()
        cartonBoxFilterButtons.clear()
        buildUi()
        previousOracle?.let {
            screen.addView(it, 0, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            ))
            it.applyTheme()
        }
        if (oracleVisible) {
            root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            previousOracle?.bringToFront()
        }
        zoomLabel.text = "${(zoom * 100).roundToInt()}%"
        refreshBoxColorFilterButtons()
        updateSumButtons()
        refreshTableColumnsState()
        refresh(restoreVerticalPosition = true)
        if (!tableColumnsFixed) tableHorizontal.post { tableHorizontal.scrollTo(previousScrollX, 0) }
        updateTableStatus()
    }

    private fun setTableStatus(message: String) {
        tableStatus = message
        updateTableStatus()
    }

    private fun updateTableStatus() {
        if (::status.isInitialized) {
            val search = oracleRunningSearch
            status.text = search?.let {
                val format = when (it.format) {
                    OracleWmsView.DocumentType.CSV -> "Excel"
                    OracleWmsView.DocumentType.PDF -> "PDF"
                    OracleWmsView.DocumentType.CONSOLE -> "Consola"
                }
                val prefix = "$format: "
                SpannableString(prefix + it.lpn).apply {
                    if (it.lpn.startsWith("ST", ignoreCase = true)) {
                        var index = 2
                        var pair = 0
                        while (index < it.lpn.length && it.lpn[index] in '0'..'9') {
                            val start = index
                            while (index < it.lpn.length && index - start < 2 &&
                                it.lpn[index] in '0'..'9'
                            ) {
                                index++
                            }
                            setSpan(
                                ForegroundColorSpan(
                                    if (pair % 2 == 0) themed(Color.rgb(190, 35, 35), Color.rgb(255, 130, 130))
                                    else themed(Color.rgb(25, 82, 175), Color.rgb(140, 190, 255)),
                                ),
                                prefix.length + start,
                                prefix.length + index,
                                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                            pair++
                        }
                    }
                }
            } ?: tableStatus
            val downloadIcon = if (search != null) {
                getDrawable(android.R.drawable.stat_sys_download)?.mutate()?.apply {
                    setTint(themeMutedColor)
                    setBounds(0, 0, dp(14), dp(14))
                }
            } else null
            status.setCompoundDrawables(downloadIcon, null, null, null)
            status.compoundDrawablePadding = if (downloadIcon != null) dp(3) else 0
            status.contentDescription = search?.let {
                val format = when (it.format) {
                    OracleWmsView.DocumentType.CSV -> "Excel"
                    OracleWmsView.DocumentType.PDF -> "PDF"
                    OracleWmsView.DocumentType.CONSOLE -> "Consola"
                }
                "Descargando $format: ${it.lpn}"
            }
        }
        if (::oracleCancelButton.isInitialized) {
            oracleCancelButton.visibility = if (oracleRunningSearch != null) View.VISIBLE else View.GONE
        }
        updateStatusWidth()
    }

    private fun updateStatusWidth() {
        if (::status.isInitialized && ::statusGroup.isInitialized && statusGroup.width > 0) {
            val cancelWidth = if (oracleRunningSearch != null) dp(36) else 0
            status.maxWidth = (statusGroup.width - cancelWidth).coerceAtLeast(0)
        }
    }

    private fun openIncomingPdf(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_VIEW) return
        val uri = incoming.data ?: return
        parsePdfs(listOf(uri))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setBackgroundColor(themeBackgroundColor)
        }
        screen = FrameLayout(this)
        screen.addView(root, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        setContentView(screen)

        val topBar = row()
        topBar.addView(compactButton("Oracle WMS") { showOracle() }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(36),
        ))
        // En celular, este espacio empuja los botones de escaneo a la derecha.
        if (!isTablet) topBar.addView(View(this), LinearLayout.LayoutParams(0, dp(36), 1f))
        topBar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_camera_scan)
            setColorFilter(themeIconColor)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Escanear LPN para Oracle WMS"
            setOnClickListener { startBarcodeCameraSearch() }
        }, LinearLayout.LayoutParams(dp(40), dp(36)))
        topBar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_gallery_scan)
            setColorFilter(themeIconColor)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Buscar LPN desde una imagen"
            setOnClickListener { startBarcodeGallerySearch() }
        }, LinearLayout.LayoutParams(dp(40), dp(36)))
        topBar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_text_scan)
            setColorFilter(themeIconColor)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Buscar LPN desde texto"
            setOnClickListener { chooseTextImageSource() }
        }, LinearLayout.LayoutParams(dp(40), dp(36)))
        if (isTablet) {
            val wmsInput = EditText(this).apply {
                hint = "Código LPN"
                isSingleLine = true
                textSize = 14f
                setTextColor(themeIconColor)
                setHintTextColor(themeMutedColor)
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                setPadding(dp(10), 0, dp(10), 0)
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), themeBorderColor)
                    setColor(Color.TRANSPARENT)
                }
            }
            fun searchTypedLpn() {
                val value = wmsInput.text.toString().trim().trimEnd(',').trim()
                if (value.isEmpty()) {
                    Toast.makeText(this, "Ingresa un LPN.", Toast.LENGTH_SHORT).show()
                    return
                }
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(wmsInput.windowToken, 0)
                chooseLpnFormat { format ->
                    oracle().searchScannedValue(value, format)
                    wmsInput.text.clear()
                }
            }
            wmsInput.setOnEditorActionListener { _, _, _ -> searchTypedLpn(); true }
            topBar.addView(wmsInput, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(4)
            })
            topBar.addView(ImageButton(this).apply {
                setImageResource(android.R.drawable.ic_menu_search)
                setColorFilter(themeIconColor)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setBackgroundColor(Color.TRANSPARENT)
                contentDescription = "Buscar LPN en WMS"
                setOnClickListener { searchTypedLpn() }
            }, LinearLayout.LayoutParams(dp(44), dp(40)))
            topBar.addView(View(this), LinearLayout.LayoutParams(dp(8), dp(36)))
        }
        topBar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_options)
            setColorFilter(themeIconColor)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Más opciones"
            setOnClickListener { showOptionsMenu(this) }
        }, LinearLayout.LayoutParams(dp(40), dp(36)))
        root.addView(topBar)

        tableTabsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
        }
        tableTabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tableTabsScroll.addView(tableTabs)
        root.addView(tableTabsScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(34),
        ))

        val searchRow = row()
        searchInput = EditText(this).apply {
            hint = "Buscar palabras..."
            isSingleLine = true
            setTextColor(themeTextColor)
            setHintTextColor(themeMutedColor)
            textSize = 14f
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(dp(10), 0, dp(34), 0)
            setBackground(background(themeSurfaceColor, themed(Color.rgb(215, 222, 231), themeBorderColor), 10))
            setText(query)
            setSelection(text.length)
            setOnEditorActionListener { _, _, _ ->
                performSearch()
                true
            }
        }
        val searchField = FrameLayout(this)
        searchField.addView(searchInput, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        val clearSearchButton = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(themeMutedColor)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(9), dp(9), dp(9), dp(9))
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Borrar búsqueda"
            visibility = if (searchInput.text.isNotEmpty()) View.VISIBLE else View.GONE
            setOnClickListener {
                searchInput.text.clear()
                cancelPendingSearchUpdate()
                recalculateMatches()
                renderTable()
            }
        }
        searchField.addView(clearSearchButton, FrameLayout.LayoutParams(
            dp(34), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END or Gravity.CENTER_VERTICAL,
        ))
        searchRow.addView(searchField, weighted())
        searchSettingsButton = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_menu_manage)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { chooseSearchColumns() }
        }
        searchRow.addView(searchSettingsButton, LinearLayout.LayoutParams(dp(32), dp(40)))
        updateSearchSettingsButton()
        matchCounter = TextView(this).apply {
            text = "0/0"
            textSize = 9f
            gravity = Gravity.CENTER
            setTextColor(themeMutedColor)
        }
        searchRow.addView(matchCounter, LinearLayout.LayoutParams(
            if (isTablet) dp(56) else dp(36), if (isTablet) dp(32) else dp(40),
        ).apply { if (isTablet) marginEnd = dp(4) })
        val navSize = if (isTablet) dp(40) else dp(36)
        val zoomButtonSize = if (isTablet) dp(40) else dp(38)
        searchRow.addView(button("↑") { moveMatch(-1) }.apply {
            contentDescription = "Coincidencia anterior"
        }, LinearLayout.LayoutParams(navSize, dp(40)))
        searchRow.addView(button("↓") { moveMatch(1) }.apply {
            contentDescription = "Coincidencia siguiente"
        }, LinearLayout.LayoutParams(navSize, dp(40)))
        searchRow.addView(button("−") { setZoom(zoom - 0.1f) }, LinearLayout.LayoutParams(
            zoomButtonSize, dp(40),
        ).apply { marginStart = dp(4) })
        zoomLabel = TextView(this).apply {
            text = "100%"
            textSize = if (isTablet) 11f else 10f
            gravity = Gravity.CENTER
            setTextColor(themeTextColor)
        }
        searchRow.addView(zoomLabel, LinearLayout.LayoutParams(dp(42), dp(40)))
        searchRow.addView(button("+") { setZoom(zoom + 0.1f) }, LinearLayout.LayoutParams(
            zoomButtonSize, dp(40),
        ))
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                clearSearchButton.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                if (suppressSearchUpdates) return
                query = s?.toString()?.trim().orEmpty()
                matchIndex = 0
                scheduleSearchUpdate()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        val actions = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
        }
        val options = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        onlyMatchesCheck = CheckBox(this).apply {
            text = "Solo buscados"
            textSize = 11f
            setPadding(0, 0, dp(4), 0)
            isChecked = onlyMatches
            setOnCheckedChangeListener { _, checked ->
                onlyMatches = checked
                renderTable()
                revealCurrentMatch()
            }
        }
        // Solo suena cuando lo toca el usuario, no cuando la app cambia la casilla.
        onlyMatchesCheck.setOnClickListener { sounds.play(if (onlyMatchesCheck.isChecked) AppSounds.Sound.ON else AppSounds.Sound.OFF) }
        styleCheckBox(onlyMatchesCheck)
        options.addView(onlyMatchesCheck)
        onlyUnmarkedCheck = CheckBox(this).apply {
            text = "No marcados"
            textSize = 11f
            setPadding(0, 0, dp(4), 0)
            isChecked = onlyUnmarked
            setOnCheckedChangeListener { _, checked ->
                if (syncingMarkFilters) return@setOnCheckedChangeListener
                onlyUnmarked = checked
                if (checked) {
                    syncingMarkFilters = true
                    onlyMarkedCheck.isChecked = false
                    syncingMarkFilters = false
                    onlyMarked = false
                }
                renderTable()
                revealCurrentMatch()
            }
        }
        onlyUnmarkedCheck.setOnClickListener { sounds.play(if (onlyUnmarkedCheck.isChecked) AppSounds.Sound.ON else AppSounds.Sound.OFF) }
        styleCheckBox(onlyUnmarkedCheck)
        options.addView(onlyUnmarkedCheck)
        onlyShortagesCheck = CheckBox(this).apply {
            text = "Faltantes"
            textSize = 11f
            setPadding(0, 0, dp(4), 0)
            isChecked = onlyShortages
            setOnCheckedChangeListener { _, checked ->
                if (syncingShortageFilter) return@setOnCheckedChangeListener
                onlyShortages = checked
                renderTable()
                revealCurrentMatch()
            }
        }
        onlyShortagesCheck.setOnClickListener { sounds.play(if (onlyShortagesCheck.isChecked) AppSounds.Sound.ON else AppSounds.Sound.OFF) }
        styleCheckBox(onlyShortagesCheck)
        options.addView(onlyShortagesCheck)
        options.addView(compactButton("Marcar halladas") { confirmMatches() })
        onlyMarkedCheck = CheckBox(this).apply {
            text = "Marcados"
            textSize = 11f
            setPadding(0, 0, dp(4), 0)
            isChecked = onlyMarked
            setOnCheckedChangeListener { _, checked ->
                if (syncingMarkFilters) return@setOnCheckedChangeListener
                onlyMarked = checked
                if (checked) {
                    syncingMarkFilters = true
                    onlyUnmarkedCheck.isChecked = false
                    syncingMarkFilters = false
                    onlyUnmarked = false
                }
                renderTable()
                revealCurrentMatch()
            }
        }
        onlyMarkedCheck.setOnClickListener { sounds.play(if (onlyMarkedCheck.isChecked) AppSounds.Sound.ON else AppSounds.Sound.OFF) }
        styleCheckBox(onlyMarkedCheck)
        options.addView(onlyMarkedCheck)
        options.addView(compactButton("Deshacer") { undo() })
        options.addView(compactButton("Borrar") { chooseWhatToClear() })
        options.addView(compactButton("Copiar") { startCopySelectionMode() })
        options.addView(boxColorFilterButton(CartonBoxBand.GREEN))
        options.addView(boxColorFilterButton(CartonBoxBand.YELLOW))
        options.addView(boxColorFilterButton(CartonBoxBand.RED))
        if (isTablet) groupTabletOptions(options)
        actions.addView(options)
        root.addView(actions, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, if (isTablet) dp(52) else dp(36),
        ))

        status = TextView(this).apply {
            textSize = 9f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(themeMutedColor)
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateStatusWidth() }
        }
        statusGroup.addView(status, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        oracleCancelButton = compactButton("X") {
            oracleView?.cancelSearch()
        }.apply {
            textSize = 12f
            minimumHeight = 0
            contentDescription = "Cancelar búsqueda de LPN"
            visibility = View.GONE
        }
        statusGroup.addView(oracleCancelButton, LinearLayout.LayoutParams(dp(36), dp(28)))
        statusRow.addView(statusGroup, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1f,
        ))
        filterIndicator = ImageView(this).apply {
            setImageResource(R.drawable.filter_indicator)
            contentDescription = "Filtros activos"
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                marginEnd = dp(3)
            }
        }
        statusRow.addView(filterIndicator)
        fullButton = compactButton("Full") {
            sounds.play(AppSounds.Sound.ON)
            showFullTable()
        }.apply {
            textSize = if (isTablet) 13f else 8f
            minimumHeight = 0
            setPadding(dp(4), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(
                if (isTablet) dp(84) else dp(50), if (isTablet) dp(40) else dp(24),
            ).apply { if (isTablet) marginStart = dp(6) }
            visibility = View.GONE
            contentDescription = "Mostrar todas las columnas"
        }
        statusRow.addView(fullButton)
        adjustButton = compactButton("Fijar") {
            toggleTableColumnsFixed()
            sounds.play(if (tableColumnsFixed && current?.shortagesMode != true) AppSounds.Sound.ON else AppSounds.Sound.OFF)
        }.apply {
            textSize = if (isTablet) 13f else 8f
            minimumHeight = 0
            setPadding(dp(4), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(
                if (isTablet) dp(84) else dp(65), if (isTablet) dp(40) else dp(24),
            ).apply { if (isTablet) marginStart = dp(6) }
        }
        statusRow.addView(adjustButton)
        shortagesButton = compactButton("Faltantes") {
            toggleShortagesMode()
            sounds.play(if (current?.shortagesMode == true) AppSounds.Sound.ON else AppSounds.Sound.OFF)
        }.apply {
            textSize = if (isTablet) 13f else 8f
            minimumHeight = 0
            setPadding(dp(4), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(
                if (isTablet) dp(104) else dp(65), if (isTablet) dp(40) else dp(24),
            ).apply { if (isTablet) marginStart = dp(6) }
            visibility = View.GONE
        }
        statusRow.addView(shortagesButton)
        sumButton = compactButton("+") { handleSumButton() }.apply {
            textSize = 14f
            minimumHeight = 0
            contentDescription = "Consultar suma de Precios o Nro Cajas seleccionados"
            visibility = View.GONE
        }
        statusRow.addView(sumButton, LinearLayout.LayoutParams(dp(36), if (isTablet) dp(40) else dp(28)))
        cancelSumButton = compactButton("×") { clearSumSelection() }.apply {
            textSize = 14f
            minimumHeight = 0
            contentDescription = "Cancelar selección de suma"
            visibility = View.GONE
        }
        statusRow.addView(cancelSumButton, LinearLayout.LayoutParams(dp(36), if (isTablet) dp(40) else dp(28)))
        copyCodeButton = compactButton("⧉") { copyCodeSelection() }.apply {
            textSize = 15f
            minimumHeight = 0
            contentDescription = "Copiar celdas seleccionadas"
            visibility = View.GONE
        }
        statusRow.addView(copyCodeButton, LinearLayout.LayoutParams(dp(36), if (isTablet) dp(40) else dp(28)))
        cancelCodeButton = compactButton("×") { clearCodeSelection() }.apply {
            textSize = 14f
            minimumHeight = 0
            contentDescription = "Cancelar selección de códigos"
            visibility = View.GONE
        }
        statusRow.addView(cancelCodeButton, LinearLayout.LayoutParams(dp(36), if (isTablet) dp(40) else dp(28)))
        root.addView(statusRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, if (isTablet) dp(46) else dp(28),
        ))

        tableHorizontal = LockableHorizontalScrollView(this).apply {
            isFillViewport = true
            isSmoothScrollingEnabled = true
            onViewportWidthChanged = { reframeColumns() }
            setBackground(background(themeSurfaceColor, themed(Color.rgb(218, 225, 233), themeBorderColor), 12))
        }
        tableScroll = TwoAxisScrollView(this, tableHorizontal).apply {
            isFillViewport = true
            addView(tableHorizontal)
        }
        tableScroll.setOnScrollChangeListener { _, _, _, _, _ ->
            renderRowsWindow()
        }
        tableContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        tableHorizontal.addView(tableContainer)
        root.addView(tableScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ).apply { topMargin = dp(2) })

        emptyState = TextView(this).apply {
            text = "Abre uno o varios archivos PDF, CSV o Excel para empezar."
            textSize = 14f
            setTextColor(themed(Color.rgb(100, 115, 135), themeMutedColor))
            gravity = Gravity.CENTER
        }
        root.addView(emptyState, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))
        root.addView(searchRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(42),
        ))
    }

    private fun groupTabletOptions(options: LinearLayout) {
        val checks = listOf(onlyMatchesCheck, onlyUnmarkedCheck, onlyShortagesCheck, onlyMarkedCheck)
        val colors = BAND_ORDER.mapNotNull { cartonBoxFilterButtons[it] }
        val children = (0 until options.childCount).map { options.getChildAt(it) }
        val others = children.filter { it !in checks && it !in colors }
        options.removeAllViews()
        fun group(views: List<View>, label: String? = null) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(2), dp(8), dp(2))
                background = background(
                    themeSurfaceColor, themed(Color.rgb(215, 222, 231), themeBorderColor), 10,
                )
                label?.let {
                    addView(TextView(this@MainActivity).apply {
                        text = it
                        textSize = 12f
                        setTextColor(themeMutedColor)
                        setPadding(0, 0, dp(8), 0)
                    })
                }
                views.forEachIndexed { index, view ->
                    (view.parent as? ViewGroup)?.removeView(view)
                    addView(view, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        if (view is Button) dp(40) else ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { if (index > 0) marginStart = dp(6) })
                }
            }
            options.addView(box, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48),
            ).apply { marginEnd = dp(12) })
        }
        checks.forEach { it.textSize = 13f }
        group(checks)
        group(others)
        group(colors, "Cajas")
    }

    private fun cartonBandCount(band: CartonBoxBand): Int {
        val table = current ?: return 0
        val column = table.headers.indexOf("Nro Cajas")
        if (column < 0) return 0
        return table.rows.count { cartonBoxesBand(it.getOrElse(column) { "" }) == band }
    }

    private fun refreshMatchCounter() {
        if (!::matchCounter.isInitialized) return
        val hasMatches = matches.isNotEmpty()
        matchCounter.text = if (hasMatches) "${matchIndex + 1}/${matches.size}" else "0/0"
        if (isTablet) {
            matchCounter.textSize = 13f
            matchCounter.setTypeface(null, if (hasMatches) Typeface.BOLD else Typeface.NORMAL)
            matchCounter.setTextColor(if (hasMatches) Color.WHITE else themeMutedColor)
            matchCounter.background = if (hasMatches) {
                background(Color.rgb(37, 99, 235), Color.rgb(37, 99, 235), 10)
            } else {
                null
            }
        }
    }

    private fun savedTabletZoom(table: PdfTable): Float =
        appPreferences.tabletZoom(table.shortagesMode, TABLET_FOCUSED_ZOOM)

    private fun row() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun weighted(gap: Int = 0) = LinearLayout.LayoutParams(
        0, dp(40), 1f,
    ).apply {
        if (gap > 0) this.marginStart = dp(gap)
    }

    private fun button(label: String, action: () -> Unit) =
        Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setOnClickListener { action() }
            styleControl(this)
        }

    private fun compactButton(label: String, action: () -> Unit) =
        Button(this).apply {
            text = label
            textSize = if (isTablet) 13f else 10f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(if (isTablet) 12 else 7), 0, dp(if (isTablet) 12 else 7), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, if (isTablet) dp(40) else dp(32),
            )
            setOnClickListener { action() }
            styleControl(this)
        }

    // Pinta un botón con los colores del tema, conservando su relleno interior.
    private fun styleControl(button: Button) {
        val left = button.paddingLeft
        val right = button.paddingRight
        val shape = background(
            themed(Color.rgb(230, 233, 237), Color.rgb(49, 59, 72)),
            themed(Color.rgb(198, 205, 214), Color.rgb(85, 98, 114)),
            4,
        )
        val pressed = themed(Color.rgb(104, 151, 199), Color.rgb(116, 172, 226))
        button.background = RippleDrawable(
            ColorStateList.valueOf(pressed), InsetDrawable(shape, dp(2), dp(2), dp(2), dp(2)), null,
        )
        button.stateListAnimator = null
        button.setPadding(left, 0, right, 0)
        button.setTextColor(themed(Color.rgb(38, 57, 82), Color.rgb(232, 236, 243)))
    }

    private fun styleCheckBox(box: CheckBox) {
        val checked = themed(Color.rgb(104, 151, 199), Color.rgb(116, 172, 226))
        box.buttonTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(checked, themeMutedColor),
        )
        box.setTextColor(themeTextColor)
    }

    private fun boxColorFilterButton(band: CartonBoxBand) =
        compactButton(band.label) {
            if (!cartonBoxFilters.add(band)) cartonBoxFilters.remove(band)
            sounds.play(if (band in cartonBoxFilters) AppSounds.Sound.ON else AppSounds.Sound.OFF)
            refreshBoxColorFilterButtons()
            renderTable()
            revealCurrentMatch()
        }.apply {
            cartonBoxFilterButtons[band] = this
            refreshBoxColorFilterButton(this, band)
        }

    private fun refreshBoxColorFilterButtons() {
        cartonBoxFilterButtons.forEach { (band, button) ->
            refreshBoxColorFilterButton(button, band)
        }
    }

    private fun refreshBoxColorFilterButton(button: Button, band: CartonBoxBand) {
        val selected = band in cartonBoxFilters
        val color = cartonBoxesBandColor(band)
        val count = cartonBandCount(band)
        val label = if (count > 0) "${band.label} $count" else band.label
        button.text = if (selected) "✓ $label" else label
        button.setTextColor(if (band == CartonBoxBand.YELLOW) Color.rgb(45, 37, 15) else Color.WHITE)
        button.setTypeface(
            button.typeface,
            if (selected) Typeface.BOLD else Typeface.NORMAL,
        )
        button.background = background(
            color,
            if (selected) Color.rgb(34, 45, 59) else color,
            8,
        )
    }

    private val isTablet: Boolean
        get() = resources.configuration.smallestScreenWidthDp >= 600

    // render = false: el llamador dibuja la tabla una sola vez después (evita doble render).
    private fun setZoom(value: Float, fitToScreen: Boolean = false, render: Boolean = true) {
        val minimumZoom = if (isTablet) minOf(0.25f, zoom) else if (current?.shortagesMode == true) 0.25f else 0.5f
        val maximumZoom = if (isTablet) maxOf(1.6f, zoom, if (fitToScreen) value else 1.6f) else 1.6f
        val next = value.coerceIn(if (isTablet && fitToScreen) 0.01f else minimumZoom, maximumZoom)
        if (abs(next - zoom) < 0.015f) return
        // En un zoom manual se recuerda lo que está al centro, para que siga ahí.
        val manual = !fitToScreen && ::tableHorizontal.isInitialized
        val horizontalAnchor = if (manual) captureHorizontalAnchor() else null
        val verticalAnchor = if (manual && tableScroll.scrollY > 0) captureVerticalAnchor() else null
        zoom = next
        // Un zoom manual desactiva "Fijar" y "Faltantes"; un solo toque los vuelve a activar.
        if (!fitToScreen) releaseCenteredModes()
        if (::zoomLabel.isInitialized) zoomLabel.text = "${(zoom * 100).roundToInt()}%"
        if (render) renderTable()
        if (manual) {
            horizontalAnchor?.let { restoreHorizontalAnchor(it) }
            verticalAnchor?.let { restoreVerticalAnchor(it) }
        } else if (::tableHorizontal.isInitialized) {
            tableHorizontal.post {
                if (tableColumnsFixed) scrollToInitialColumns()
                else tableHorizontal.scrollTo(0, 0)
            }
        }
    }

    // Devuelve la columna que está al centro y en qué parte de ella cae el centro.
    private fun captureHorizontalAnchor(): Pair<Int, Float>? {
        val header = tableContainer.getChildAt(0) as? ViewGroup ?: return null
        val center = tableHorizontal.scrollX + tableHorizontal.width / 2f - header.left
        for (column in 0 until header.childCount) {
            val cell = header.getChildAt(column)
            if (cell.width <= 0) continue
            if (center < cell.right || column == header.childCount - 1) {
                return column to ((center - cell.left) / cell.width).coerceIn(0f, 1f)
            }
        }
        return null
    }

    private fun restoreHorizontalAnchor(anchor: Pair<Int, Float>) {
        val table = current
        tableHorizontal.doOnPreDraw {
            if (current !== table) return@doOnPreDraw
            val header = tableContainer.getChildAt(0) as? ViewGroup ?: return@doOnPreDraw
            val cell = header.getChildAt(anchor.first) ?: return@doOnPreDraw
            val target = header.left + cell.left + cell.width * anchor.second - tableHorizontal.width / 2f
            val maxScroll = (tableContainer.width - tableHorizontal.width).coerceAtLeast(0)
            tableHorizontal.scrollTo(target.roundToInt().coerceIn(0, maxScroll), 0)
        }
    }

    private fun releaseCenteredModes() {
        val table = current ?: return
        if (!table.columnsFixed && !table.shortagesMode) return
        table.shortagesMode = false
        table.columnsFixed = false
        if (::tableHorizontal.isInitialized) tableHorizontal.horizontalScrollLocked = false
        refreshAdjustButton()
        refreshShortagesButton()
    }

    private fun toggleTableColumnsFixed() {
        val table = current ?: return
        if (isTablet && table.columnsFixed && !table.shortagesMode) {
            showFullTable()
            return
        }
        val wasFullAtTop = table.fullView && tableScroll.scrollY <= 0
        val anchor = captureVerticalAnchor()
        table.fullView = false
        if (table.shortagesMode) {
            table.shortagesMode = false
            refreshShortagesButton()
            fixTableColumns(revealMatch = anchor == null)
        } else if (tableColumnsFixed) {
            tableColumnsFixed = false
            tableHorizontal.horizontalScrollLocked = false
            refreshAdjustButton()
            renderTable()
        } else {
            fixTableColumns(revealMatch = anchor == null)
        }
        restoreVerticalAnchor(anchor)
        if (wasFullAtTop) keepTableAtTop(table)
    }

    private fun toggleShortagesMode() {
        val table = current ?: return
        if ("Faltantes" !in table.headers) return
        if (isTablet && table.shortagesMode) {
            showFullTable()
            return
        }
        val wasFullAtTop = table.fullView && tableScroll.scrollY <= 0
        val anchor = captureVerticalAnchor()
        table.fullView = false
        table.shortagesMode = !table.shortagesMode
        table.columnsFixed = table.shortagesMode
        tableHorizontal.horizontalScrollLocked = table.columnsFixed
        refreshAdjustButton()
        refreshShortagesButton()
        if (table.shortagesMode) setZoom(initialFocusedZoom(table), fitToScreen = true, render = false)
        renderTable()
        if (table.shortagesMode) scrollToInitialColumns()
        restoreVerticalAnchor(anchor)
        if (wasFullAtTop) keepTableAtTop(table)
    }

    private fun refreshShortagesButton() {
        if (!::shortagesButton.isInitialized) return
        val table = current
        shortagesButton.visibility = if (table?.headers?.contains("Faltantes") == true) View.VISIBLE else View.GONE
        styleCenterButton(shortagesButton, table?.shortagesMode == true)
        shortagesButton.contentDescription = if (table?.shortagesMode == true) {
            "Desactivar centrado de Faltantes"
        } else {
            "Centrar columnas hasta Faltantes"
        }
        // El filtro se muestra siempre que exista la columna; no se desactiva
        // automáticamente al combinarlo con otros filtros.
        val hasShortagesColumn = table?.headers?.contains("Faltantes") == true
        onlyShortagesCheck.visibility = if (hasShortagesColumn) View.VISIBLE else View.GONE
    }

    private fun fixTableColumns(revealMatch: Boolean = true) {
        val table = current ?: return
        if (!::tableHorizontal.isInitialized || tableHorizontal.width == 0) return
        tableColumnsFixed = true
        tableHorizontal.horizontalScrollLocked = true
        refreshAdjustButton()
        setZoom(initialFocusedZoom(table), fitToScreen = true, render = false)
        renderTable()
        scrollToInitialColumns()
        if (revealMatch && query.isNotBlank() && matches.isNotEmpty()) revealCurrentMatch(center = true)
    }

    private fun reframeColumns() {
        if (tableHorizontal.width == 0) return
        val table = current ?: return
        if (tableColumnsFixed || (isTablet && table.fullView)) {
            val previousZoom = zoom
            setZoom(initialFocusedZoom(table), fitToScreen = true)
            if (isTablet && tableColumnsFixed && zoom == previousZoom) renderTable()
        }
        tableHorizontal.post {
            if (isTablet && table.fullView) tableHorizontal.scrollTo(0, 0)
            else scrollToInitialColumns()
            if (query.isNotBlank() && matches.isNotEmpty()) revealCurrentMatch(center = true)
        }
    }

    private fun refreshAdjustButton() {
        if (::fullButton.isInitialized) {
            fullButton.visibility = if (isTablet && current != null) View.VISIBLE else View.GONE
            styleCenterButton(fullButton, isTablet && current?.fullView == true)
        }
        if (::adjustButton.isInitialized) {
            adjustButton.visibility = if (current == null) View.GONE else View.VISIBLE
            val active = tableColumnsFixed && current?.shortagesMode != true
            adjustButton.text = "Fijar"
            styleCenterButton(adjustButton, active)
            adjustButton.contentDescription = if (active) {
                "Desactivar centrado Fijar"
            } else {
                "Centrar columnas principales"
            }
        }
    }

    private fun showFullTable() {
        val table = current ?: return
        val atTop = tableScroll.scrollY <= 0
        val anchor = if (atTop) null else captureVerticalAnchor()
        table.fullView = true
        table.shortagesMode = false
        table.columnsFixed = false
        tableHorizontal.horizontalScrollLocked = false
        refreshAdjustButton()
        refreshShortagesButton()
        setZoom(initialFocusedZoom(table), fitToScreen = true, render = false)
        renderTable()
        tableHorizontal.post { tableHorizontal.scrollTo(0, 0) }
        restoreVerticalAnchor(anchor)
        if (atTop) keepTableAtTop(table)
    }

    private fun keepTableAtTop(table: PdfTable) {
        table.verticalScrollY = 0
        val generation = ++verticalAnchorGeneration
        tableScroll.doOnPreDraw {
            if (generation == verticalAnchorGeneration && current === table) {
                tableScroll.scrollTo(0, 0)
                stopVerticalScroll()
            }
        }
        tableScroll.post { if (current === table && generation == verticalAnchorGeneration) tableScroll.scrollTo(0, 0) }
    }

    private fun styleCenterButton(button: Button, active: Boolean) {
        button.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
        button.setTextColor(themed(Color.rgb(38, 57, 82), Color.rgb(232, 236, 243)))
        button.background = background(
            if (active) themed(Color.rgb(190, 218, 247), Color.rgb(40, 85, 130))
            else themed(Color.rgb(230, 233, 237), Color.rgb(49, 59, 72)),
            if (active) themed(Color.rgb(104, 151, 199), Color.rgb(116, 172, 226))
            else themed(Color.rgb(198, 205, 214), Color.rgb(85, 98, 114)),
            4,
        )
    }

    private fun refreshTableColumnsState() {
        tableHorizontal.horizontalScrollLocked = tableColumnsFixed
        refreshAdjustButton()
        refreshShortagesButton()
    }

    private fun focusSearchOrInitialColumns() {
        if (query.isNotBlank() && matches.isNotEmpty()) {
            revealCurrentMatch(center = true)
        } else {
            scrollToInitialColumns()
        }
    }

    private fun background(fill: Int, stroke: Int, radius: Int) =
        GradientDrawable().apply {
            setColor(fill)
            setStroke(dp(1), stroke)
            cornerRadius = dp(radius).toFloat()
        }

    private fun confirmDeleteWmsDownloads() {
        if (deletingWmsDownloads || oracleView?.isBusy == true) {
            Toast.makeText(this, "Espera a que termine la operación de WMS.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Borrar descargas de WMS")
            .setMessage(
                "Se borrarán permanentemente los PDF y archivos de Excel descargados por WMS " +
                        "en esta app. Los archivos fuera de esta carpeta no se borrarán y las " +
                        "pestañas abiertas permanecerán visibles. ¿Deseas continuar?",
            )
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Continuar") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("Confirmar eliminación")
                    .setMessage(
                        "Esta acción no se puede deshacer. ¿Confirmas que quieres borrar " +
                                "permanentemente las descargas de WMS?",
                    )
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Borrar") { _, _ -> deleteWmsDownloads() }
                    .show()
            }
            .show()
    }

    private fun deleteWmsDownloads() {
        if (deletingWmsDownloads || oracleView?.isBusy == true) {
            Toast.makeText(this, "Espera a que termine la operación de WMS.", Toast.LENGTH_LONG).show()
            return
        }
        deletingWmsDownloads = true
        thread(name = "delete-wms-downloads") {
            var deleted = 0
            var failed = 0
            var inProgress = 0
            var error: String? = null
            try {
                val directory = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.canonicalFile
                    ?: throw IOException("El almacenamiento de descargas no está disponible.")
                val files = if (directory.exists()) {
                    directory.listFiles() ?: throw IOException("No se pudo leer la carpeta de descargas.")
                } else {
                    emptyArray()
                }
                val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                val activeNames = mutableSetOf<String>()
                val completed = mutableMapOf<String, MutableList<Long>>()
                val cursor = manager.query(DownloadManager.Query())
                    ?: throw IOException("No se pudieron consultar las descargas.")
                cursor.use {
                    val titleColumn = it.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)
                    val statusColumn = it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                    val uriColumn = it.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)
                    val idColumn = it.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
                    while (it.moveToNext()) {
                        val name = it.getString(titleColumn) ?: continue
                        if (!WMS_DOWNLOAD_NAME.matches(name)) continue
                        when (it.getInt(statusColumn)) {
                            DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING,
                            DownloadManager.STATUS_PAUSED -> activeNames.add(name)
                            DownloadManager.STATUS_SUCCESSFUL -> {
                                val localUri = it.getString(uriColumn)?.let(Uri::parse) ?: continue
                                if (localUri.scheme != "file") continue
                                val path = localUri.path ?: continue
                                val file = File(path).canonicalFile
                                if (file.parentFile == directory && file.name == name) {
                                    completed.getOrPut(name) { mutableListOf() }.add(it.getLong(idColumn))
                                }
                            }
                        }
                    }
                }
                for (file in files) {
                    if (!WMS_DOWNLOAD_NAME.matches(file.name)) continue
                    if (file.name in activeNames) {
                        inProgress++
                        continue
                    }
                    try {
                        val canonical = file.canonicalFile
                        if (canonical.parentFile != directory || canonical.name != file.name || !file.isFile) {
                            throw IOException("La descarga no es un archivo normal en la carpeta esperada.")
                        }
                        for (id in completed[file.name].orEmpty()) {
                            if (manager.remove(id) != 1) {
                                throw IOException("No se pudo eliminar el registro de la descarga.")
                            }
                        }
                        if (file.exists() && !file.delete()) {
                            throw IOException("No se pudo borrar el archivo.")
                        }
                        deleted++
                    } catch (e: IOException) {
                        failed++
                        Log.e("MainActivity", "No se pudo borrar la descarga ${file.name}", e)
                    } catch (e: RuntimeException) {
                        failed++
                        Log.e("MainActivity", "No se pudo borrar la descarga ${file.name}", e)
                    }
                }
            } catch (e: IOException) {
                Log.e("MainActivity", "No se pudieron consultar las descargas de WMS", e)
                error = e.message ?: "No se pudieron consultar las descargas."
            } catch (e: RuntimeException) {
                Log.e("MainActivity", "No se pudieron consultar las descargas de WMS", e)
                error = "No se pudieron consultar las descargas."
            }
            runOnUiThread {
                deletingWmsDownloads = false
                if (!isFinishing && !isDestroyed) {
                    val message = buildString {
                        append("Archivos borrados: $deleted.")
                        if (inProgress > 0) append("\nDescargas en curso conservadas: $inProgress.")
                        if (failed > 0) append("\nNo se pudieron borrar $failed archivos.")
                        error?.let { append("\n$it") }
                    }
                    AlertDialog.Builder(this)
                        .setTitle(if (failed > 0 || error != null) "Eliminación incompleta" else "Descargas de WMS")
                        .setMessage(message)
                        .setPositiveButton("Aceptar", null)
                        .show()
                }
            }
        }
    }

    private fun openFiles() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                "application/pdf", "text/csv", "text/comma-separated-values",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.ms-excel", "application/octet-stream", "text/plain",
            ))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(intent, REQUEST_OPEN)
    }

    fun chooseLpnFormat(onChosen: (OracleWmsView.DocumentType) -> Unit) {
        val choices = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Buscar LPN con")
            .setView(choices)
            .setNegativeButton("Cancelar", null)
            .create()
        fun addChoice(icon: Int, description: String, format: OracleWmsView.DocumentType) {
            choices.addView(ImageButton(this).apply {
                setImageResource(icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setBackgroundColor(Color.TRANSPARENT)
                contentDescription = description
                setOnClickListener {
                    dialog.dismiss()
                    onChosen(format)
                }
            }, LinearLayout.LayoutParams(dp(72), dp(72)).apply {
                marginStart = dp(12)
                marginEnd = dp(12)
            })
        }
        addChoice(R.drawable.ic_pdf_lpn, "Buscar con PDF", OracleWmsView.DocumentType.PDF)
        addChoice(R.drawable.ic_excel_lpn, "Buscar con Excel", OracleWmsView.DocumentType.CSV)
        addChoice(R.drawable.ic_consola_lpn, "Buscar con consola", OracleWmsView.DocumentType.CONSOLE)
        dialog.show()
    }

    fun startBarcodeCameraSearch() {
        chooseLpnFormat { format ->
            imageScanGeneration++
            oracle().scanAndSearch(format)
        }
    }

    fun startBarcodeGallerySearch() {
        chooseLpnFormat { format -> openBarcodeImage(format) }
    }

    fun chooseTextImageSource() {
        AlertDialog.Builder(this)
            .setTitle("Leer texto desde")
            .setItems(arrayOf("Cámara", "Galería")) { _, which ->
                if (which == 0) captureTextPhoto() else openTextImage()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun captureTextPhoto() {
        imageScanGeneration++
        val directory = File(cacheDir, "text-captures")
        val photo = try {
            if (!directory.isDirectory && !directory.mkdirs()) {
                throw IOException("No se pudo crear el directorio temporal.")
            }
            File.createTempFile("text_", ".jpg", directory)
        } catch (error: IOException) {
            Log.w("TextScan", "No se pudo preparar la fotografía.", error)
            reportImageScanError(imageScanGeneration, "No se pudo preparar la cámara.")
            return
        }
        val uri = try {
            FileProvider.getUriForFile(this, "$packageName.textcapture", photo)
        } catch (error: IllegalArgumentException) {
            Log.w("TextScan", "No se pudo compartir la fotografía con la cámara.", error)
            deleteTextPhoto(photo)
            reportImageScanError(imageScanGeneration, "No se pudo preparar la cámara.")
            return
        }
        pendingTextPhotoName = photo.name
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            clipData = ClipData.newRawUri("Fotografía para leer texto", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        try {
            startActivityForResult(intent, REQUEST_TEXT_CAMERA)
        } catch (error: ActivityNotFoundException) {
            Log.w("TextScan", "No hay una cámara disponible.", error)
            pendingTextPhotoName = null
            deleteTextPhoto(photo)
            reportImageScanError(imageScanGeneration, "No hay una cámara disponible.")
        } catch (error: SecurityException) {
            Log.w("TextScan", "No se pudo abrir la cámara.", error)
            pendingTextPhotoName = null
            deleteTextPhoto(photo)
            reportImageScanError(imageScanGeneration, "No se pudo abrir la cámara.")
        }
    }

    private fun openTextImage() {
        imageScanGeneration++
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        try {
            startActivityForResult(intent, REQUEST_TEXT_IMAGE)
        } catch (error: ActivityNotFoundException) {
            Log.w("TextScan", "No hay un selector de imágenes disponible.", error)
            reportImageScanError(imageScanGeneration, "No hay un selector de imágenes disponible.")
        } catch (error: SecurityException) {
            Log.w("TextScan", "No se pudo abrir el selector de imágenes.", error)
            reportImageScanError(imageScanGeneration, "No se pudo abrir el selector de imágenes.")
        }
    }

    private fun deleteTextPhoto(photo: File?) {
        if (photo != null && photo.exists() && !photo.delete()) {
            Log.w("TextScan", "No se pudo borrar la fotografía temporal.")
        }
    }

    private fun cropTextImage(uri: Uri, photo: File? = null) {
        val generation = imageScanGeneration
        Toast.makeText(this, "Preparando imagen...", Toast.LENGTH_SHORT).show()
        thread(name = "prepare-text-crop") {
            var copy: File? = null
            val crop = try {
                copy = File.createTempFile("text_crop_", ".image", cacheDir)
                val input = contentResolver.openInputStream(uri)
                    ?: throw IOException("No se pudo abrir la imagen")
                input.use { source -> copy.outputStream().use { source.copyTo(it) } }
                TextImageCrop.open(copy)
            } catch (error: IOException) {
                Log.w("TextScan", "No se pudo preparar la imagen.", error)
                deleteTextPhoto(copy)
                runOnUiThread { reportImageScanError(generation, "No se pudo abrir la imagen.") }
                return@thread
            } catch (error: SecurityException) {
                Log.w("TextScan", "No se tiene permiso para leer la imagen.", error)
                deleteTextPhoto(copy)
                runOnUiThread { reportImageScanError(generation, "No se tiene permiso para leer la imagen.") }
                return@thread
            } catch (error: IllegalArgumentException) {
                Log.w("TextScan", "La imagen no es válida.", error)
                deleteTextPhoto(copy)
                runOnUiThread { reportImageScanError(generation, "La imagen no es válida.") }
                return@thread
            } finally {
                deleteTextPhoto(photo)
            }
            val imageFile = copy
            runOnUiThread {
                if (generation != imageScanGeneration || isFinishing || isDestroyed) {
                    deleteTextPhoto(imageFile)
                    return@runOnUiThread
                }
                val cropView = TextCropView(this, crop.preview)
                val content = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(context).apply {
                        text = "Arrastra el dedo sobre la imagen para seleccionar el texto."
                        setPadding(16, 8, 16, 8)
                    })
                    addView(cropView, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (resources.displayMetrics.heightPixels * 0.55f).toInt(),
                    ))
                }
                var submitted = false
                val dialog = AlertDialog.Builder(this)
                    .setTitle("Recortar imagen")
                    .setView(content)
                    .setPositiveButton("Continuar") { _, _ ->
                        submitted = true
                        val selection = cropView.selectedArea()
                        thread(name = "crop-text-image") {
                            val bitmap = try {
                                crop.crop(selection)
                            } catch (error: IOException) {
                                Log.w("TextScan", "No se pudo recortar la imagen.", error)
                                runOnUiThread { reportImageScanError(generation, "No se pudo recortar la imagen.") }
                                return@thread
                            } catch (error: IllegalArgumentException) {
                                Log.w("TextScan", "El recorte no es válido.", error)
                                runOnUiThread { reportImageScanError(generation, "El recorte no es válido.") }
                                return@thread
                            } finally {
                                deleteTextPhoto(imageFile)
                            }
                            recognizeTextImage(bitmap, generation)
                        }
                    }
                    .setNegativeButton("Cancelar", null)
                    .create()
                textCropDialog = dialog
                dialog.setOnDismissListener {
                    if (!submitted) deleteTextPhoto(imageFile)
                    if (textCropDialog === dialog) textCropDialog = null
                }
                dialog.show()
            }
        }
    }

    private fun recognizeTextImage(bitmap: Bitmap, generation: Int) {
        runOnUiThread {
            if (generation == imageScanGeneration && !isFinishing && !isDestroyed) {
                Toast.makeText(this, "Leyendo texto de la imagen...", Toast.LENGTH_SHORT).show()
            }
        }
        val image = InputImage.fromBitmap(bitmap, 0)
        thread(name = "text-image") {
            var imageShown = false
            val recognizer = try {
                TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            } catch (error: RuntimeException) {
                bitmap.recycle()
                Log.w("TextScan", "No se pudo preparar el reconocimiento de texto.", error)
                runOnUiThread { reportImageScanError(generation, "No se pudo preparar la lectura de texto.") }
                return@thread
            }
            try {
                recognizer.process(image)
                    .addOnSuccessListener { result ->
                        if (generation != imageScanGeneration || isFinishing || isDestroyed) return@addOnSuccessListener
                        val text = result.text.trim()
                        if (text.isEmpty()) {
                            reportImageScanError(generation, "No se encontró texto legible en la imagen.")
                        } else {
                            imageShown = true
                            selectRecognizedLpn(text, generation, bitmap)
                        }
                    }
                    .addOnFailureListener { error ->
                        Log.w("TextScan", "No se pudo reconocer el texto.", error)
                        reportImageScanError(generation, "No se pudo reconocer el texto de la imagen.")
                    }
                    .addOnCompleteListener {
                        recognizer.close()
                        if (!imageShown) bitmap.recycle()
                    }
            } catch (error: RuntimeException) {
                recognizer.close()
                bitmap.recycle()
                Log.w("TextScan", "No se pudo iniciar el reconocimiento de texto.", error)
                runOnUiThread { reportImageScanError(generation, "No se pudo leer el texto de la imagen.") }
            }
        }
    }

    private fun selectRecognizedLpn(text: String, generation: Int, bitmap: Bitmap) {
        val candidates = OCR_ST_PATTERN.findAll(text)
            .map { it.value }
            .distinctBy { it.uppercase(Locale.ROOT) }
            .toList()
        when (candidates.size) {
            0 -> confirmRecognizedText("", generation, bitmap, "No encontré texto que empiece por ST. Puedes ingresarlo.")
            1 -> confirmRecognizedText(candidates.first(), generation, bitmap)
            else -> AlertDialog.Builder(this)
                .setTitle("Selecciona el texto que empieza por ST")
                .setItems(candidates.toTypedArray()) { _, which ->
                    if (generation == imageScanGeneration && !isFinishing && !isDestroyed) {
                        confirmRecognizedText(candidates[which], generation, bitmap)
                    }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun confirmRecognizedText(
        text: String,
        generation: Int,
        bitmap: Bitmap,
        message: String = "Puedes editar el LPN antes de continuar.",
    ) {
        val input = EditText(this).apply {
            setText(text)
            setSelection(text.length)
            setSingleLine(false)
            minLines = 1
            maxLines = 6
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), 0, dp(24), 0)
            addView(ImageView(context).apply {
                setImageBitmap(bitmap)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "Imagen recortada para comparar con el texto"
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(150),
            ))
            addView(input, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("¿Es correcto el texto?")
            .setMessage(message)
            .setView(content)
            .setPositiveButton("Confirmar", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text.toString().trim()
                when {
                    value.isEmpty() -> input.error = "Ingresa un LPN."
                    value.contains('\n') || value.contains('\r') ->
                        input.error = "Deja un solo LPN en una línea."
                    else -> {
                        dialog.dismiss()
                        chooseLpnFormat { format ->
                            if (generation == imageScanGeneration && !isFinishing && !isDestroyed) {
                                oracle().searchScannedValue(value, format)
                            }
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun openBarcodeImage(format: OracleWmsView.DocumentType) {
        imageScanGeneration++
        pendingBarcodeImageFormat = format
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, REQUEST_BARCODE_IMAGE)
    }

    private fun scanBarcodeImage(uri: Uri, format: OracleWmsView.DocumentType) {
        val generation = imageScanGeneration
        Toast.makeText(this, "Leyendo código de la imagen...", Toast.LENGTH_SHORT).show()
        thread(name = "barcode-image") {
            val image = try {
                InputImage.fromFilePath(applicationContext, uri)
            } catch (error: IOException) {
                Log.w("TextScan", "No se pudo abrir la imagen para reconocimiento.", error)
                runOnUiThread { reportImageScanError(generation, "No se pudo abrir la imagen.") }
                return@thread
            } catch (error: SecurityException) {
                Log.w("TextScan", "Sin permiso para leer la imagen de reconocimiento.", error)
                runOnUiThread { reportImageScanError(generation, "No se tiene permiso para leer la imagen.") }
                return@thread
            } catch (error: IllegalArgumentException) {
                Log.w("TextScan", "Imagen de reconocimiento no valida.", error)
                runOnUiThread { reportImageScanError(generation, "La imagen no es válida.") }
                return@thread
            }
            val scanner = BarcodeScanning.getClient()
            scanner.process(image)
                .addOnSuccessListener { barcodes ->
                    if (generation != imageScanGeneration || isFinishing || isDestroyed) return@addOnSuccessListener
                    val values = barcodes.mapNotNull { barcode ->
                        barcode.rawValue?.trim()?.takeIf(String::isNotEmpty)
                            ?: barcode.displayValue?.trim()?.takeIf(String::isNotEmpty)
                    }.distinct()
                    when (values.size) {
                        0 -> reportImageScanError(generation, "No se encontró un código legible en la imagen.")
                        1 -> oracle().searchScannedValue(values.first(), format)
                        else -> AlertDialog.Builder(this)
                            .setTitle("Selecciona el código")
                            .setItems(values.toTypedArray()) { _, which ->
                                if (generation == imageScanGeneration && !isFinishing && !isDestroyed) {
                                    oracle().searchScannedValue(values[which], format)
                                }
                            }
                            .setNegativeButton("Cancelar", null)
                            .show()
                    }
                }
                .addOnFailureListener {
                    reportImageScanError(generation, "No se pudo leer el código de la imagen.")
                }
                .addOnCompleteListener { scanner.close() }
        }
    }

    private fun reportImageScanError(generation: Int, message: String) {
        if (generation == imageScanGeneration && !isFinishing && !isDestroyed) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Use document picker result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_TEXT_CAMERA) {
            val name = pendingTextPhotoName
            pendingTextPhotoName = null
            if (name == null) {
                if (resultCode == RESULT_OK) {
                    reportImageScanError(imageScanGeneration, "No se recibió la fotografía.")
                }
                return
            }
            val photo = File(File(cacheDir, "text-captures"), name)
            if (resultCode == RESULT_OK) {
                val uri = FileProvider.getUriForFile(this, "$packageName.textcapture", photo)
                cropTextImage(uri, photo)
            } else {
                deleteTextPhoto(photo)
            }
            return
        }
        if (requestCode == REQUEST_TEXT_IMAGE) {
            if (resultCode == RESULT_OK) {
                val uri = data?.data
                if (uri != null) cropTextImage(uri)
                else reportImageScanError(imageScanGeneration, "No se recibió una imagen.")
            }
            return
        }
        if (requestCode == REQUEST_BARCODE_IMAGE) {
            val format = pendingBarcodeImageFormat
            pendingBarcodeImageFormat = null
            if (resultCode == RESULT_OK) {
                val uri = data?.data
                when {
                    format == null -> Toast.makeText(this, "No se pudo determinar el formato elegido.", Toast.LENGTH_LONG).show()
                    uri == null -> Toast.makeText(this, "No se recibió una imagen.", Toast.LENGTH_LONG).show()
                    else -> scanBarcodeImage(uri, format)
                }
            }
            return
        }
        if (requestCode == REQUEST_OPEN && resultCode == RESULT_OK && data != null) {
            val uris = mutableListOf<Uri>()
            data.data?.let(uris::add)
            data.clipData?.let { clip ->
                for (index in 0 until clip.itemCount) {
                    clip.getItemAt(index).uri?.let(uris::add)
                }
            }
            val unique = uris.distinct()
            if (unique.isNotEmpty()) parsePdfs(unique)
        }
    }

    private fun parsePdfs(
        uris: List<Uri>,
        expectedLpn: String? = null,
        isCurrentImport: () -> Boolean = { true },
    ) {
        setTableStatus("Leyendo ${uris.size} archivo(s)...")
        thread(name = "pdf-import") {
            val parsed = mutableListOf<PdfTable>()
            val errors = mutableListOf<String>()
            for (uri in uris) {
                try {
                    val permission = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    runCatching {
                        contentResolver.takePersistableUriPermission(uri, permission)
                    }
                    val name = displayName(uri)
                    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    val table = if (extension == "csv" || extension == "xlsx") {
                        val input = contentResolver.openInputStream(uri)
                            ?: throw IllegalArgumentException("No se pudo abrir $name")
                        val imported = input.use {
                            if (extension == "csv") SpreadsheetParser.parseCsv(it, expectedLpn)
                            else SpreadsheetParser.parseXlsx(it)
                        }
                        PdfTable(
                            name = name,
                            headers = imported.headers,
                            rows = imported.rows.toMutableList(),
                            cartonNumber = imported.lpn,
                            cartonBoxes = imported.totalBoxes,
                        )
                    } else if (extension == "pdf" || contentResolver.getType(uri) == "application/pdf") {
                        swapCodeColumns(PackingListParser.parse(this, uri, name))
                    } else {
                        throw IllegalArgumentException("Formato no compatible. Usa PDF, CSV o XLSX.")
                    }
                    parsed += withShortagesColumn(table).copy(
                        columnsFixed = true,
                        shortagesMode = false,
                        fullView = false,
                    ).apply {
                        // Orden inicial: Nro Cajas de mayor a menor.
                        sortedColumn = headers.indexOf("Nro Cajas")
                        sortDescending = true
                    }
                } catch (error: Exception) {
                    Log.e("MainActivity", "No se pudo leer el archivo seleccionado.", error)
                    errors += "${displayName(uri)}: ${error.message ?: "error de lectura"}"
                }

            }
            runOnUiThread {
                if (!isCurrentImport()) return@runOnUiThread
                if (parsed.isNotEmpty()) {
                    saveCurrentScrollPosition()
                    tables += parsed
                    selectedIndex = tables.lastIndex
                    resetSearch()
                    refreshTableColumnsState()
                    refresh(centerFocusedColumns = true, restoreVerticalPosition = true)
                    preloadLpnInfo(parsed.mapNotNull { it.cartonNumber })
                    updateLpnInfoPriority()
                }
                if (errors.isNotEmpty()) {
                    AlertDialog.Builder(this)
                        .setTitle("Algunos archivos no se pudieron leer")
                        .setMessage(errors.joinToString("\n\n"))
                        .setPositiveButton("Cerrar", null)
                        .show()
                }
                if (parsed.isNotEmpty()) {
                    Toast.makeText(this, "${parsed.size} archivo(s) cargado(s)", Toast.LENGTH_SHORT).show()
                }
                val warnings = parsed.mapNotNull { it.parseWarning }
                if (warnings.isNotEmpty()) {
                    Toast.makeText(this, warnings.first(), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun withShortagesColumn(table: PdfTable): PdfTable {
        val index = table.headers.indexOf("Nro Cajas") + 1
        require(index > 0) { "No se encontró la columna Nro Cajas." }
        val headers = table.headers.toMutableList().apply { add(index, "Faltantes") }
        val rows = table.rows.map { row -> row.toMutableList().apply { add(index, "") }.toList() }.toMutableList()
        return table.copy(headers = headers, rows = rows)
    }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (column >= 0) cursor.getString(column)?.let { return it }
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf(String::isNotBlank)
            ?: "Packing list"
    }

    private fun resetSearch() {
        clearSumSelection(render = false)
        cancelPendingSearchUpdate()
        query = ""
        matches = emptyList()
        matchIndex = 0
        evaluatedQuery = ""
        if (::searchInput.isInitialized) {
            suppressSearchUpdates = true
            try {
                searchInput.setText("")
            } finally {
                suppressSearchUpdates = false
            }
        }
    }

    private fun performSearch() {
        cancelPendingSearchUpdate()
        val requestedQuery = searchInput.text.toString().trim()
        if (requestedQuery != query) {
            query = requestedQuery
            matchIndex = 0
        }
        if (query != evaluatedQuery) {
            matchIndex = 0
            recalculateMatches()
        } else if (matches.isNotEmpty()) {
            matchIndex = (matchIndex + 1) % matches.size
        } else {
            matchIndex = 0
        }
        renderTable()
        revealCurrentMatch()
    }

    private fun scheduleSearchUpdate() {
        cancelPendingSearchUpdate()
        val update = Runnable {
            pendingSearchUpdate = null
            recalculateMatches()
            renderTable()
            revealCurrentMatch()
        }
        pendingSearchUpdate = update
        searchHandler.postDelayed(update, SEARCH_DEBOUNCE_MS)
    }

    private fun cancelPendingSearchUpdate() {
        pendingSearchUpdate?.let(searchHandler::removeCallbacks)
        pendingSearchUpdate = null
    }

    private fun updateSearchSettingsButton() {
        val restricted = searchColumns != null
        searchSettingsButton.setColorFilter(
            if (restricted) themed(Color.rgb(25, 100, 177), Color.rgb(140, 190, 255))
            else themeMutedColor,
        )
        searchSettingsButton.contentDescription =
            if (restricted) "Configurar búsqueda: columnas específicas"
            else "Configurar búsqueda: todas las columnas"
    }

    private fun chooseSearchColumns() {
        val options = arrayOf("Todas las columnas", "Columnas específicas")
        AlertDialog.Builder(this)
            .setTitle("Buscar palabras en")
            .setSingleChoiceItems(options, if (searchColumns == null) 0 else 1) { dialog, choice ->
                dialog.dismiss()
                if (choice == 0) {
                    applySearchColumns(null)
                } else {
                    chooseSpecificSearchColumns()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun chooseSpecificSearchColumns() {
        val selected = BooleanArray(SEARCH_COLUMN_OPTIONS.size) { index ->
            searchColumns?.contains(SEARCH_COLUMN_OPTIONS[index]) ?: false
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Columnas para buscar")
            .setMultiChoiceItems(SEARCH_COLUMN_OPTIONS.toTypedArray(), selected) { _, index, checked ->
                selected[index] = checked
            }
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Guardar", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val columns = SEARCH_COLUMN_OPTIONS.filterIndexed { index, _ -> selected[index] }.toSet()
                if (columns.isEmpty()) {
                    Toast.makeText(this, "Selecciona al menos una columna.", Toast.LENGTH_SHORT).show()
                } else {
                    applySearchColumns(columns)
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }

    private fun applySearchColumns(columns: Set<String>?) {
        searchColumns = columns
        appPreferences.searchColumns = columns
        updateSearchSettingsButton()
        cancelPendingSearchUpdate()
        matchIndex = 0
        recalculateMatches()
        renderTable()
        revealCurrentMatch()
    }

    private fun recalculateMatches() {
        val table = current ?: run {
            matches = emptyList()
            evaluatedQuery = query
            return
        }
        val alternatives = searchGroups(query)
        val terms = alternatives.flatten().distinct()
        val columns = table.headers.indices.filter { column ->
            searchColumns?.contains(table.headers[column]) ?: true
        }
        val found = mutableListOf<CellRef>()
        // Recorrer en el orden visible evita construir un mapa de posiciones y
        // ordenar después todas las celdas coincidentes.
        val orderedRows = if (sortedColumn >= 0 && sortedRows.isNotEmpty()) {
            sortedRows
        } else {
            table.rows.indices
        }
        if (alternatives.isNotEmpty()) {
            for (rowIndex in orderedRows) {
                val row = table.normalizedRows.getOrNull(rowIndex) ?: continue
                val rowMatches = alternatives.any { group ->
                    group.all { term -> columns.any { column -> row.getOrNull(column)?.contains(term) == true } }
                }
                if (!rowMatches) continue
                for (column in columns) {
                    val value = row.getOrNull(column) ?: continue
                    if (terms.any(value::contains)) found.add(CellRef(rowIndex, column))
                }
            }
        }
        matches = found
        matchIndex = matchIndex.coerceIn(0, max(0, matches.lastIndex))
        evaluatedQuery = query
    }

    private fun normalize(value: String): String = normalizeSearchText(value)

    private fun searchGroups(value: String): List<List<String>> =
        value.split(',').map { part ->
            normalize(part).split(Regex("\\s+")).filter(String::isNotBlank)
        }.filter { it.isNotEmpty() }

    private fun words(value: String): List<String> = searchGroups(value).flatten().distinct()

    private fun moveMatch(delta: Int) {
        if (matches.isEmpty()) {
            sounds.play(AppSounds.Sound.ERROR)
            setTableStatus("No hay coincidencias para recorrer.")
            return
        }
        matchIndex = (matchIndex + delta + matches.size) % matches.size
        renderTable()
        revealCurrentMatch()
    }

    private fun revealCurrentMatch(center: Boolean = false) {
        val table = current ?: return
        val cell = matches.getOrNull(matchIndex) ?: return
        val visibleIndex = rowsPendingRender.indexOf(cell.row)
        if (visibleIndex < 0) return
        ensureRowRendered(visibleIndex)
        val columnLeft = (0 until cell.column).sumOf { column ->
            dp((renderColumnWidths.getOrElse(column) { 0 } * zoom).roundToInt())
        }
        val cellWidth = dp((renderColumnWidths.getOrElse(cell.column) { 0 } * zoom).roundToInt())
        tableScroll.post {
            if (current !== table) return@post
            val cellLeft = columnLeft
            val cellRight = cellLeft + cellWidth
            val visibleLeft = tableHorizontal.scrollX
            val visibleRight = visibleLeft + tableHorizontal.width
            val targetX = if (tableColumnsFixed) {
                visibleLeft
            } else if (center) {
                (cellLeft + cellWidth / 2 - tableHorizontal.width / 2)
                    .coerceIn(0, (tableContainer.width - tableHorizontal.width).coerceAtLeast(0))
            } else {
                when {
                    cellLeft < visibleLeft -> cellLeft
                    cellRight > visibleRight -> cellRight - tableHorizontal.width
                    else -> visibleLeft
                }.coerceAtLeast(0)
            }
            tableHorizontal.smoothScrollTo(targetX, 0)
            val rowTop = rowTopPx(visibleIndex)
            val targetY = if (center) {
                rowTop + rowHeightPx() / 2 - tableScroll.height / 2
            } else {
                rowTop
            }
            tableScroll.smoothScrollTo(0, targetY.coerceAtLeast(0))
        }
    }

    private fun visibleRows(): List<Int> {
        val table = current ?: return emptyList()
        val order = sortedRows
        val hasRowFilters = (onlyMatches && query.isNotBlank()) ||
                onlyMarked || onlyUnmarked || cartonBoxFilters.isNotEmpty() || onlyShortages
        if (!hasRowFilters) return if (order.isEmpty()) table.rows.indices.toList() else order

        val matchRows = if (onlyMatches && query.isNotBlank()) {
            matches.asSequence().map { it.row }.toHashSet()
        } else null
        val markedRows = if (onlyMarked || onlyUnmarked) {
            table.painted.asSequence().map { it.row }.toHashSet()
        } else null
        val boxesColumn = if (cartonBoxFilters.isNotEmpty()) table.headers.indexOf("Nro Cajas") else -1
        val shortagesColumn = if (onlyShortages) table.headers.indexOf("Faltantes") else -1
        val result = ArrayList<Int>()
        val rowCount = if (order.isEmpty()) table.rows.size else order.size

        // Una sola pasada evita encadenar filter() y crear varias listas intermedias
        // del tamaño completo de la tabla.
        for (position in 0 until rowCount) {
            val rowIndex = if (order.isEmpty()) position else order[position]
            if (matchRows != null && rowIndex !in matchRows) continue
            // Los filtros de marcas y faltantes son independientes y se combinan
            // mediante AND: la fila debe cumplir ambos cuando están activos.
            val rowIsMarked = markedRows?.contains(rowIndex) == true
            val hasMarkFilter = onlyMarked || onlyUnmarked
            val passesMarkFilter = !hasMarkFilter ||
                    (onlyMarked && rowIsMarked) || (onlyUnmarked && !rowIsMarked)
            val shortageValue = if (shortagesColumn >= 0) {
                table.rows[rowIndex].getOrElse(shortagesColumn) { "" }.trim()
            } else ""
            val shortageNumber = shortageValue.replace(',', '.').toDoubleOrNull()
            val passesShortageFilter = !onlyShortages ||
                    (shortagesColumn >= 0 && (shortageNumber?.let { it > 0.0 }
                        ?: shortageValue.isNotEmpty()))
            // OR entre los criterios activos: basta con cumplir marca o faltantes.
            val hasMarkOrShortageFilter = hasMarkFilter || onlyShortages
            val passesMarkOrShortageFilter = !hasMarkOrShortageFilter ||
                    (hasMarkFilter && passesMarkFilter) ||
                    (onlyShortages && passesShortageFilter)
            if (!passesMarkOrShortageFilter) continue

            if (boxesColumn >= 0 && cartonBoxesBand(
                    table.rows[rowIndex].getOrElse(boxesColumn) { "" },
                ) !in cartonBoxFilters) continue
            result.add(rowIndex)
        }
        return result
    }

    private fun refreshFilterIndicator() {
        if (!::filterIndicator.isInitialized) return
        val hasActiveFilters =
            (onlyMatches && query.isNotBlank()) ||
                    onlyMarked ||
                    onlyUnmarked ||
                    (onlyShortages && current?.headers?.contains("Faltantes") == true) ||
                    cartonBoxFilters.isNotEmpty()
        filterIndicator.visibility = if (hasActiveFilters) View.VISIBLE else View.GONE
    }

    private fun refresh(
        centerFocusedColumns: Boolean = false,
        restoreVerticalPosition: Boolean = false,
    ) {
        refreshAdjustButton()
        refreshShortagesButton()
        refreshTableTabs()
        emptyState.visibility = if (current == null) View.VISIBLE else View.GONE
        tableScroll.visibility = if (current == null) View.GONE else View.VISIBLE
        recalculateMatches()
        renderTable()
        val tableToRestore = if (restoreVerticalPosition) current else null
        val restoreGeneration = if (restoreVerticalPosition) ++scrollRestoreGeneration else scrollRestoreGeneration
        if (restoreVerticalPosition) pendingScrollRestore = tableToRestore
        if (centerFocusedColumns && current != null) {
            tableHorizontal.post {
                val table = current ?: return@post
                if (restoreVerticalPosition && (table !== tableToRestore || restoreGeneration != scrollRestoreGeneration)) {
                    return@post
                }
                setZoom(initialFocusedZoom(table), fitToScreen = true)
                if (tableToRestore != null) restoreScrollPosition(tableToRestore, restoreGeneration)
                tableHorizontal.post {
                    if (isTablet && table.fullView) tableHorizontal.scrollTo(0, 0)
                    else focusSearchOrInitialColumns()
                }
            }
        } else if (current != null) {
            scrollToInitialColumns()
            if (tableToRestore != null) restoreScrollPosition(tableToRestore, restoreGeneration)
        }
    }

    private fun saveCurrentScrollPosition() {
        verticalAnchorGeneration++
        val table = current ?: return
        if (pendingScrollRestore !== table) table.verticalScrollY = tableScroll.scrollY
        stopVerticalScroll()
    }

    private fun captureVerticalAnchor(): VerticalAnchor? {
        val table = current ?: return null
        val center = tableScroll.scrollY + tableScroll.height / 2f
        val containerTop = tableHorizontal.top + tableContainer.top
        var bestIndex = -1
        var bestDistance = Float.MAX_VALUE
        // Solo las filas realmente creadas tienen coordenadas y altura medibles.
        for (index in renderedStartIndex until (renderedStartIndex + renderedRowsCount)) {
            val row = renderedRowAt(index) ?: continue
            if (row.height <= 0) continue
            val top = containerTop + row.top
            val distance = when {
                center < top -> top - center
                center > top + row.height -> center - top - row.height
                else -> 0f
            }
            if (distance < bestDistance) {
                bestIndex = index
                bestDistance = distance
            }
        }
        if (bestIndex < 0) return null
        val row = renderedRowAt(bestIndex) ?: return null
        val top = containerTop + row.top
        val fraction = ((center - top) / row.height).coerceIn(0f, 1f)
        val viewportY = top + row.height * fraction - tableScroll.scrollY
        stopVerticalScroll()
        return VerticalAnchor(table, rowsPendingRender.getOrNull(bestIndex) ?: return null, fraction, viewportY)
    }

    private fun restoreVerticalAnchor(anchor: VerticalAnchor?) {
        val generation = ++verticalAnchorGeneration
        if (anchor == null) return
        tableScroll.doOnPreDraw {
            if (generation != verticalAnchorGeneration || current !== anchor.table) return@doOnPreDraw
            val index = rowsPendingRender.indexOf(anchor.row)
            if (index < 0) return@doOnPreDraw
            ensureRowRendered(index)
            val top = tableHorizontal.top + tableContainer.top + rowTopPx(index)
            val target = (top + rowHeightPx() * anchor.fraction - anchor.viewportY).roundToInt()
            tableScroll.scrollTo(0, target.coerceAtLeast(0))
            stopVerticalScroll()
        }
    }

    private fun stopVerticalScroll() {
        // Replace any ongoing scroll animation with one at the current position.
        tableScroll.smoothScrollTo(0, tableScroll.scrollY)
    }

    private fun restoreScrollPosition(table: PdfTable, generation: Int) {
        tableScroll.doOnPreDraw {
            if (generation == scrollRestoreGeneration && current === table) {
                tableScroll.scrollTo(0, table.verticalScrollY)
                stopVerticalScroll()
                pendingScrollRestore = null
            }
        }
    }

    private fun initialFocusedZoom(table: PdfTable): Float {
        if (!::tableHorizontal.isInitialized || tableHorizontal.width == 0) return 1f
        val widths = tableColumnWidths(table)
        val full = isTablet && table.fullView
        val firstColumn = if (full) 0 else focusedFirstColumn(table)
        val lastColumn = if (full) widths.lastIndex else focusedLastColumn(table)
        if (firstColumn < 0 || lastColumn < firstColumn) return 1f
        val focusedWidth = widths.slice(firstColumn..lastColumn).sum() +
                if (full) 0 else (FOCUSED_FIRST_COLUMN_MIN_WIDTH_DP - widths[firstColumn]).coerceAtLeast(0)
        val availableDp = (tableHorizontal.width - dp(12)).toFloat() /
                resources.displayMetrics.density
        if (focusedWidth <= 0 || availableDp <= 0f) return 1f
        val minimumZoom = if (table.shortagesMode) 0.25f else 0.5f
        return if (isTablet && full) availableDp / focusedWidth
        else if (isTablet) savedTabletZoom(table)
        else (availableDp / focusedWidth).coerceIn(minimumZoom, 1f)
    }

    private fun scrollToInitialColumns() {
        val table = current ?: return
        val firstColumn = focusedFirstColumn(table)
        val lastColumn = focusedLastColumn(table)
        if (firstColumn < 0 || lastColumn < firstColumn) {
            tableHorizontal.post { tableHorizontal.scrollTo(0, 0) }
            return
        }

        tableHorizontal.post {
            val headerRow = tableContainer.getChildAt(0) as? ViewGroup ?: return@post
            if (lastColumn >= headerRow.childCount) return@post

            val first = headerRow.getChildAt(firstColumn)
            val last = headerRow.getChildAt(lastColumn)
            val maxScroll = (tableContainer.width - tableHorizontal.width).coerceAtLeast(0)
            val groupWidth = last.right - first.left
            val targetX = if (groupWidth > tableHorizontal.width) {
                (headerRow.left + first.left).coerceIn(0, maxScroll)
            } else {
                (headerRow.left + (first.left + last.right) / 2 - tableHorizontal.width / 2)
                    .coerceIn(0, maxScroll)
            }
            tableHorizontal.scrollTo(targetX, 0)
        }
    }

    private fun focusedFirstColumn(table: PdfTable): Int {
        val style = table.headers.indexOfFirst { it.equals("Estilo", ignoreCase = true) }
        return if (style >= 0) style else table.headers.indexOfFirst {
            it.equals("Codigo", ignoreCase = true)
        }
    }

    private fun focusedLastColumn(table: PdfTable): Int =
        table.headers.indexOf(if (table.shortagesMode) "Faltantes" else "Nro Cajas")

    private fun refreshTableTabs() {
        tableTabs.removeAllViews()
        tableTabsScroll.visibility = if (tables.isEmpty()) View.GONE else View.VISIBLE
        var selectedTab: View? = null
        tables.forEachIndexed { index, table ->
            val label = tableLabel(index)
            val selected = index == selectedIndex
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(7), 0, dp(2), 0)
                background = background(
                    if (selected) themed(Color.rgb(224, 235, 248), Color.rgb(48, 75, 104)) else themeSurfaceColor,
                    if (selected) themed(Color.rgb(139, 165, 195), Color.rgb(116, 160, 205)) else themeBorderColor,
                    7,
                )
                setOnClickListener { selectTable(index) }
                setOnLongClickListener { showTabName(index); true }
            }
            val nameView = TextView(this).apply {
                text = label
                textSize = 11f
                maxLines = 1
                maxWidth = dp(150)
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(themed(Color.rgb(38, 57, 82), themeTextColor))
                setOnClickListener { selectTable(index) }
                setOnLongClickListener { showTabName(index); true }
            }
            tab.addView(nameView, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30),
            ))
            val closeView = TextView(this).apply {
                text = "×"
                textSize = 18f
                gravity = Gravity.CENTER
                setTextColor(themed(Color.rgb(90, 100, 112), themeMutedColor))
                contentDescription = "Cerrar $label"
                setOnClickListener { requestCloseTable(index) }
            }
            tab.addView(closeView, LinearLayout.LayoutParams(dp(26), dp(30)))
            tableTabs.addView(tab, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30),
            ).apply { marginEnd = dp(6) })
            if (selected) selectedTab = tab
        }
        selectedTab?.let { tab ->
            tableTabsScroll.post { tableTabsScroll.smoothScrollTo(tab.left, 0) }
        }
    }

    private fun tableLabel(index: Int): String {
        val cartonNumber = tables[index].cartonNumber
            ?: return "Documento ${index + 1}"
        val duplicateCount = tables.count { it.cartonNumber == cartonNumber }
        return if (duplicateCount > 1) "$cartonNumber (${index + 1})" else cartonNumber
    }

    private fun showTabName(index: Int) {
        val table = tables.getOrNull(index) ?: return
        val name = table.cartonNumber ?: tableLabel(index)
        val text = TextView(this).apply {
            this.text = name
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(themeTextColor)
            setTextIsSelectable(true)
            setPadding(dp(16), dp(20), dp(16), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle("Nombre de la pestaña")
            .setView(text)
            .setNegativeButton("Cerrar", null)
            .setPositiveButton("Copiar todo") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("LPN", name))
                Toast.makeText(this, "Texto copiado.", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun startCopySelectionMode() {
        clearSumSelection()
        clearCodeSelection()
        copySelectionMode = true
        updateCodeSelectionButtons()
        Toast.makeText(this, "Modo copiar: toca cualquier celda para agregarla. Puedes repetir celdas; pulsa ⧉ para copiar.", Toast.LENGTH_LONG).show()
    }

    private fun addCopySelection(ref: CellRef) {
        val table = current ?: return
        val value = table.rows.getOrNull(ref.row)?.getOrNull(ref.column)
        if (value.isNullOrBlank()) {
            Toast.makeText(this, "La celda está vacía.", Toast.LENGTH_SHORT).show()
            return
        }
        codeCells.add(ref)
        sounds.play(AppSounds.Sound.TAP)
        updateCodeSelectionButtons()
        refreshCodeCellAppearance(ref)
    }

    private fun copyCodeSelection() {
        val table = current ?: return
        if (codeCells.isEmpty()) {
            Toast.makeText(this, "Selecciona al menos una celda.", Toast.LENGTH_SHORT).show()
            return
        }
        val values = codeCells.mapNotNull { ref ->
            table.rows.getOrNull(ref.row)?.getOrNull(ref.column)?.takeIf(String::isNotBlank)
        }
        if (values.isEmpty()) {
            Toast.makeText(this, "La selección no contiene valores para copiar.", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Celdas", values.joinToString(",")))
        Toast.makeText(this, "${values.size} valores copiados.", Toast.LENGTH_SHORT).show()
        clearCodeSelection()
    }

    private fun clearCodeSelection() {
        val previouslySelected = codeCells.distinct().toList()
        codeCells.clear()
        copySelectionMode = false
        updateCodeSelectionButtons()
        previouslySelected.forEach(::refreshCodeCellAppearance)
    }

    private fun updateCodeSelectionButtons() {
        if (::copyCodeButton.isInitialized) copyCodeButton.visibility =
            if (copySelectionMode && codeCells.isNotEmpty()) View.VISIBLE else View.GONE
        if (::cancelCodeButton.isInitialized) cancelCodeButton.visibility =
            if (copySelectionMode) View.VISIBLE else View.GONE
    }

    private fun showCellBarcode(columnName: String, rawValue: String) {
        val value = rawValue.trim()
        if (value.isEmpty() || !Code128.canEncode(value)) {
            Toast.makeText(this, "El valor de $columnName no se puede representar como código de barras.", Toast.LENGTH_SHORT).show()
            return
        }
        val maxWidth = minOf(resources.displayMetrics.widthPixels - dp(80), dp(480))
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(20), dp(12), dp(12))
            setBackgroundColor(themeSurfaceColor)
            addView(ImageView(this@MainActivity).apply {
                setImageBitmap(Code128.bitmap(value, maxWidth, dp(140)))
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = "Código de barras de $columnName: $value"
            })
            addView(TextView(this@MainActivity).apply {
                text = value
                textSize = 18f
                gravity = Gravity.CENTER
                setTextColor(themeTextColor)
                setTextIsSelectable(true)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            })
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(8), 0, 0)
        }
        fun actionButton(glyph: String, description: String, onClick: () -> Unit): ImageButton =
            ImageButton(this).apply {
                contentDescription = description
                setImageDrawable(ActionGlyphDrawable(themeIconColor, glyph))
                background = GradientDrawable().apply {
                    setColor(themeBackgroundColor)
                    setStroke(dp(1), themeBorderColor)
                    cornerRadius = dp(8).toFloat()
                }
                setPadding(dp(10), dp(10), dp(10), dp(10))
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(40)).apply { marginStart = dp(8) }
                setOnClickListener { onClick() }
            }
        val dialog = AlertDialog.Builder(this)
            .setTitle(columnName)
            .setView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(card)
                addView(actions)
            })
            .create()
        actions.addView(actionButton("copy", "Copiar código o selección") {
            val table = current
            val selectedValues = if (codeCells.isNotEmpty() && table != null) {
                codeCells.sortedWith(compareBy<CellRef> { it.row }.thenBy { it.column })
                    .mapNotNull { ref -> table.rows.getOrNull(ref.row)?.getOrNull(ref.column)?.takeIf(String::isNotBlank) }
            } else emptyList()
            val valuesToCopy = selectedValues.ifEmpty { listOf(value) }
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(columnName, valuesToCopy.joinToString(",")))
            Toast.makeText(this, if (selectedValues.isNotEmpty()) "${valuesToCopy.size} valores copiados." else "Código copiado.", Toast.LENGTH_SHORT).show()
            if (selectedValues.isNotEmpty()) clearCodeSelection()
        })
        actions.addView(actionButton("close", "Cerrar") { dialog.dismiss() })
        dialog.show()
    }

    private fun showBarcode() {
        val lpn = current?.cartonNumber
        if (lpn == null || !Code128.canEncode(lpn)) {
            sounds.play(AppSounds.Sound.ERROR)
            Toast.makeText(this, "La pestaña actual no tiene un LPN.", Toast.LENGTH_SHORT).show()
            return
        }
        val maxWidth = minOf(resources.displayMetrics.widthPixels - dp(80), dp(480))
        // Siempre negro sobre blanco, con cualquier tema, para que el lector lo reconozca.
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(20), 0, dp(12))
            setBackgroundColor(Color.WHITE)
            addView(ImageView(this@MainActivity).apply {
                setImageBitmap(Code128.bitmap(lpn, maxWidth, dp(140)))
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = "Código de barras de $lpn"
            })
            addView(TextView(this@MainActivity).apply {
                text = lpn
                textSize = 18f
                gravity = Gravity.CENTER
                setTextColor(Color.BLACK)
                setTextIsSelectable(true)
                setPadding(0, dp(8), 0, 0)
            })
        }
        AlertDialog.Builder(this)
            .setView(card)
            .setPositiveButton("Cerrar", null)
            .show()
    }

    /** Muestra el Nro Pallet, el Destino y la Ubic Actual del LPN de la pestaña actual. */


    private fun showLpnInfo() {
        val lpn = current?.cartonNumber
        if (lpn == null) {
            sounds.play(AppSounds.Sound.ERROR)
            Toast.makeText(this, "La pestaña actual no tiene un LPN.", Toast.LENGTH_SHORT).show()
            return
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(12))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }

        fun renderInfo(info: OracleWmsView.LpnInfo) {
            fun field(value: String, loading: Boolean): String =
                if (loading) "Cargando..." else value.ifBlank { "—" }

            val mainError = info.mainError
            val pallet = if (mainError.isNotBlank()) "No disponible" else field(info.pallet, info.mainLoading)
            val destination = if (mainError.isNotBlank()) "No disponible" else field(info.destination, info.mainLoading)
            val currentLocation = if (mainError.isNotBlank()) "No disponible" else field(info.currentLocation, info.mainLoading)
            val drop = when {
                info.dropLoading -> "Cargando..."
                info.dropError.isNotBlank() -> "No disponible (${info.dropError})"
                else -> info.drop.ifBlank { "—" }
            }

            content.removeAllViews()
            content.addView(TextView(this).apply {
                text = "Datos consultados en Oracle WMS"
                textSize = 13f
                setTextColor(themeMutedColor)
                setPadding(dp(2), dp(4), dp(2), dp(14))
            })

            fun addField(label: String, value: String, emphasize: Boolean = false) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(11), dp(10), dp(11))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(themeSurfaceColor)
                        cornerRadius = dp(10).toFloat()
                        setStroke(dp(1), themeBorderColor)
                    }
                }
                card.addView(TextView(this).apply {
                    text = label.uppercase()
                    textSize = 11f
                    setTextColor(themeMutedColor)
                })
                val valueRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                }
                val valueView = TextView(this).apply {
                    text = value
                    textSize = if (emphasize) 19f else 16f
                    setTextColor(themeTextColor)
                    typeface = if (emphasize) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                    setTextIsSelectable(true)
                    setPadding(0, dp(4), dp(8), 0)
                }
                valueRow.addView(valueView, LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                ))
                valueRow.addView(ImageButton(this).apply {
                    setImageDrawable(object : android.graphics.drawable.Drawable() {
                        private val paint = android.graphics.Paint(
                            android.graphics.Paint.ANTI_ALIAS_FLAG
                        ).apply {
                            color = themeIconColor
                            style = android.graphics.Paint.Style.STROKE
                            strokeWidth = 2.1f
                            strokeCap = android.graphics.Paint.Cap.ROUND
                            strokeJoin = android.graphics.Paint.Join.ROUND
                        }

                        override fun draw(canvas: android.graphics.Canvas) {
                            val bounds = bounds
                            val save = canvas.save()
                            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
                            canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
                            canvas.drawRoundRect(3.5f, 7f, 17f, 22f, 1.7f, 1.7f, paint)
                            canvas.drawRoundRect(7.5f, 2f, 21f, 17f, 1.7f, 1.7f, paint)
                            canvas.restoreToCount(save)
                        }

                        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
                        override fun setColorFilter(filter: android.graphics.ColorFilter?) {
                            paint.colorFilter = filter
                        }
                        @Deprecated("Deprecated in Java")
                        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
                    })
                    setBackgroundColor(Color.TRANSPARENT)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(dp(9), dp(9), dp(9), dp(9))
                    contentDescription = "Copiar $label"
                    isFocusable = true
                    setOnClickListener {
                        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, value))
                        Toast.makeText(this@MainActivity, "$label copiado.", Toast.LENGTH_SHORT).show()
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                })
                card.addView(valueRow)
                content.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(9) })
            }

            addField("LPN", info.lpn, emphasize = true)
            addField("Nro. pallet", pallet)
            addField("Destino", destination)
            addField("Ubicación actual", currentLocation)
            addField("Caída", drop)

            if (mainError.isNotBlank() || info.dropError.isNotBlank()) {
                content.addView(TextView(this).apply {
                    text = listOf(mainError, info.dropError).filter { it.isNotBlank() }.joinToString("\n")
                    textSize = 12f
                    setTextColor(themed(Color.rgb(180, 55, 55), Color.rgb(255, 140, 140)))
                    setPadding(dp(2), dp(2), dp(2), dp(6))
                    setTextIsSelectable(true)
                })
            }
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Información del LPN")
            .setView(scroll)
            .setPositiveButton("Cerrar", null)
            .setNeutralButton("↻ Actualizar", null)
            .show()

        dialog.window?.setLayout(
            minOf(resources.displayMetrics.widthPixels - dp(32), dp(480)),
            android.view.WindowManager.LayoutParams.WRAP_CONTENT
        )

        fun consultar(forzar: Boolean = false) {
            val cached = lpnInfoCache[lpn]
            if (!forzar && cached != null) {
                renderInfo(cached)
                if (!cached.mainLoading && !cached.dropLoading) return
            } else {
                content.removeAllViews()
                content.addView(TextView(this).apply {
                    text = "Consultando $lpn en Oracle..."
                    textSize = 15f
                    setTextColor(themeMutedColor)
                    setPadding(dp(2), dp(20), dp(2), dp(20))
                })
            }

            // Se suscribe a la precarga existente; Actualizar solicita una consulta nueva.
            oracle().requestLpnInfo(lpn, force = forzar) { info, error ->
                if (info == null) {
                    if (dialog.isShowing) {
                        sounds.play(AppSounds.Sound.ERROR)
                        content.removeAllViews()
                        content.addView(TextView(this).apply {
                            text = error ?: "No pude consultar el LPN."
                            textSize = 15f
                            setTextColor(themeTextColor)
                            setPadding(dp(2), dp(16), dp(2), dp(16))
                            setTextIsSelectable(true)
                        })
                    }
                    return@requestLpnInfo
                }
                lpnInfoCache[lpn] = info
                if (dialog.isShowing) renderInfo(info)
            }
        }

        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            consultar(forzar = true)
        }
        consultar()
    }


    private fun selectTable(index: Int) {
        if (index !in tables.indices || index == selectedIndex) return
        sounds.play(AppSounds.Sound.TAP)
        saveCurrentScrollPosition()
        codeCells.clear()
        updateCodeSelectionButtons()
        selectedIndex = index
        updateLpnInfoPriority()
        resetSearch()
        refreshTableColumnsState()
        refresh(centerFocusedColumns = true, restoreVerticalPosition = true)
    }

    private fun requestCloseTable(index: Int) {
        val table = tables.getOrNull(index) ?: return
        if (table.painted.isEmpty()) {
            closeTable(index)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Cerrar ${table.cartonNumber ?: "documento"}")
            .setMessage("Se perderán las ${table.painted.size} marcas de esta tabla.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Cerrar") { _, _ -> closeTable(index) }
            .show()
    }

    private fun closeTable(index: Int) {
        if (index !in tables.indices) return
        val closingSelected = index == selectedIndex
        if (closingSelected) saveCurrentScrollPosition()

        // Conservamos la caché del LPN aunque se cierre esta pestaña.
        // Si el usuario vuelve a abrir otro archivo con el mismo LPN,
        // reutilizamos los datos ya consultados en Oracle en lugar de repetir la consulta.

        val closedLpn = tables[index].cartonNumber
        tables.removeAt(index)
        // Las consultas que no han empezado se descartan; las que corren terminan y quedan en caché.
        if (tables.none { it.cartonNumber == closedLpn }) oracleView?.dropPendingLpnInfo(closedLpn)
        selectedIndex = when {
            tables.isEmpty() -> -1
            index < selectedIndex -> selectedIndex - 1
            closingSelected -> index.coerceAtMost(tables.lastIndex)
            else -> selectedIndex
        }
        updateLpnInfoPriority()
        if (closingSelected) {
            resetSearch()
            refreshTableColumnsState()
        }
        refresh(centerFocusedColumns = closingSelected, restoreVerticalPosition = closingSelected)
    }

    private fun sortedRowsFor(table: PdfTable): List<Int> {
        val column = table.sortedColumn
        val descending = table.sortDescending
        val dataVersion = table.dataVersion
        if (sortedRowsCacheTable === table &&
            sortedRowsCacheColumn == column &&
            sortedRowsCacheDescending == descending &&
            sortedRowsCacheDataVersion == dataVersion
        ) {
            return sortedRows
        }

        val result = if (column >= 0 && column < table.headers.size) {
            val direction = if (descending) -1 else 1
            val descriptionColumn = table.headers.indexOfFirst {
                it.equals("Descripcion", ignoreCase = true)
            }
            val descriptionSortValues = if (column == descriptionColumn) {
                table.rows.map { row -> normalize(row.getOrElse(column) { "" }.trim()) }
            } else null
            table.rows.indices.sortedWith { a, b ->
                val comparison = descriptionSortValues?.let { values ->
                    values[a].compareTo(values[b])
                } ?: compareCells(
                    table.rows[a].getOrElse(column) { "" },
                    table.rows[b].getOrElse(column) { "" },
                )
                direction * comparison
            }
        } else {
            table.rows.indices.toList()
        }

        sortedRowsCacheTable = table
        sortedRowsCacheColumn = column
        sortedRowsCacheDescending = descending
        sortedRowsCacheDataVersion = dataVersion
        return result
    }

    private fun renderTable() {
        if (!::tableContainer.isInitialized) return
        refreshShortagesButton()
        if (query != evaluatedQuery) {
            cancelPendingSearchUpdate()
            recalculateMatches()
        }
        refreshFilterIndicator()
        val table = current ?: run {
            tableContainer.removeAllViews()
            rowsPendingRender = intArrayOf()
            renderedRowsCount = 0
            renderedStartIndex = -1
            topRowsSpacer = null
            bottomRowsSpacer = null
            renderTableRef = null
            if (::matchCounter.isInitialized) matchCounter.text = "0/0"
            setTableStatus("Abre un archivo para empezar.")
            return
        }

        // Reutilizar la ordenación mientras no cambien tabla, columna, dirección o datos.
        sortedRows = sortedRowsFor(table)

        // Las coincidencias ya se generan en el orden de sortedRows. Solo hace falta
        // reordenarlas cuando cambia la ordenación de la tabla, no en cada render.
        if (matchOrderCacheTable !== table ||
            matchOrderCacheColumn != table.sortedColumn ||
            matchOrderCacheDescending != table.sortDescending ||
            matchOrderCacheDataVersion != table.dataVersion
        ) {
            val activeMatch = matches.getOrNull(matchIndex)
            val rowOrder = IntArray(table.rows.size) { Int.MAX_VALUE }
            sortedRows.forEachIndexed { position, row -> rowOrder[row] = position }
            matches = matches.sortedWith(
                compareBy<CellRef> { rowOrder.getOrElse(it.row) { Int.MAX_VALUE } }.thenBy { it.column },
            )
            val activeMatchIndex = activeMatch?.let { matches.indexOf(it) } ?: -1
            matchIndex = if (activeMatchIndex >= 0) activeMatchIndex
            else matchIndex.coerceIn(0, max(0, matches.lastIndex))
            matchOrderCacheTable = table
            matchOrderCacheColumn = table.sortedColumn
            matchOrderCacheDescending = table.sortDescending
            matchOrderCacheDataVersion = table.dataVersion
        }

        val columnWidths = tableColumnWidths(table)
        val firstFocusedColumn = focusedFirstColumn(table)
        val lastFocusedColumn = focusedLastColumn(table)
        val restrictColumns = isTablet && table.columnsFixed &&
                firstFocusedColumn >= 0 && lastFocusedColumn >= firstFocusedColumn
        if (restrictColumns && tableHorizontal.width > 0) {
            val focusedWidth = (firstFocusedColumn..lastFocusedColumn).sumOf { columnWidths[it] }
            val availableDp = (tableHorizontal.width - dp(12)) /
                    resources.displayMetrics.density / zoom
            val extraWidth = (availableDp.toInt() - focusedWidth -
                    (lastFocusedColumn - firstFocusedColumn + 1)).coerceAtLeast(0)
            if (focusedWidth > 0 && extraWidth > 0) {
                var distributed = 0
                for (column in firstFocusedColumn..lastFocusedColumn) {
                    val addition = if (column == lastFocusedColumn) extraWidth - distributed
                    else (extraWidth.toLong() * columnWidths[column] / focusedWidth).toInt()
                    columnWidths[column] += addition
                    distributed += addition
                }
            }
        }

        tableContainer.removeAllViews()
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        table.headers.forEachIndexed { column, header ->
            val suffix = if (column == sortedColumn) {
                if (sortDescending) " ▼" else " ▲"
            } else ""
            val cell = cellView(
                displayHeader(table, header) + suffix,
                appTheme.headerBackground, themeHeaderBorderColor, true, column, columnWidths,
            )
            if (restrictColumns && column !in firstFocusedColumn..lastFocusedColumn) {
                cell.visibility = View.GONE
            }
            cell.setOnClickListener {
                if (sortedColumn == column) sortDescending = !sortDescending
                else {
                    sortedColumn = column
                    sortDescending = false
                }
                renderTable()
                revealCurrentMatch()
            }
            headerRow.addView(cell)
        }
        tableContainer.addView(headerRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        topRowsSpacer = View(this)
        bottomRowsSpacer = View(this)
        tableContainer.addView(topRowsSpacer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0,
        ))
        tableContainer.addView(bottomRowsSpacer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0,
        ))

        rowsPendingRender = visibleRows().toIntArray()
        renderedRowsCount = 0
        renderedStartIndex = 0
        renderColumnWidths = columnWidths
        renderSearchTerms = words(query)
        renderMatchingCells = matches.toHashSet()
        renderRestrictColumns = restrictColumns
        renderFirstFocusedColumn = firstFocusedColumn
        renderLastFocusedColumn = lastFocusedColumn
        renderTableRef = table
        appendNextRows()
        refreshMatchCounter()
        refreshBoxColorFilterButtons()
        setTableStatus("Total de filas: ${table.rows.size}" +
                (table.parseWarning?.let { " - $it" } ?: ""))
    }

    /**
     * Mantiene una ventana acotada de filas en memoria. Los espaciadores conservan
     * la altura y la posición lógica de toda la tabla sin crear una View por fila.
     */
    private fun rowHeightPx(): Int = dp(maxOf(44, (56f * zoom).roundToInt()))

    private fun headerHeightPx(): Int = dp(maxOf(44, (52f * zoom).roundToInt()))

    private fun rowTopPx(visibleIndex: Int): Int =
        tableContainer.paddingTop + headerHeightPx() + visibleIndex.coerceAtLeast(0) * rowHeightPx()

    private fun renderedRowAt(visibleIndex: Int): ViewGroup? {
        if (visibleIndex !in renderedStartIndex until (renderedStartIndex + renderedRowsCount)) return null
        return tableContainer.getChildAt(2 + visibleIndex - renderedStartIndex) as? ViewGroup
    }

    private fun appendNextRows(untilIndex: Int = Int.MAX_VALUE) {
        if (untilIndex != Int.MAX_VALUE && untilIndex >= 0) {
            renderRowsWindow(untilIndex)
        } else {
            renderRowsWindow()
        }
    }

    private fun renderRowsWindow(preferredIndex: Int? = null) {
        val table = renderTableRef ?: return
        if (current !== table || topRowsSpacer == null || bottomRowsSpacer == null) return
        val count = rowsPendingRender.size
        val rowHeight = rowHeightPx().coerceAtLeast(1)
        val contentTop = tableHorizontal.top + tableContainer.top + tableContainer.paddingTop + headerHeightPx()
        val anchorIndex = preferredIndex ?: (
                (tableScroll.scrollY - contentTop).coerceAtLeast(0) / rowHeight
                )
        if (preferredIndex == null && renderedStartIndex >= 0 &&
            anchorIndex >= renderedStartIndex + 12 &&
            anchorIndex < renderedStartIndex + renderedRowsCount - 12
        ) return
        val visibleStart = (anchorIndex - 12).coerceAtLeast(0)
        val start = minOf(visibleStart, (count - ROWS_PER_RENDER_BATCH).coerceAtLeast(0))
        val end = minOf(count, start + ROWS_PER_RENDER_BATCH)
        if (start == renderedStartIndex && end - start == renderedRowsCount) return

        val topParams = topRowsSpacer?.layoutParams as? LinearLayout.LayoutParams
            ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        topParams.height = start * rowHeight
        topRowsSpacer?.layoutParams = topParams

        val bottomParams = bottomRowsSpacer?.layoutParams as? LinearLayout.LayoutParams
            ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        bottomParams.height = (count - end) * rowHeight
        bottomRowsSpacer?.layoutParams = bottomParams

        // Conservar las filas que siguen dentro de la ventana y crear solo las nuevas.
        val oldStart = renderedStartIndex
        val oldEnd = oldStart + renderedRowsCount
        val overlapStart = maxOf(start, oldStart)
        val overlapEnd = minOf(end, oldEnd)
        val hasOverlap = renderedRowsCount > 0 && overlapStart < overlapEnd

        val selectedSumCells = sumCellsByColumn.values
            .asSequence()
            .flatMap { it.asSequence() }
            .toHashSet()
        val selectedCodeCells = codeCells.toHashSet()

        if (hasOverlap) {
            val removedBefore = overlapStart - oldStart
            if (removedBefore > 0) tableContainer.removeViews(2, removedBefore)

            val overlapCount = overlapEnd - overlapStart
            val removedAfter = oldEnd - overlapEnd
            if (removedAfter > 0) {
                tableContainer.removeViews(2 + overlapCount, removedAfter)
            }

            val prefixCount = overlapStart - start
            for (visibleRow in (overlapStart - 1) downTo start) {
                val rowIndex = rowsPendingRender[visibleRow]
                tableContainer.addView(
                    createRenderedRow(table, rowIndex, visibleRow, rowHeight, selectedSumCells, selectedCodeCells),
                    2,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, rowHeight),
                )
            }

            for (visibleRow in overlapEnd until end) {
                val rowIndex = rowsPendingRender[visibleRow]
                tableContainer.addView(
                    createRenderedRow(table, rowIndex, visibleRow, rowHeight, selectedSumCells, selectedCodeCells),
                    tableContainer.childCount - 1,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, rowHeight),
                )
            }

            // Las filas retenidas pueden cambiar de paridad al desplazarse una cantidad impar.
            if ((overlapStart - oldStart) % 2 != 0) {
                for (offset in 0 until overlapCount) {
                    val visibleRow = start + prefixCount + offset
                    val row = tableContainer.getChildAt(2 + prefixCount + offset) as? ViewGroup
                        ?: continue
                    for (column in 0 until row.childCount) {
                        val ref = CellRef(rowsPendingRender[visibleRow], column)
                        val isSelected = ref in selectedSumCells || ref in selectedCodeCells
                        val fill = when {
                            isSelected -> themed(Color.rgb(189, 221, 255), Color.rgb(44, 80, 115))
                            ref in table.painted -> themed(PAINTED_BG, Color.rgb(113, 69, 33))
                            visibleRow % 2 == 1 -> themed(ALTERNATE_BG, Color.rgb(42, 51, 63))
                            else -> themeSurfaceColor
                        }
                        row.getChildAt(column).background = background(fill, themeBorderColor, 0)
                    }
                }
            }
        } else {
            if (tableContainer.childCount > 3) {
                tableContainer.removeViews(2, tableContainer.childCount - 3)
            }
            for (visibleRow in start until end) {
                val rowIndex = rowsPendingRender[visibleRow]
                tableContainer.addView(
                    createRenderedRow(table, rowIndex, visibleRow, rowHeight, selectedSumCells, selectedCodeCells),
                    tableContainer.childCount - 1,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, rowHeight),
                )
            }
        }

        renderedStartIndex = start
        renderedRowsCount = end - start
    }

    private fun createRenderedRow(
        table: PdfTable,
        rowIndex: Int,
        visibleRow: Int,
        rowHeight: Int,
        selectedSumCells: Set<CellRef>,
        selectedCodeCells: Set<CellRef>,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        table.rows[rowIndex].forEachIndexed { column, value ->
            val ref = CellRef(rowIndex, column)
            val isPainted = ref in table.painted
            val isSelected = ref in selectedSumCells || ref in selectedCodeCells
            val fill = when {
                isSelected -> themed(Color.rgb(189, 221, 255), Color.rgb(44, 80, 115))
                isPainted -> themed(PAINTED_BG, Color.rgb(113, 69, 33))
                visibleRow % 2 == 1 -> themed(ALTERNATE_BG, Color.rgb(42, 51, 63))
                else -> themeSurfaceColor
            }
            val view = cellView(
                value, fill, themeBorderColor, false, column, renderColumnWidths, isPainted,
                if (ref in renderMatchingCells) renderSearchTerms else emptyList(),
                ref == matches.getOrNull(matchIndex),
            )
            if (renderRestrictColumns && column !in renderFirstFocusedColumn..renderLastFocusedColumn) {
                view.visibility = View.GONE
            }
            val headerName = table.headers.getOrNull(column).orEmpty()
            val isBoxColumn = headerName.equals("Nro Cajas", ignoreCase = true)
            val isPriceColumn = headerName == LpnValuator.PRICES_HEADER
            val isSumColumn = isBoxColumn || isPriceColumn
            val isShortagesColumn = headerName == "Faltantes"
            val isCodeLikeColumn = headerName.equals("Codigo", true) ||
                headerName.equals("Estilo", true) || headerName.equals("Codigo Alternativo", true)
            view.setOnClickListener {
                if (copySelectionMode) addCopySelection(ref)
                else if (isSumColumn && headerName in activeSumColumns) toggleSumCell(ref)
                else if (isShortagesColumn) editShortage(ref)
                else if (isCodeLikeColumn) showCellBarcode(headerName, value)
                else confirmCell(ref)
            }
            if (isSumColumn) {
                view.setOnLongClickListener {
                    if (headerName in activeSumColumns) toggleSumCell(ref)
                    else startSumSelection(ref)
                    true
                }
            }
            row.addView(view)
        }
        return row
    }

    private fun ensureRowRendered(visibleIndex: Int) {
        if (visibleIndex !in rowsPendingRender.indices) return
        if (renderedRowAt(visibleIndex) != null) return
        val target = (rowTopPx(visibleIndex) - tableScroll.height / 2).coerceAtLeast(0)
        tableScroll.scrollTo(0, target)
        renderRowsWindow(visibleIndex)
    }

    private fun cellView(
        value: String,
        fill: Int,
        stroke: Int,
        header: Boolean,
        column: Int,
        columnWidths: IntArray,
        isPainted: Boolean = false,
        searchTerms: List<String> = emptyList(),
        activeSearch: Boolean = false,
    ): TextView =
        TextView(this).apply {
            text = if (header) value else styledCellText(value, isPainted, searchTerms, activeSearch)
            textSize = (if (header) 12f else 13f) * zoom
            setTextColor(
                when {
                    header -> Color.WHITE
                    current?.headers?.getOrNull(column) == "Nro Cajas" -> cartonBoxesTextColor(value)
                    else -> themeTextColor
                },
            )
            if (header) setTypeface(typeface, Typeface.BOLD)
            val columnName = current?.headers?.getOrNull(column)
            gravity = if (isTablet || header || columnName == "Faltantes" || columnName == "Nro Cajas" || columnName == "Nro Paquetes" ||
                columnName == "Nro Unids" || columnName == LpnValuator.PRICES_HEADER) Gravity.CENTER else Gravity.CENTER_VERTICAL
            includeFontPadding = isPainted
            maxLines = if (header || columnName == "Descripcion") 2 else 1
            val horizontalPadding = (6 * zoom).roundToInt()
            val verticalPadding = (4 * zoom).roundToInt()
            setPadding(dp(horizontalPadding), dp(verticalPadding), dp(horizontalPadding), dp(verticalPadding))
            val height = maxOf(44, (if (header) 52 else 56).let { (it * zoom).roundToInt() })
            background = background(fill, stroke, 0)
            layoutParams = LinearLayout.LayoutParams(
                dp((columnWidths[column] * zoom).roundToInt()),
                dp(height),
            )
        }

    private fun tableColumnWidths(table: PdfTable): IntArray {
        val widths = measuredColumnWidths(table)
        val lpn = table.cartonNumber ?: return widths
        val focusedColumn = focusedFirstColumn(table)
        for (other in tables) {
            if (other === table || !lpn.equals(other.cartonNumber, ignoreCase = true)) continue
            val otherWidths = measuredColumnWidths(other)
            val otherFocusedColumn = focusedFirstColumn(other)
            for (column in widths.indices) {
                val otherColumn = if (column == focusedColumn) otherFocusedColumn
                else other.headers.indexOf(table.headers[column])
                if (otherColumn >= 0) widths[column] = max(widths[column], otherWidths[otherColumn])
            }
        }
        return widths
    }

    private fun displayHeader(table: PdfTable, header: String): String {
        val total = table.cartonBoxes
        if (header == LpnValuator.PRICES_HEADER) {
            return table.pricesTotal?.let { "$header ($it)" } ?: header
        }
        if (header != "Nro Cajas" || total == null) return header
        val formatted = total.toBigDecimalOrNull()?.setScale(3, RoundingMode.HALF_UP)
            ?.toPlainString() ?: total
        return "NC: $formatted"
    }

    private fun measuredColumnWidths(table: PdfTable): IntArray {
        val widths = table.headers.map { header ->
            when (header) {
                "Codigo" -> 86
                "Codigo Alternativo" -> 100
                "Estilo" -> FOCUSED_FIRST_COLUMN_MIN_WIDTH_DP
                "Descripcion" -> 195
                "Nro Cajas" -> 110
                "Faltantes" -> 86
                "Nro Paquetes" -> 88
                "Nro Unids" -> 74
                LpnValuator.PRICES_HEADER -> 110
                else -> 86
            }
        }.toIntArray()
        val density = resources.displayMetrics.density
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics,
            )
        }
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics,
            )
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        for (column in widths.indices) {
            val sortedSuffix = if (column == table.sortedColumn) " ▲" else ""
            var requiredPixels = headerPaint.measureText(displayHeader(table, table.headers[column]) + sortedSuffix)
            // Medir una muestra acotada evita recorrer millones de textos en cada render.
            val sampleCount = minOf(table.rows.size, 300)
            for (rowIndex in 0 until sampleCount) {
                val value = table.rows[rowIndex].getOrElse(column) { "" }
                val textWidth = if (table.headers[column] == "Descripcion") {
                    minimumTwoLineWidth(value, bodyPaint)
                } else {
                    bodyPaint.measureText(value)
                }
                requiredPixels = max(requiredPixels, textWidth)
            }
            if (table.painted.any { it.column == column }) {
                requiredPixels += bodyPaint.measureText("✓ ")
            }
            val requiredDp = kotlin.math.ceil(requiredPixels / density).toInt() + 16
            widths[column] = max(widths[column], requiredDp)
        }
        return widths
    }

    private fun minimumTwoLineWidth(value: String, paint: Paint): Float {
        val words = value.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        if (words.isEmpty()) return 0f
        var best = paint.measureText(value)
        for (split in 1 until words.size) {
            val firstLine = words.take(split).joinToString(" ")
            val secondLine = words.drop(split).joinToString(" ")
            best = minOf(
                best,
                max(paint.measureText(firstLine), paint.measureText(secondLine)),
            )
        }
        return best
    }

    private fun cartonBoxesTextColor(value: String): Int {
        return when (cartonBoxesBand(value)) {
            CartonBoxBand.GREEN -> themed(cartonBoxesBandColor(CartonBoxBand.GREEN), Color.rgb(112, 220, 187))
            CartonBoxBand.YELLOW -> themed(cartonBoxesBandColor(CartonBoxBand.YELLOW), Color.rgb(255, 211, 96))
            CartonBoxBand.RED -> themed(cartonBoxesBandColor(CartonBoxBand.RED), Color.rgb(255, 137, 137))
            null -> themeTextColor
        }
    }

    private fun cartonBoxesBandColor(band: CartonBoxBand): Int =
        when (band) {
            CartonBoxBand.GREEN -> Color.rgb(0, 121, 107)
            CartonBoxBand.YELLOW -> Color.rgb(183, 134, 0)
            CartonBoxBand.RED -> Color.rgb(198, 40, 40)
        }

    /**
     * Actualiza únicamente la celda afectada por la selección de suma.
     * Evita reconstruir hasta 120 filas cada vez que el usuario toca una celda.
     */
    private fun refreshCodeCellAppearance(ref: CellRef) {
        val visibleIndex = rowsPendingRender.indexOf(ref.row)
        if (visibleIndex < 0) return
        val row = renderedRowAt(visibleIndex) ?: return
        val cell = row.getChildAt(ref.column) ?: return
        val table = current ?: return
        val fill = when {
            ref in codeCells || sumCellsByColumn.values.any { ref in it } -> themed(Color.rgb(189, 221, 255), Color.rgb(44, 80, 115))
            ref in table.painted -> themed(PAINTED_BG, Color.rgb(113, 69, 33))
            visibleIndex % 2 == 1 -> themed(Color.rgb(247, 249, 252), Color.rgb(42, 51, 63))
            else -> themeSurfaceColor
        }
        cell.background = background(fill, themeBorderColor, 0)
    }

    private fun refreshSumCellAppearance(ref: CellRef) {
        val visibleIndex = rowsPendingRender.indexOf(ref.row)
        if (visibleIndex < 0) return
        val row = renderedRowAt(visibleIndex) ?: return
        val cell = row.getChildAt(ref.column) ?: return
        val table = current ?: return
        val isSelected = sumCellsByColumn.values.any { ref in it }
        val isPainted = ref in table.painted
        val fill = when {
            isSelected -> themed(Color.rgb(189, 221, 255), Color.rgb(44, 80, 115))
            isPainted -> themed(PAINTED_BG, Color.rgb(113, 69, 33))
            visibleIndex % 2 == 1 -> themed(Color.rgb(247, 249, 252), Color.rgb(42, 51, 63))
            else -> themeSurfaceColor
        }
        cell.background = background(fill, themeBorderColor, 0)
    }

    private fun parseSumValue(value: String, columnName: String): BigDecimal? =
        if (columnName == LpnValuator.PRICES_HEADER) LpnValuator.parseCost(value) else BoxQuantity.parse(value)

    private fun startSumSelection(ref: CellRef) {
        clearCodeSelection()
        val table = current ?: return
        val columnName = table.headers.getOrNull(ref.column) ?: return
        val value = table.rows.getOrNull(ref.row)?.getOrNull(ref.column) ?: return
        if (parseSumValue(value, columnName) == null) {
            sounds.play(AppSounds.Sound.ERROR)
            Toast.makeText(this, "No se puede sumar el valor: $value", Toast.LENGTH_SHORT).show()
            return
        }
        // Una sola suma múltiple activa: Precios o Nro Cajas (NC).
        val previousCells = sumCellsByColumn.values.flatMap { it.toList() }
        sumCellsByColumn.clear()
        activeSumColumns.clear()
        previousCells.distinct().forEach(::refreshSumCellAppearance)
        val cells = sumCellsByColumn.getOrPut(columnName) { mutableSetOf() }
        cells.add(ref)
        activeSumColumns.add(columnName)
        sounds.play(AppSounds.Sound.SUM)
        updateSumButtons()
        refreshSumCellAppearance(ref)
        Toast.makeText(this, "Mantén presionadas otras celdas de $columnName y pulsa + para ver la suma.", Toast.LENGTH_SHORT).show()
    }

    private fun toggleSumCell(ref: CellRef) {
        val columnName = current?.headers?.getOrNull(ref.column) ?: return
        val cells = sumCellsByColumn.getOrPut(columnName) { mutableSetOf() }
        val value = current?.rows?.getOrNull(ref.row)?.getOrNull(ref.column) ?: return
        if (ref in cells) {
            cells.remove(ref)
            sounds.play(AppSounds.Sound.OFF)
        } else if (parseSumValue(value, columnName) != null) {
            cells.add(ref)
            sounds.play(AppSounds.Sound.SUM)
        } else {
            sounds.play(AppSounds.Sound.ERROR)
            Toast.makeText(this, "No se puede sumar el valor: $value", Toast.LENGTH_SHORT).show()
            return
        }
        refreshSumCellAppearance(ref)
    }

    private fun handleSumButton() {
        val table = current ?: return
        val columns = activeSumColumns.filter { !sumCellsByColumn[it].isNullOrEmpty() }
        if (columns.isEmpty()) {
            sounds.play(AppSounds.Sound.ERROR)
            Toast.makeText(this, "Selecciona al menos una celda.", Toast.LENGTH_SHORT).show()
            return
        }

        val results = mutableListOf<String>()
        for (columnName in columns) {
            val cells = sumCellsByColumn[columnName].orEmpty()
            var total = BigDecimal.ZERO
            for (ref in cells) {
                val value = table.rows.getOrNull(ref.row)?.getOrNull(ref.column)
                val number = value?.let { parseSumValue(it, columnName) }
                if (number == null) {
                    Toast.makeText(this, "No se puede sumar una celda seleccionada.", Toast.LENGTH_SHORT).show()
                    return
                }
                total = total.add(number)
            }
            val totalText = if (columnName == LpnValuator.PRICES_HEADER) LpnValuator.formatSoles(total)
                else total.stripTrailingZeros().toPlainString()
            results += "$totalText · ${cells.size} celdas seleccionadas"
        }

        showStyledSumDialog(
            title = if (columns.singleOrNull() == LpnValuator.PRICES_HEADER) "Suma de Precios" else "Suma de NC",
            rows = results,
            onFinish = { clearSumSelection() },
        )
    }
    private fun showSumResult(columnName: String) {
        val table = current ?: return
        val cells = sumCellsByColumn[columnName].orEmpty()
        if (cells.isEmpty()) return
        var total = BigDecimal.ZERO
        for (ref in cells) {
            val value = table.rows.getOrNull(ref.row)?.getOrNull(ref.column)
            val number = value?.let { parseSumValue(it, columnName) }
            if (number == null) {
                Toast.makeText(this, "No se puede sumar una celda seleccionada.", Toast.LENGTH_SHORT).show()
                return
            }
            total = total.add(number)
        }
        val totalText = if (columnName == LpnValuator.PRICES_HEADER) LpnValuator.formatSoles(total)
            else total.stripTrailingZeros().toPlainString()
        showStyledSumDialog(
            title = if (columnName == LpnValuator.PRICES_HEADER) "Suma de Precios" else "Suma de NC",
            rows = listOf("$totalText · ${cells.size} celdas seleccionadas"),
            onFinish = { clearSumSelection(columnName) },
        )
    }

    private fun showStyledSumDialog(title: String, rows: List<String>, onFinish: () -> Unit) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(8))
            setBackgroundColor(themeSurfaceColor)
        }
        content.addView(TextView(this).apply {
            text = "RESULTADO"
            textSize = 11f
            letterSpacing = 0.08f
            setTextColor(themeMutedColor)
            setPadding(0, dp(4), 0, dp(8))
        })
        rows.forEach { line ->
            val parts = line.split(" · ", limit = 2)
            content.addView(TextView(this).apply {
                text = parts.first()
                textSize = 28f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(themeTextColor)
                setPadding(0, dp(2), 0, dp(2))
            })
            if (parts.size > 1) content.addView(TextView(this).apply {
                text = parts[1]
                textSize = 13f
                setTextColor(themeMutedColor)
                setPadding(0, 0, 0, dp(10))
            })
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(content)
            .setNegativeButton("Seguir seleccionando", null)
            .setPositiveButton("Terminar") { _, _ -> onFinish() }
            .show()
    }

    private fun clearSumSelection(columnName: String? = null, render: Boolean = true) {
        val previouslySelected = if (columnName == null) sumCellsByColumn.values.flatMap { it.toList() }
            else sumCellsByColumn[columnName]?.toList().orEmpty()
        if (columnName == null) {
            sumCellsByColumn.clear()
            activeSumColumns.clear()
        } else {
            sumCellsByColumn.remove(columnName)
            activeSumColumns.remove(columnName)
        }
        updateSumButtons()
        if (render) previouslySelected.distinct().forEach(::refreshSumCellAppearance)
    }

    private fun updateSumButtons() {
        val visible = sumCellsByColumn.values.any { it.isNotEmpty() } || activeSumColumns.isNotEmpty()
        if (::sumButton.isInitialized) sumButton.visibility = if (visible) View.VISIBLE else View.GONE
        if (::cancelSumButton.isInitialized) cancelSumButton.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun styledCellText(
        value: String,
        isPainted: Boolean,
        searchTerms: List<String>,
        activeSearch: Boolean,
    ): CharSequence {
        val marker = if (isPainted) "✓ " else ""
        val result = SpannableString(marker + value.ifBlank { " " })
        if (isPainted) {
            result.setSpan(
                ForegroundColorSpan(themed(Color.rgb(0, 121, 107), Color.rgb(144, 239, 209))),
                0,
                1,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            result.setSpan(StyleSpan(Typeface.BOLD), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (searchTerms.isEmpty() || value.isEmpty()) return result

        val normalized = StringBuilder()
        val originalStarts = mutableListOf<Int>()
        val originalEnds = mutableListOf<Int>()
        var originalIndex = 0
        while (originalIndex < value.length) {
            val codePoint = value.codePointAt(originalIndex)
            val originalEnd = originalIndex + Character.charCount(codePoint)
            val normalizedCodePoint = normalize(String(Character.toChars(codePoint)))
            for (character in normalizedCodePoint) {
                normalized.append(character)
                originalStarts += originalIndex
                originalEnds += originalEnd
            }
            originalIndex = originalEnd
        }

        val normalizedValue = normalized.toString()
        for (term in searchTerms.distinct()) {
            var start = normalizedValue.indexOf(term)
            while (start >= 0) {
                val endIndex = start + term.length - 1
                if (endIndex < originalEnds.size) {
                    val spanStart = marker.length + originalStarts[start]
                    val spanEnd = marker.length + originalEnds[endIndex]
                    result.setSpan(
                        BackgroundColorSpan(
                            if (activeSearch) Color.rgb(255, 235, 59) else Color.rgb(135, 206, 250),
                        ),
                        spanStart,
                        spanEnd,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    if (activeSearch || darkTheme) {
                        result.setSpan(
                            ForegroundColorSpan(Color.rgb(24, 54, 84)),
                            spanStart,
                            spanEnd,
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                        result.setSpan(
                            StyleSpan(Typeface.BOLD),
                            spanStart,
                            spanEnd,
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                    }
                }
                start = normalizedValue.indexOf(term, start + term.length)
            }
        }
        return result
    }

    private fun editShortage(ref: CellRef) {
        val table = current ?: return
        val boxColumn = table.headers.indexOf("Nro Cajas")
        val limit = table.rows[ref.row].getOrNull(boxColumn)?.let(BoxQuantity::parse)
        if (limit == null) {
            Toast.makeText(this, "No se puede determinar el número de cajas de esta fila.", Toast.LENGTH_LONG).show()
            return
        }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(table.rows[ref.row][ref.column])
            setSelection(text.length)
            hint = "Deja vacío para borrar"
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Faltantes")
            .setMessage("Ingresa un número entre 0 y ${limit.stripTrailingZeros().toPlainString()}.")
            .setView(input)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Guardar", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text.toString().trim()
                val number = if (value.isEmpty()) null else value.replace(',', '.').toBigDecimalOrNull()
                when {
                    value.isNotEmpty() && (number == null || number.signum() < 0) ->
                        input.error = "Ingresa un número válido, igual o mayor que 0."
                    number != null && number > limit ->
                        input.error = "No puede ser mayor que Nro Cajas."
                    else -> {
                        table.setCell(ref.row, ref.column, value)
                        dialog.dismiss()
                        if (current === table) {
                            recalculateMatches()
                            renderTable()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun confirmCell(ref: CellRef) {
        val table = current ?: return
        val cellText = table.rows[ref.row][ref.column]
        val value = cellText.ifBlank { "(vacía)" }
        val builder = AlertDialog.Builder(this)
            .setTitle(table.headers[ref.column])
        if (ref in table.painted) {
            builder
                .setMessage(value)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Quitar marca") { _, _ ->
                    sounds.play(AppSounds.Sound.OFF)
                    table.painted.remove(ref)
                    val remaining = table.history.map { it - ref }.filter { it.isNotEmpty() }
                    table.history.clear()
                    remaining.forEach(table.history::addLast)
                    renderTable()
                }
        } else {
            builder
                .setMessage("$value\n\n¿Quieres dejar esta celda marcada?")
                .setNegativeButton("No", null)
                .setPositiveButton("Mantener marcada") { _, _ ->
                    sounds.play(AppSounds.Sound.MARK)
                    table.painted.add(ref)
                    table.history.addLast(setOf(ref))
                    renderTable()
                }
        }
        if (cellText.isNotBlank()) {
            builder.setNeutralButton("Copiar") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(table.headers[ref.column], cellText))
                Toast.makeText(this, "Texto copiado.", Toast.LENGTH_SHORT).show()
            }
        }
        builder.show().findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    private fun confirmMatches() {
        val table = current ?: return
        val newMarks = matches.toSet() - table.painted
        if (newMarks.isEmpty()) {
            sounds.play(AppSounds.Sound.ERROR)
            Toast.makeText(this, "No hay coincidencias nuevas para marcar.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Marcar resultados")
            .setMessage("¿Mantener marcadas ${newMarks.size} celdas encontradas?")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Marcar") { _, _ ->
                sounds.play(AppSounds.Sound.MARK)
                table.painted.addAll(newMarks)
                table.history.addLast(newMarks)
                renderTable()
            }
            .show()
    }

    private fun undo() {
        val table = current ?: return
        while (table.history.isNotEmpty()) {
            val last = table.history.removeLast()
            val changed = table.painted.removeAll(last)
            if (changed) {
                renderTable()
                return
            }
        }
        Toast.makeText(this, "No hay marcas recientes que deshacer.", Toast.LENGTH_SHORT).show()
    }

    // ------------------------------------------------------ Valorizado del LPN

    /** Costos unitarios ya consultados en Oracle (código -> unit_cost), válidos mientras la app siga abierta. */
    private val itemCostCache = HashMap<String, String>()

    private fun showLpnValuation() {
        val table = current ?: run {
            Toast.makeText(this, "Abre una tabla primero.", Toast.LENGTH_SHORT).show()
            return
        }
        if (table.headers.indexOf(LpnValuator.CODE_HEADER) < 0 ||
            table.headers.indexOf(LpnValuator.UNITS_HEADER) < 0
        ) {
            Toast.makeText(
                this, "Esta tabla no tiene las columnas Codigo y Nro Unids.", Toast.LENGTH_LONG,
            ).show()
            return
        }
        val codes = LpnValuator.uniqueCodes(table)
        if (codes.isEmpty()) {
            Toast.makeText(this, "La tabla no tiene códigos.", Toast.LENGTH_SHORT).show()
            return
        }
        val pending = codes.filter { it !in itemCostCache }
        if (pending.isEmpty()) {
            showValuationResult(table, truncated = false)
            return
        }
        val progress = AlertDialog.Builder(this)
            .setTitle("Valorizado del LPN")
            .setMessage("Consultando 0 de ${pending.size} códigos...")
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> oracleView?.cancelItemCostFetch() }
            .show()
        oracle().fetchItemCosts(
            pending,
            onProgress = { done, total ->
                progress.setMessage("Consultando $done de $total códigos...")
            },
            onDone = { result ->
                progress.dismiss()
                if (isFinishing) return@fetchItemCosts
                when (result) {
                    is OracleWmsView.ItemCostResult.Failure ->
                        AlertDialog.Builder(this)
                            .setTitle("No se pudo valorizar")
                            .setMessage(result.message)
                            .setPositiveButton("Cerrar", null)
                            .show()
                    is OracleWmsView.ItemCostResult.Success -> {
                        itemCostCache.putAll(result.costs)
                        itemCostFetchedAt = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(Date())
                        showValuationResult(table, result.truncated)
                    }
                }
            },
        )
    }

    private fun showValuationResult(table: PdfTable, truncated: Boolean) {
        val result = LpnValuator.compute(table, itemCostCache)
        // Columna «Precios»: costo × Nro Unids por fila; el encabezado lleva el total.
        table.setColumn(
            LpnValuator.PRICES_HEADER,
            result.rowSubtotals.map { it?.let(LpnValuator::formatSoles) ?: "" },
        )
        table.pricesTotal = LpnValuator.formatSoles(result.total) + if (result.isPartial) "*" else ""
        if (current === table) {
            recalculateMatches()
            renderTable()
        }
        fun preview(items: List<String>, max: Int = 8) =
            items.take(max).joinToString(", ") + if (items.size > max) " y ${items.size - max} más" else ""

        val details = StringBuilder()
        details.append("${result.uniqueCodes} códigos · ${result.totalRows} filas")
        details.append(" (${result.valuedRows} valorizadas)")
        itemCostFetchedAt?.let { details.append("\nÚltima consulta Oracle: ").append(it) }
        if (result.missingCodes.isNotEmpty()) {
            details.append("\n\nSin resultado en Oracle (${result.missingCodes.size}): ")
                .append(preview(result.missingCodes))
        }
        if (result.zeroCostCodes.isNotEmpty()) {
            details.append("\n\nCosto igual a cero (${result.zeroCostCodes.size}): ")
                .append(preview(result.zeroCostCodes))
        }
        if (result.invalidCostCodes.isNotEmpty()) {
            details.append("\n\nCosto inválido (${result.invalidCostCodes.size}): ")
                .append(preview(result.invalidCostCodes))
        }
        if (result.unreadableUnitRows.isNotEmpty()) {
            details.append("\n\nNro Unids ilegible en las filas: ")
                .append(preview(result.unreadableUnitRows.map { it.toString() }))
        }
        if (result.blankCodeRows.isNotEmpty()) {
            details.append("\n\nFilas sin código: ")
                .append(preview(result.blankCodeRows.map { it.toString() }))
        }
        if (truncated) {
            details.append("\n\nOracle llegó al máximo de filas en una consulta; ")
                .append("el resultado podría estar incompleto.")
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        content.addView(TextView(this).apply {
            text = if (result.isPartial) "Total parcial" else "Total"
            textSize = 12f
        })
        content.addView(TextView(this).apply {
            text = LpnValuator.formatSoles(result.total)
            textSize = 30f
            setTypeface(typeface, Typeface.BOLD)
        })
        content.addView(TextView(this).apply {
            text = details.toString()
            textSize = 13f
            setPadding(0, dp(12), 0, 0)
        })
        val tableControlButton = button("Control de tabla") {
            // La acción se conecta al diálogo después de mostrarlo.
        }.apply {
            setOnClickListener { }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44),
            ).apply { topMargin = dp(12) }
        }
        content.addView(tableControlButton)
        val scroll = ScrollView(this).apply { addView(content) }
        val lpn = table.cartonNumber ?: table.name
        AlertDialog.Builder(this)
            .setTitle("Valorizado · $lpn")
            .setView(scroll)
            .setPositiveButton("Cerrar", null)
            .setNeutralButton("Reconsultar costos") { _, _ ->
                LpnValuator.uniqueCodes(table).forEach { itemCostCache.remove(it) }
                showLpnValuation()
            }
            .show()
            .also { dialog ->
                tableControlButton.setOnClickListener {
                    dialog.dismiss()
                    showTableChecks()
                }
            }
    }

    /** Revisión rápida de duplicados y cantidades no interpretables de la tabla activa. */
    private fun showTableChecks() {
        val table = current ?: return
        val codeColumn = table.headers.indexOf(LpnValuator.CODE_HEADER)
        val unitsColumn = table.headers.indexOf(LpnValuator.UNITS_HEADER)
        val duplicates = if (codeColumn < 0) emptyMap() else table.rows.mapNotNull { row ->
            row.getOrNull(codeColumn)?.trim()?.takeIf(String::isNotEmpty)
        }.groupingBy { it }.eachCount().filterValues { it > 1 }
        val invalidUnits = if (unitsColumn < 0) emptyList() else table.rows.withIndex().filter { (_, row) ->
            val raw = row.getOrNull(unitsColumn).orEmpty()
            raw.isNotBlank() && LpnValuator.parseUnits(raw) == null
        }.map { it.index + 1 }
        val blankUnits = if (unitsColumn < 0) 0 else table.rows.count { it.getOrNull(unitsColumn).isNullOrBlank() }
        val missingCostCount = if (codeColumn < 0) 0 else table.rows.count { row ->
            val code = row.getOrNull(codeColumn)?.trim().orEmpty()
            code.isNotEmpty() && code !in itemCostCache
        }
        val zeroCostCount = if (codeColumn < 0) 0 else table.rows.count { row ->
            val code = row.getOrNull(codeColumn)?.trim().orEmpty()
            code.isNotEmpty() && itemCostCache[code]?.let(LpnValuator::parseCost)?.signum() == 0
        }
        val invalidCostCount = if (codeColumn < 0) 0 else table.rows.count { row ->
            val code = row.getOrNull(codeColumn)?.trim().orEmpty()
            val raw = itemCostCache[code]
            code.isNotEmpty() && raw != null && (LpnValuator.parseCost(raw) == null ||
                LpnValuator.parseCost(raw)?.signum() == -1)
        }
        val duplicateText = duplicates.entries.take(12).joinToString("\n") { (code, count) -> "$code ($count veces)" }
            .ifBlank { "No se encontraron códigos repetidos." }
        val message = buildString {
            append("Códigos repetidos: ${duplicates.size} códigos")
            if (duplicateText.isNotBlank() && duplicates.isNotEmpty()) append("\n").append(duplicateText)
            append("\n\nCantidades inválidas: ${invalidUnits.size}")
            if (invalidUnits.isNotEmpty()) append(" (filas ${invalidUnits.take(20).joinToString(", ")})")
            append("\nCantidades vacías: $blankUnits")
            append("\nArtículos sin costo consultado: $missingCostCount")
            append("\nArtículos con costo cero: $zeroCostCount")
            append("\nArtículos con costo inválido: $invalidCostCount")
            itemCostFetchedAt?.let { append("\n\nÚltima consulta Oracle: $it") }
                ?: append("\n\nAún no se ha registrado una consulta de costos en esta sesión.")
        }
        AlertDialog.Builder(this).setTitle("Control de tabla").setMessage(message)
            .setPositiveButton("Cerrar", null)
            .setNeutralButton("Actualizar costos") { _, _ ->
                LpnValuator.uniqueCodes(table).forEach { itemCostCache.remove(it) }
                showLpnValuation()
            }
            .show()
    }

    private fun chooseWhatToClear() {
        val table = current ?: return
        AlertDialog.Builder(this)
            .setTitle("¿Qué deseas borrar?")
            .setItems(arrayOf("Celdas marcadas", "Datos de Faltantes")) { _, choice ->
                when (choice) {
                    0 -> clearPainted(table)
                    1 -> clearShortages(table)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun clearPainted(table: PdfTable) {
        if (table.painted.isEmpty()) {
            Toast.makeText(this, "No hay celdas marcadas en esta tabla.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Borrar marcas")
            .setMessage("Se quitarán ${table.painted.size} marcas de esta tabla.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Borrar") { _, _ ->
                table.painted.clear()
                table.history.clear()
                if (current === table) renderTable()
            }
            .show()
    }

    private fun clearShortages(table: PdfTable) {
        val column = table.headers.indexOf("Faltantes")
        val rows = if (column < 0) emptyList() else table.rows.indices.filter {
            table.rows[it].getOrElse(column) { "" }.isNotBlank()
        }
        if (rows.isEmpty()) {
            Toast.makeText(this, "No hay datos de Faltantes en esta tabla.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Borrar Faltantes")
            .setMessage("Se borrarán los datos de Faltantes de ${rows.size} filas de esta tabla.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Borrar") { _, _ ->
                rows.forEach { table.setCell(it, column, "") }
                if (current === table) {
                    recalculateMatches()
                    renderTable()
                }
            }
            .show()
    }

    companion object {
        private const val REQUEST_OPEN = 10
        private const val REQUEST_BARCODE_IMAGE = 11
        private const val REQUEST_TEXT_CAMERA = 12
        private const val REQUEST_TEXT_IMAGE = 13
        private const val STATE_BARCODE_IMAGE_FORMAT = "barcode_image_format"
        private const val STATE_TEXT_PHOTO_NAME = "text_photo_name"
        private const val SEARCH_DEBOUNCE_MS = 180L
        private val BORDER = Color.rgb(222, 228, 235)
        private val ALTERNATE_BG = Color.rgb(247, 249, 252)
        private val PAINTED_BG = Color.rgb(255, 190, 110)
    }
}