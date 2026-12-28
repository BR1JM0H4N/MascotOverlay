package com.brijmohan.overlays

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.File

/** First frame of a side-by-side clip, recombined into a transparent bitmap. */
fun thumbnail(f: File): Bitmap? = runCatching {
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(f.path)
        val src = r.getFrameAtTime(0)!!
        val half = src.width / 2
        val w = 160
        val h = maxOf(1, src.height * w / half)
        val s = Bitmap.createScaledBitmap(src, w * 2, h, true)
        val px = IntArray(w * 2 * h)
        s.getPixels(px, 0, w * 2, 0, 0, w * 2, h)
        val out = IntArray(w * h) { i ->
            val row = i / w * w * 2 + i % w
            (px[row] and 0xFFFFFF) or ((px[row + w] and 0xFF) shl 24)
        }
        Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    } finally { r.release() }
}.getOrNull()
