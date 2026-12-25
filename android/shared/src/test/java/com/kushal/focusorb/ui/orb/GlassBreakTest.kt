package com.kushal.focusorb.ui.orb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class GlassBreakTest {
    private val many = (1L..60L).map { GlassBreak(GlassCracks(it)) }

    @Test
    fun atFirstEveryPieceIsStillInItsPlace() = many.flatMap { it.shards }.forEach {
        it.at(0f)
        // Otherwise the orb would jump in the moment it bursts.
        assertEquals(1f, it.a, 0.001f); assertEquals(0f, it.b, 0.001f); assertEquals(0f, it.c, 0.001f)
        assertEquals(1f, it.d, 0.001f); assertEquals(0f, it.e, 0.001f); assertEquals(0f, it.f, 0.001f)
        assertEquals(1f, it.alpha, 0f); assertEquals(1f, it.light, 0f)
    }

    @Test
    fun inTheEndNothingIsLeft() = many.forEach { broken ->
        broken.shards.forEach { it.at(GlassBreak.LENGTH); assertEquals(0f, it.alpha, 0f) }
        broken.grains.forEach { assertEquals(0f, it.alpha(GlassBreak.LENGTH), 0f) }
    }

    @Test
    fun piecesFlyApart() = many.forEach { broken ->
        val moved = broken.shards.count { it.at(0.5f); hypot(it.e, it.f) > 0.1f }
        assertTrue(moved > broken.shards.size * 0.8)
    }

    @Test
    fun noPieceReachesPastTheBall() = many.flatMap { it.shards }.flatMap { it.outline }.forEach { (x, y) ->
        assertTrue(hypot(x, y) < 1.001f)
    }

    @Test
    fun trianglesCoverThePieces() {
        fun area(corners: List<Pair<Float, Float>>) = abs(corners.indices.sumOf { i ->
            val p = corners[i]; val q = corners[(i + 1) % corners.size]
            (p.first * q.second - q.first * p.second).toDouble()
        }) / 2
        val shards = many.flatMap { it.shards }
        // The outline of a few narrow pieces at the rim crosses itself. Those can't be covered exactly.
        val right = shards.count { shard ->
            abs(shard.triangles.toList().chunked(3).sumOf { t -> area(t.map { shard.outline[it] }) } - area(shard.outline)) < 0.002
        }
        assertTrue(right > shards.size * 0.98)
    }
}
