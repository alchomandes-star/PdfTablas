package com.example.pdftablas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.util.Log
import android.view.MotionEvent
import android.view.View
import java.io.File
import java.io.IOException
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal class TextImageCrop private constructor(
    private val file: File,
    val preview: Bitmap,
    private val width: Int,
    private val height: Int,
    private val orientation: Matrix,
    private val orientedWidth: Float,
    private val orientedHeight: Float,
) {
    companion object {
        fun open(file: File): TextImageCrop {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Imagen no válida" }
            val exifOrientation = try {
                ExifInterface(file.path).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
                )
            } catch (error: IOException) {
                Log.w("TextScan", "No se pudo leer la orientación de la imagen.", error)
                ExifInterface.ORIENTATION_NORMAL
            }
            val matrix = Matrix().apply {
                when (exifOrientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                    ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
                }
            }
            val orientedBounds = RectF(0f, 0f, bounds.outWidth.toFloat(), bounds.outHeight.toFloat())
            matrix.mapRect(orientedBounds)
            matrix.postTranslate(-orientedBounds.left, -orientedBounds.top)
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, 2048)
            }
            val rawPreview = BitmapFactory.decodeFile(file.path, options)
                ?: throw IllegalArgumentException("Imagen no válida")
            val preview = Bitmap.createBitmap(
                rawPreview, 0, 0, rawPreview.width, rawPreview.height, matrix, true,
            )
            if (preview !== rawPreview) rawPreview.recycle()
            return TextImageCrop(
                file, preview, bounds.outWidth, bounds.outHeight, matrix,
                orientedBounds.width(), orientedBounds.height(),
            )
        }

        private fun sampleSize(width: Int, height: Int, limit: Int): Int {
            var sample = 1
            while (max(width, height) / sample > limit) sample *= 2
            return sample
        }
    }

    fun crop(selection: RectF): Bitmap {
        val selected = RectF(
            selection.left * orientedWidth, selection.top * orientedHeight,
            selection.right * orientedWidth, selection.bottom * orientedHeight,
        )
        val inverse = Matrix()
        check(orientation.invert(inverse))
        inverse.mapRect(selected)
        val region = Rect(
            floor(selected.left).toInt().coerceIn(0, width - 1),
            floor(selected.top).toInt().coerceIn(0, height - 1),
            ceil(selected.right).toInt().coerceIn(1, width),
            ceil(selected.bottom).toInt().coerceIn(1, height),
        )
        require(region.width() > 0 && region.height() > 0) { "Recorte vacío" }
        val decoder = BitmapRegionDecoder.newInstance(file.path, false)
            ?: throw IOException("No se pudo abrir la imagen para recortarla")
        val raw = try {
            decoder.decodeRegion(region, BitmapFactory.Options().apply {
                inSampleSize = sampleSize(region.width(), region.height(), 4096)
            }) ?: throw IOException("No se pudo recortar la imagen")
        } finally {
            decoder.recycle()
        }
        val result = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, orientation, true)
        if (result !== raw) raw.recycle()
        return result
    }
}

internal class TextCropView(context: Context, private val bitmap: Bitmap) : View(context) {
    private val imageBounds = RectF()
    private val selection = RectF(0f, 0f, 1f, 1f)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shadePaint = Paint().apply { color = 0x99000000.toInt() }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
    }
    private var startX = 0f
    private var startY = 0f

    fun selectedArea(): RectF = RectF(selection)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = min(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val imageWidth = bitmap.width * scale
        val imageHeight = bitmap.height * scale
        imageBounds.set(
            (width - imageWidth) / 2f, (height - imageHeight) / 2f,
            (width + imageWidth) / 2f, (height + imageHeight) / 2f,
        )
        canvas.drawBitmap(bitmap, null, imageBounds, bitmapPaint)
        val left = imageBounds.left + selection.left * imageWidth
        val top = imageBounds.top + selection.top * imageHeight
        val right = imageBounds.left + selection.right * imageWidth
        val bottom = imageBounds.top + selection.bottom * imageHeight
        canvas.drawRect(imageBounds.left, imageBounds.top, imageBounds.right, top, shadePaint)
        canvas.drawRect(imageBounds.left, bottom, imageBounds.right, imageBounds.bottom, shadePaint)
        canvas.drawRect(imageBounds.left, top, left, bottom, shadePaint)
        canvas.drawRect(right, top, imageBounds.right, bottom, shadePaint)
        canvas.drawRect(left, top, right, bottom, borderPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (imageBounds.width() <= 0f || imageBounds.height() <= 0f) return false
        val x = ((event.x - imageBounds.left) / imageBounds.width()).coerceIn(0f, 1f)
        val y = ((event.y - imageBounds.top) / imageBounds.height()).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = x
                startY = y
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (kotlin.math.abs(x - startX) > 0.01f && kotlin.math.abs(y - startY) > 0.01f) {
                    selection.set(min(startX, x), min(startY, y), max(startX, x), max(startY, y))
                    invalidate()
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    performClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return false
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
