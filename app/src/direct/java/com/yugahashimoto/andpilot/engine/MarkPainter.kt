package com.yugahashimoto.andpilot.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Direct-flavor-only Set-of-Mark visual annotator.
 * Draws bounding frames and numbered tag badges onto a screenshot bitmap
 * and encodes the annotated result as a JPEG Base64 string.
 */
object MarkPainter {

    private const val DEFAULT_MAX_WIDTH = 1080
    private const val DEFAULT_JPEG_QUALITY = 75
    private const val TARGET_BOX_HALF_WIDTH = 36f
    private const val TARGET_BOX_HALF_HEIGHT = 24f

    fun paintMarks(
        source: Bitmap,
        tags: List<MarkTag>,
    ): Bitmap {
        val annotated = source.copy(Bitmap.Config.ARGB_8888, true)
            ?: Bitmap.createBitmap(
                max(1, source.width),
                max(1, source.height),
                Bitmap.Config.ARGB_8888,
            ).also { fallback ->
                Canvas(fallback).drawBitmap(source, 0f, 0f, null)
            }

        val canvas = Canvas(annotated)
        val widthF = annotated.width.toFloat()
        val heightF = annotated.height.toFloat()

        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(220, 255, 87, 34)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }

        val connectorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 255, 87, 34)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }

        val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(235, 198, 40, 40)
            style = Paint.Style.FILL
        }

        val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }

        val fontMetrics = textPaint.fontMetrics
        val textBaselineOffset = -(fontMetrics.ascent + fontMetrics.descent) / 2f

        for (tag in tags) {
            val targetX = tag.targetX.toFloat().coerceIn(0f, widthF)
            val targetY = tag.targetY.toFloat().coerceIn(0f, heightF)
            val tagX = tag.tagX.toFloat().coerceIn(0f, widthF)
            val tagY = tag.tagY.toFloat().coerceIn(0f, heightF)

            // 1. 操作可能要素のターゲット枠線を描画
            val targetRect = RectF(
                (targetX - TARGET_BOX_HALF_WIDTH).coerceAtLeast(1f),
                (targetY - TARGET_BOX_HALF_HEIGHT).coerceAtLeast(1f),
                (targetX + TARGET_BOX_HALF_WIDTH).coerceAtMost(widthF - 1f),
                (targetY + TARGET_BOX_HALF_HEIGHT).coerceAtMost(heightF - 1f),
            )
            canvas.drawRoundRect(targetRect, 8f, 8f, boxPaint)

            // タグとターゲット中心が離れている場合はガイド線で接続
            if (kotlin.math.abs(tagX - targetX) > 12f || kotlin.math.abs(tagY - targetY) > 12f) {
                canvas.drawLine(targetX, targetY, tagX, tagY, connectorPaint)
            }

            // 2. 番号バッジを描画
            val labelText = tag.id.toString()
            val textWidth = textPaint.measureText(labelText)
            val halfBadgeW = max(SetOfMarkLayout.DEFAULT_TAG_WIDTH / 2f, textWidth / 2f + 10f)
            val halfBadgeH = SetOfMarkLayout.DEFAULT_TAG_HEIGHT / 2f
            val badgeRect = RectF(
                (tagX - halfBadgeW).coerceIn(1f, max(1f, widthF - halfBadgeW * 2f)),
                (tagY - halfBadgeH).coerceIn(1f, max(1f, heightF - halfBadgeH * 2f)),
                (tagX + halfBadgeW).coerceIn(minOf(widthF - 1f, halfBadgeW * 2f), widthF - 1f),
                (tagY + halfBadgeH).coerceIn(minOf(heightF - 1f, halfBadgeH * 2f), heightF - 1f),
            )

            canvas.drawRoundRect(badgeRect, 8f, 8f, badgeBgPaint)
            canvas.drawRoundRect(badgeRect, 8f, 8f, badgeBorderPaint)
            canvas.drawText(
                labelText,
                badgeRect.centerX(),
                badgeRect.centerY() + textBaselineOffset,
                textPaint,
            )
        }

        return annotated
    }

    fun paintAndEncodeJpegBase64(
        source: Bitmap,
        tags: List<MarkTag>,
        maxWidth: Int = DEFAULT_MAX_WIDTH,
        jpegQuality: Int = DEFAULT_JPEG_QUALITY,
    ): String? {
        val annotated = runCatching { paintMarks(source, tags) }.getOrNull() ?: return null
        val outputBitmap = try {
            if (annotated.width > maxWidth && maxWidth > 0) {
                val scale = maxWidth.toFloat() / annotated.width.toFloat()
                val scaledHeight = max(1, (annotated.height * scale).roundToInt())
                Bitmap.createScaledBitmap(annotated, maxWidth, scaledHeight, true).also {
                    if (it !== annotated) annotated.recycle()
                }
            } else {
                annotated
            }
        } catch (_: Throwable) {
            annotated.recycle()
            return null
        }

        return try {
            val stream = ByteArrayOutputStream()
            val compressed = outputBitmap.compress(
                Bitmap.CompressFormat.JPEG,
                jpegQuality.coerceIn(10, 100),
                stream,
            )
            if (!compressed) return null
            val bytes = stream.toByteArray()
            if (bytes.isEmpty()) return null
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (_: Throwable) {
            null
        } finally {
            if (!outputBitmap.isRecycled) {
                outputBitmap.recycle()
            }
        }
    }
}
