package com.example.game

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import kotlin.random.Random

/**
 * Generates compact, crisp Level 0 Backrooms textures (256x256) and prepares
 * low-memory entity billboard sprites optimized for smooth play on low-end devices.
 */
object TextureGenerator {

    fun createWallpaperBitmap(isAccent: Boolean): Bitmap {
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val rnd = Random(if (isAccent) 2027 else 1997)
        val f = size.toFloat()

        // Base damp mono-yellow gradient (darker near floor & ceiling)
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, f,
                intArrayOf(
                    Color.rgb(174, 152, 76),
                    Color.rgb(212, 188, 98),
                    Color.rgb(206, 180, 88),
                    Color.rgb(176, 150, 68),
                    Color.rgb(122, 102, 45),
                ),
                floatArrayOf(0f, 0.16f, 0.55f, 0.86f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, f, f, basePaint)

        // Subtle vertical wallpaper stripe pattern
        val stripePaint = Paint().apply {
            color = Color.argb(38, 130, 106, 36)
            strokeWidth = 3f
        }
        val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 122, 98, 28)
            style = Paint.Style.STROKE
            strokeWidth = 2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val cols = 8
        val step = f / cols
        val arrowPath = Path()
        for (i in 0 until cols) {
            val cx = i * step + step * 0.5f
            canvas.drawLine(i * step, 0f, i * step, f, stripePaint)
            var y = 13f
            while (y < size - 22f) {
                arrowPath.reset()
                arrowPath.moveTo(cx - 6f, y + 9f)
                arrowPath.lineTo(cx, y)
                arrowPath.lineTo(cx + 6f, y + 9f)
                canvas.drawPath(arrowPath, arrowPaint)
                y += 23f
            }
        }

        // Paper seam line
        val seamPaint = Paint().apply {
            color = Color.argb(55, 76, 62, 22)
            strokeWidth = 1.5f
        }
        canvas.drawLine(f * 0.5f, 0f, f * 0.5f, f, seamPaint)

        // Subtle damp stains & organic aging spots
        val stainPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 12) {
            val sx = rnd.nextFloat() * f
            val sy = f * 0.65f + rnd.nextFloat() * f * 0.35f
            val r = 12f + rnd.nextFloat() * 34f
            stainPaint.shader = RadialGradient(
                sx, sy, r,
                Color.argb(42, 86, 68, 24),
                Color.argb(0, 86, 68, 24),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(sx, sy, r, stainPaint)
        }

        // Hazard band on landmark pillars so maze reads clearly
        if (isAccent) {
            val bandTop = f * 0.44f
            val bandBot = f * 0.53f
            canvas.drawRect(0f, bandTop, f, bandBot, Paint().apply { color = Color.argb(185, 58, 50, 26) })
            val stripe = Paint().apply { color = Color.argb(180, 198, 162, 48) }
            val p = Path()
            canvas.save()
            canvas.clipRect(0f, bandTop, f, bandBot)
            var sx = -32f
            while (sx < size + 32f) {
                p.reset()
                p.moveTo(sx, bandBot)
                p.lineTo(sx + 14f, bandBot)
                p.lineTo(sx + 29f, bandTop)
                p.lineTo(sx + 15f, bandTop)
                p.close()
                canvas.drawPath(p, stripe)
                sx += 32f
            }
            canvas.restore()

            val linePaint = Paint().apply {
                color = Color.argb(210, 32, 26, 12)
                strokeWidth = 2f
            }
            canvas.drawLine(0f, bandTop, f, bandTop, linePaint)
            canvas.drawLine(0f, bandBot, f, bandBot, linePaint)
        }

        // Fine wallpaper noise grain
        val grainPaint = Paint()
        for (i in 0 until 620) {
            val gx = rnd.nextFloat() * f
            val gy = rnd.nextFloat() * f
            grainPaint.color = if (rnd.nextBoolean()) {
                Color.argb(18, 255, 245, 200)
            } else {
                Color.argb(22, 60, 46, 14)
            }
            canvas.drawRect(gx, gy, gx + 1.5f, gy + 1.5f, grainPaint)
        }

        // Top ceiling molding trim & bottom dark vinyl baseboard
        canvas.drawRect(0f, 0f, f, 7f, Paint().apply { color = Color.rgb(112, 98, 48) })
        canvas.drawRect(0f, f - 18f, f, f, Paint().apply { color = Color.rgb(58, 48, 24) })
        canvas.drawLine(0f, f - 18f, f, f - 18f, Paint().apply {
            color = Color.argb(90, 180, 160, 96)
            strokeWidth = 1.5f
        })

        return bmp
    }

    fun createCarpetBitmap(): Bitmap {
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val rnd = Random(3031)
        val f = size.toFloat()

        canvas.drawColor(Color.rgb(128, 108, 56))

        val patchPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 10) {
            val x = rnd.nextFloat() * f
            val y = rnd.nextFloat() * f
            val r = 20f + rnd.nextFloat() * 55f
            val dark = rnd.nextBoolean()
            patchPaint.shader = RadialGradient(
                x, y, r,
                if (dark) Color.argb(46, 70, 56, 22) else Color.argb(30, 178, 154, 82),
                Color.argb(0, 100, 84, 38),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(x, y, r, patchPaint)
        }

        val fiberPaint = Paint()
        for (i in 0 until 1350) {
            val x = rnd.nextFloat() * f
            val y = rnd.nextFloat() * f
            val w = 1.5f + rnd.nextFloat() * 2f
            val h = 1f + rnd.nextFloat() * 1.5f
            fiberPaint.color = when (rnd.nextInt(4)) {
                0 -> Color.argb(58, 88, 70, 28)
                1 -> Color.argb(44, 164, 140, 74)
                2 -> Color.argb(40, 62, 50, 18)
                else -> Color.argb(32, 188, 168, 96)
            }
            canvas.drawRect(x, y, x + w, y + h, fiberPaint)
        }

        val seam = Paint().apply {
            color = Color.argb(45, 58, 46, 18)
            strokeWidth = 2f
            style = Paint.Style.STROKE
        }
        canvas.drawRect(1f, 1f, f - 1f, f - 1f, seam)
        return bmp
    }

    fun createCeilingBitmap(): Bitmap {
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val rnd = Random(7741)
        val f = size.toFloat()

        canvas.drawColor(Color.rgb(186, 172, 118))

        val porePaint = Paint()
        for (i in 0 until 600) {
            val x = rnd.nextFloat() * f
            val y = rnd.nextFloat() * f
            porePaint.color = if (rnd.nextBoolean()) {
                Color.argb(40, 102, 92, 54)
            } else {
                Color.argb(30, 224, 212, 166)
            }
            canvas.drawRect(x, y, x + 1.5f, y + 1.5f, porePaint)
        }

        val gridPaint = Paint().apply {
            color = Color.rgb(92, 84, 54)
            strokeWidth = 5f
            style = Paint.Style.STROKE
        }
        canvas.drawRect(0f, 0f, f, f, gridPaint)
        canvas.drawLine(f * 0.5f, 0f, f * 0.5f, f, gridPaint)
        canvas.drawLine(0f, f * 0.5f, f, f * 0.5f, gridPaint)

        val panelRect = RectF(f * 0.14f, f * 0.30f, f * 0.86f, f * 0.70f)
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                f * 0.5f, f * 0.5f, f * 0.45f,
                Color.argb(120, 255, 248, 200),
                Color.argb(0, 255, 248, 200),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(f * 0.5f, f * 0.5f, f * 0.45f, haloPaint)

        canvas.drawRect(
            panelRect.left - 4f,
            panelRect.top - 4f,
            panelRect.right + 4f,
            panelRect.bottom + 4f,
            Paint().apply { color = Color.rgb(120, 114, 86) },
        )
        canvas.drawRect(panelRect, Paint().apply { color = Color.rgb(255, 250, 224) })

        val louverPaint = Paint().apply {
            color = Color.argb(36, 175, 162, 110)
            strokeWidth = 2f
        }
        var lx = panelRect.left + 13f
        while (lx < panelRect.right) {
            canvas.drawLine(lx, panelRect.top, lx, panelRect.bottom, louverPaint)
            lx += 14f
        }
        return bmp
    }

    fun createExitDoorBitmap(unlocked: Boolean): Bitmap {
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val f = size.toFloat()

        canvas.drawColor(Color.rgb(192, 168, 82))
        canvas.drawRect(40f, 44f, f - 40f, f, Paint().apply { color = Color.rgb(38, 34, 24) })

        val doorPaint = Paint().apply {
            shader = LinearGradient(
                48f, 51f, f - 48f, f,
                intArrayOf(
                    if (unlocked) Color.rgb(42, 74, 56) else Color.rgb(66, 52, 46),
                    if (unlocked) Color.rgb(24, 50, 38) else Color.rgb(42, 34, 30),
                ),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(51f, 54f, f - 51f, f, doorPaint)

        if (unlocked) {
            val leakPaint = Paint().apply {
                shader = LinearGradient(
                    0f, f - 32f, 0f, f,
                    Color.argb(0, 46, 242, 138),
                    Color.argb(230, 120, 255, 190),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(51f, f - 32f, f - 51f, f, leakPaint)
        }

        val winRect = RectF(88f, 76f, f - 88f, 136f)
        canvas.drawRoundRect(winRect, 4f, 4f, Paint().apply {
            color = if (unlocked) Color.rgb(142, 255, 196) else Color.rgb(58, 28, 26)
        })
        canvas.drawRoundRect(winRect, 4f, 4f, Paint().apply {
            color = Color.rgb(20, 20, 18)
            style = Paint.Style.STROKE
            strokeWidth = 4f
        })

        canvas.drawRoundRect(RectF(66f, 163f, f - 66f, 177f), 3f, 3f, Paint().apply {
            color = Color.rgb(185, 188, 174)
        })

        val signColor = if (unlocked) Color.rgb(46, 242, 138) else Color.rgb(255, 62, 56)
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                f * 0.5f, 24f, 65f,
                Color.argb(145, Color.red(signColor), Color.green(signColor), Color.blue(signColor)),
                Color.argb(0, Color.red(signColor), Color.green(signColor), Color.blue(signColor)),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(f * 0.5f, 24f, 65f, glowPaint)

        canvas.drawRoundRect(RectF(79f, 9f, f - 79f, 41f), 4f, 4f, Paint().apply {
            color = Color.rgb(20, 22, 20)
        })
        canvas.drawRoundRect(RectF(83f, 13f, f - 83f, 37f), 3f, 3f, Paint().apply {
            color = signColor
        })
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(10, 16, 12)
            textSize = 18f
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(if (unlocked) "EXIT" else "LOCK", f * 0.5f, 31f, textPaint)

        val stripeY = f - 27f
        canvas.save()
        canvas.clipRect(51f, stripeY, f - 51f, f)
        canvas.drawRect(51f, stripeY, f - 51f, f, Paint().apply {
            color = Color.rgb(26, 22, 16)
        })
        val hazardPaint = Paint().apply { color = Color.rgb(214, 178, 54) }
        val p = Path()
        var hx = 20f
        while (hx < size) {
            p.reset()
            p.moveTo(hx, f)
            p.lineTo(hx + 13f, f)
            p.lineTo(hx + 29f, stripeY)
            p.lineTo(hx + 16f, stripeY)
            p.close()
            canvas.drawPath(p, hazardPaint)
            hx += 31f
        }
        canvas.restore()

        return bmp
    }

    fun createFuseSpriteBitmap(): Bitmap {
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = size * 0.5f
        val cy = size * 0.5f

        val aura = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, size * 0.48f,
                intArrayOf(
                    Color.argb(235, 255, 236, 118),
                    Color.argb(120, 46, 242, 138),
                    Color.argb(0, 46, 242, 138),
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy, size * 0.48f, aura)

        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx - 19f, cy - 33f, cx + 19f, cy + 33f,
                Color.rgb(255, 244, 168),
                Color.rgb(230, 152, 24),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(RectF(cx - 17f, cy - 29f, cx + 17f, cy + 29f), 7f, 7f, bodyPaint)

        val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(38, 42, 46) }
        canvas.drawRoundRect(RectF(cx - 20f, cy - 36f, cx + 20f, cy - 21f), 4f, 4f, capPaint)
        canvas.drawRoundRect(RectF(cx - 20f, cy + 21f, cx + 20f, cy + 36f), 4f, 4f, capPaint)

        canvas.drawRoundRect(
            RectF(cx - 13f, cy - 11f, cx + 13f, cy + 11f),
            4f,
            4f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(46, 242, 138) },
        )

        val bolt = Path().apply {
            moveTo(cx + 3f, cy - 9f)
            lineTo(cx - 6f, cy + 1f)
            lineTo(cx - 0.5f, cy + 1f)
            lineTo(cx - 3f, cy + 9f)
            lineTo(cx + 6f, cy - 1f)
            lineTo(cx + 0.5f, cy - 1f)
            close()
        }
        canvas.drawPath(bolt, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(12, 22, 16) })

        canvas.drawRoundRect(
            RectF(cx - 17f, cy - 29f, cx + 17f, cy + 29f),
            7f,
            7f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(20, 18, 10)
                style = Paint.Style.STROKE
                strokeWidth = 3f
            },
        )
        return bmp
    }

    /**
     * Decodes a chaser portrait (or user-selected custom photo for Jeof) using downsampled bounds
     * into a fast 256x256 GPU texture, recycling the intermediate raw bitmap immediately.
     */
    fun loadChaserBitmap(context: Context, profile: ChaserProfile, customUri: Uri?): Bitmap {
        val targetSize = 256
        val raw: Bitmap? = decodeDownsampled(context, profile, customUri, targetSize)

        val out = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.TRANSPARENT)

        val useCutout = profile.isCutout && !(profile.allowsCustomPhoto && customUri != null)

        if (useCutout) {
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    targetSize * 0.5f, targetSize * 0.5f, targetSize * 0.49f,
                    intArrayOf(
                        Color.argb(140, 255, 42, 42),
                        Color.argb(55, 180, 12, 12),
                        Color.argb(0, 0, 0, 0),
                    ),
                    floatArrayOf(0.45f, 0.78f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(targetSize * 0.5f, targetSize * 0.5f, targetSize * 0.48f, haloPaint)
            if (raw != null) {
                val scale = minOf((targetSize - 12f) / raw.width, (targetSize - 12f) / raw.height)
                val dw = raw.width * scale
                val dh = raw.height * scale
                val left = (targetSize - dw) * 0.5f
                val top = (targetSize - dh) * 0.5f
                canvas.drawBitmap(
                    raw,
                    null,
                    RectF(left, top, left + dw, top + dh),
                    Paint(Paint.FILTER_BITMAP_FLAG),
                )
                raw.recycle()
            }
            return out
        }

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                targetSize * 0.5f, targetSize * 0.5f, targetSize * 0.49f,
                intArrayOf(
                    Color.argb(255, 255, 42, 42),
                    Color.argb(140, 20, 0, 0),
                    Color.argb(0, 0, 0, 0),
                ),
                floatArrayOf(0.72f, 0.88f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, targetSize.toFloat(), targetSize.toFloat(), haloPaint)

        if (raw != null) {
            val cropSide = minOf(raw.width, raw.height)
            val srcLeft = (raw.width - cropSide) / 2
            val srcTop = (raw.height - cropSide) / 2
            val srcRect = Rect(srcLeft, srcTop, srcLeft + cropSide, srcTop + cropSide)
            val pad = 13
            val dstRect = Rect(pad, pad, targetSize - pad, targetSize - pad)

            canvas.drawRect(
                (pad - 3).toFloat(),
                (pad - 3).toFloat(),
                (targetSize - pad + 3).toFloat(),
                (targetSize - pad + 3).toFloat(),
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(18, 10, 10) },
            )
            canvas.drawBitmap(raw, srcRect, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))

            val scan = Paint().apply {
                color = Color.argb(22, 0, 0, 0)
                strokeWidth = 1.5f
            }
            var sy = pad.toFloat()
            while (sy < targetSize - pad) {
                canvas.drawLine(pad.toFloat(), sy, (targetSize - pad).toFloat(), sy, scan)
                sy += 4f
            }
            raw.recycle()
        }
        return out
    }

    private fun decodeDownsampled(
        context: Context,
        profile: ChaserProfile,
        customUri: Uri?,
        targetSize: Int,
    ): Bitmap? {
        val useCustom = profile.allowsCustomPhoto && customUri != null
        if (useCustom && customUri != null) {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(customUri)?.use { input ->
                    BitmapFactory.decodeStream(input, null, bounds)
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, targetSize)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decoded = context.contentResolver.openInputStream(customUri)?.use { input ->
                    BitmapFactory.decodeStream(input, null, opts)
                }
                if (decoded != null) return decoded
            } catch (_: Exception) {
            }
        }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(context.resources, profile.drawableRes, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, targetSize)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeResource(context.resources, profile.drawableRes, opts)
        } catch (_: Exception) {
            null
        }
    }

    private fun computeInSampleSize(width: Int, height: Int, reqSize: Int): Int {
        var inSampleSize = 1
        if (height > reqSize || width > reqSize) {
            val halfH = height / 2
            val halfW = width / 2
            while ((halfH / inSampleSize) >= reqSize && (halfW / inSampleSize) >= reqSize) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }
}
