package com.nocturne.music.feature.poster.export

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.sin

/**
 * A spectrum band for the poster, drawn at the bottom of the frame.
 *
 * A poster has no audio to analyse: it is rendered from a document and a time, and the card's progress and volume are
 * already invented from the song itself (`SongFacts.of`). This band is honest about being the same kind of thing - the
 * bar heights come from the document and the motion loop, so two renders of one song look identical and two different
 * songs never share a shape. Nothing here claims to be a real FFT, and that is deliberate: pulling PCM for a still
 * poster would mean decoding the whole track on the phone for a picture.
 */
internal fun drawSpectrumBand(c: Canvas, w: Float, h: Float, seed: Int, phase: Float, tint: Int) {
    val bars = 24
    val bandH = h * 0.085f
    val bottom = h * 0.90f
    val left = w * 0.07f
    val usable = w * 0.86f
    val gap = usable * 0.004f
    val barW = (usable - gap * (bars - 1)) / bars
    if (barW <= 0.5f) return
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint }
    // a fixed phase per bar keeps the shape stable while the whole band breathes with the motion loop
    val spread = (abs(seed) % 1000) / 1000f
    for (i in 0 until bars) {
        val t = i.toFloat() / (bars - 1)
        val a = sin((t * 3.1f + spread * 6.28f) + phase * 6.2831853f * 0.5f)
        val b = sin((t * 7.7f + spread * 3.14f) - phase * 6.2831853f * 0.25f)
        // 0.18 keeps the quiet bars visible; the sum of two sines never reads as a sawtooth
        val level = 0.18f + 0.55f * abs(a * 0.65f + b * 0.35f)
        val bh = bandH * level
        val x = left + i * (barW + gap)
        // 0.55 alpha so the band sits under the cards instead of competing with them
        paint.alpha = (0.55f * 255).toInt()
        c.drawRoundRect(x, bottom - bh, x + barW, bottom, barW * 0.45f, barW * 0.45f, paint)
    }
}
