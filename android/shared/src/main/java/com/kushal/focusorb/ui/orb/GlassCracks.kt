package com.kushal.focusorb.ui.orb

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * How the orb's glass breaks. The same [seed] always gives the same cracks.
 *
 * All cracks are laid out once, from one point of impact: long ones running away from it that sometimes
 * fork, and short ones joining them. They are drawn on the ball and then flattened, so they follow its curve.
 * The first distraction opens some of them, the second opens the rest.
 *
 * [map] turns them into a small picture for the shader, which then only has to look things up.
 */
class GlassCracks(seed: Long) {
    /** A place on the ball. Towards us is +z. Its [x] and [y] are also its place on the flat disc. */
    class Point(val x: Float, val y: Float, val z: Float)

    /**
     * One line between two corners.
     * @param opens When it opens: 0..0.5 during the first distraction, 0.5..1 during the second. Above 1 it stays shut.
     * @param width 1 at the impact, thinner towards the tips.
     */
    class Crack(val path: List<Point>, val opens: Pair<Float, Float>, val width: Pair<Float, Float>)

    /** A piece of glass between the lines. Pieces with the same [group] still hold together. */
    class Piece(val outline: List<Point>, var group: Int, val crushed: Boolean)

    val impact: Point
    val cracks: List<Crack>
    val pieces: List<Piece>

    /** Whether a group of pieces is already loose after the first distraction. */
    private val firstHit: Map<Int, Boolean>

    private class Corner(val point: Point, val away: Float, val angle: Float, val reach: FloatArray)
    private class Edge(val path: List<Point>, val opens: Float) { val sides = mutableListOf<Int>() }

    init {
        val random = Random(seed)
        fun between(a: Float, b: Float) = a + random.nextFloat() * (b - a)

        // Above the middle, off to one side.
        val side = if (random.nextBoolean()) 1f else -1f
        val ix = side * between(0.20f, 0.42f)
        val iy = -between(0.12f, 0.38f)
        val iz = sqrt(1 - ix * ix - iy * iy)
        impact = Point(ix, iy, iz)
        // Two directions along the surface at the impact, at right angles.
        val l = hypot(iz, ix)
        val a = Point(iz / l, 0f, -ix / l)
        val b = Point(iy * a.z, iz * a.x - ix * a.z, -iy * a.x)
        /** The place [away] radians from the impact, in direction [angle]. */
        fun place(away: Float, angle: Float): Point {
            val c = cos(away); val s = sin(away); val u = cos(angle) * s; val v = sin(angle) * s
            return Point(ix * c + a.x * u + b.x * v, iy * c + a.y * u + b.y * v, iz * c + a.z * u + b.z * v)
        }
        /** A line that isn't quite straight, as glass never is. */
        fun jagged(from: Point, to: Point, rough: Float, depth: Int = 3): List<Point> {
            if (depth == 0) return listOf(from, to)
            val length = hypot(hypot(to.x - from.x, to.y - from.y), to.z - from.z)
            if (length < 0.05f) return listOf(from, to)
            var x = (from.x + to.x) / 2 + between(-rough, rough) * length
            var y = (from.y + to.y) / 2 + between(-rough, rough) * length
            var z = (from.z + to.z) / 2 + between(-rough, rough) * length
            val r = sqrt(x * x + y * y + z * z); x /= r; y /= r; z /= r
            val middle = Point(x, y, z)
            return jagged(from, middle, rough * 0.8f, depth - 1) + jagged(middle, to, rough * 0.8f, depth - 1).drop(1)
        }

        val spokes = 7
        val long = List(spokes) { it }.shuffled(random).take(3)
        val centre = Corner(impact, 0f, 0f, floatArrayOf(9f, 9f))
        var level = List(spokes) { i ->
            val angle = (i + between(-0.30f, 0.30f)) * 2 * PI.toFloat() / spokes
            val first = if (i in long) between(0.95f, 1.35f) else between(0.18f, 0.50f)
            val away = RINGS[0] * between(0.6f, 1.4f)
            Corner(place(away, angle), away, angle, floatArrayOf(first, max(first, between(1.0f, 2.6f))))
        }
        val allCracks = mutableListOf<Crack>()
        val allPieces = mutableListOf<Piece>()
        val edges = mutableListOf<Edge>()

        fun opening(away: Float, reach: FloatArray) = when {
            away <= reach[0] -> 0.5f * (away / 1.4f).pow(0.8f)
            away <= reach[1] -> 0.5f + 0.5f * (away / 2.7f).pow(0.8f)
            else -> SHUT
        }
        fun edge(from: Corner, to: Corner, spoke: Boolean, open: Boolean = true): Edge {
            val path = jagged(from.point, to.point, if (spoke) 0.085f else 0.12f)
            val opens: Float
            if (spoke) {
                val end = opening(to.away, to.reach)
                opens = end
                if (end <= 1f && open) {
                    val first = to.away <= to.reach[0]
                    val reach = if (first) to.reach[0] else to.reach[1]
                    fun wide(away: Float) = 0.14f + 0.86f * (1 - away / reach).coerceIn(0f, 1f).pow(0.7f)
                    allCracks += Crack(path, (if (first) opening(from.away, to.reach) else 0.5f + 0.5f * (from.away / 2.7f).pow(0.8f)) to end,
                        wide(from.away) to wide(to.away))
                }
            } else {
                // A joining line can only run between two that are already there. Most never open: with all of
                // them it would be a spider's web.
                val there = max(opening(from.away, from.reach), opening(to.away, to.reach))
                val far = (from.away + to.away) / 2
                val wanted = far < (if (there <= 0.5f) 0.42f else 1.5f) && random.nextFloat() < 0.62f - 0.25f * far
                opens = if (open && there <= 1f && wanted) min(there + 0.05f, if (there < 0.5f) 0.5f else 1f) else SHUT
                if (opens <= 1f) allCracks += Crack(path, (opens - 0.04f) to opens, 0.42f to 0.20f)
            }
            return Edge(path, opens).also { edges += it }
        }
        fun piece(vararg around: Pair<Edge, Boolean>) {
            around.forEach { it.first.sides += allPieces.size }
            allPieces += Piece(around.flatMap { (edge, forward) -> (if (forward) edge.path else edge.path.reversed()).dropLast(1) }, allPieces.size, allPieces.size < spokes)
        }

        // The crushed spot in the middle.
        val first = level.mapIndexed { i, corner -> edge(centre, corner, true, i in long) }
        var ring = level.indices.map { edge(level[it], level[(it + 1) % level.size], false) }
        for (i in level.indices) piece(first[i] to true, ring[i] to true, first[(i + 1) % level.size] to false)

        // Then ring after ring, until the back of the ball.
        for (k in 1 until RINGS.size) {
            val children = level.mapIndexed { i, corner ->
                val before = level[(i - 1).mod(level.size)].angle
                val after = level[(i + 1) % level.size].angle
                // Capped, or a crack with much room around it would turn a sharp corner.
                val gap = min(min((after - corner.angle).mod(TURN), (corner.angle - before).mod(TURN)), 0.9f)
                val forks = k in 2..4 && gap > 0.45f && random.nextFloat() < 0.45f
                val turn = between(-0.16f, 0.16f) * gap
                (if (forks) listOf(-0.24f, 0.24f) else listOf(0f)).mapIndexed { n, off ->
                    val angle = corner.angle + turn + off * gap
                    val away = if (k == RINGS.lastIndex) RINGS[k] else RINGS[k] * between(0.84f, 1.18f)
                    // One arm of a fork gives up sooner.
                    val reach = if (n == 1) floatArrayOf(corner.reach[0] * 0.75f, corner.reach[1]) else corner.reach
                    Corner(place(away, angle), away, angle, reach)
                }
            }
            val next = children.flatten()
            val spokesUp = children.mapIndexed { i, list -> list.map { edge(level[i], it, true) } }
            // Not across the arms of a fork: closed off, it would look like a drawn triangle.
            val arms = children.filter { it.size == 2 }.map { it[0] }
            val nextRing = next.indices.map { edge(next[it], next[(it + 1) % next.size], false, next[it] !in arms) }
            var at = 0
            for (i in level.indices) {
                if (children[i].size == 2) piece(spokesUp[i][0] to true, nextRing[at] to true, spokesUp[i][1] to false)
                at += children[i].size
                val j = (i + 1) % level.size
                piece(ring[i] to false, spokesUp[i].last() to true, nextRing[at - 1] to true, spokesUp[j].first() to false)
            }
            level = next
            ring = nextRing
        }

        // Glass on both sides of a line that never opens is still one piece.
        fun join(from: Int, to: Int) = allPieces.forEach { if (it.group == from) it.group = to }
        for (edge in edges) if (edge.opens > 1f && edge.sides.size == 2) join(allPieces[edge.sides[0]].group, allPieces[edge.sides[1]].group)
        cracks = allCracks
        pieces = allPieces
        firstHit = allPieces.map { it.group }.distinct().associateWith { group ->
            edges.none { e -> e.opens in 0.5001f..1f && e.sides.any { allPieces[it].group == group } }
        }
    }

    /**
     * Two square pictures of the ball below each other, [side] pixels wide, one ARGB number per pixel.
     * - Red: how close a crack is. Full on the line, 0 at [REACH]. In the second picture: how wide that crack is.
     * - Green: when that crack opens, see [Crack.opens].
     * - Blue: which piece of glass this is. Below half: loose after the first distraction, above: after the second.
     *   0 is the crushed spot where the glass was hit.
     */
    fun map(side: Int): IntArray {
        val near = FloatArray(side * side)
        val opens = FloatArray(side * side)
        val widths = FloatArray(side * side)
        val piece = IntArray(side * side)
        fun pixel(v: Float) = (v * 0.5f + 0.5f) * side - 0.5f
        fun place(i: Int) = (i + 0.5f) / side * 2 - 1

        for (glass in pieces) {
            val shape = glass.outline
            if (shape.all { it.z < 0 }) continue
            // Past the edge of the ball a piece is folded flat onto the rim, so it still covers it.
            val xs = FloatArray(shape.size) { flat(shape[it]).first }
            val ys = FloatArray(shape.size) { flat(shape[it]).second }
            val shade = if (glass.crushed) 0 else 10 + (abs(glass.group * 47 + 13) % 110) + if (firstHit.getValue(glass.group)) 0 else 130
            for (row in pixel(ys.min()).toInt().coerceIn(0, side - 1)..(pixel(ys.max()) + 1).toInt().coerceIn(0, side - 1))
                for (col in pixel(xs.min()).toInt().coerceIn(0, side - 1)..(pixel(xs.max()) + 1).toInt().coerceIn(0, side - 1)) {
                    val x = place(col); val y = place(row)
                    var within = false
                    var j = shape.lastIndex
                    for (i in shape.indices) {
                        if (ys[i] > y != ys[j] > y && x < (xs[j] - xs[i]) * (y - ys[i]) / (ys[j] - ys[i]) + xs[i]) within = !within
                        j = i
                    }
                    if (within) piece[row * side + col] = shade
                }
        }

        for (crack in cracks) for (i in 1 until crack.path.size) {
            val from = crack.path[i - 1]; val to = crack.path[i]
            if (from.z < 0 && to.z < 0) continue
            val steps = (crack.path.size - 1).toFloat()
            val dx = to.x - from.x; val dy = to.y - from.y
            val length = max(dx * dx + dy * dy, 1e-9f)
            val rows = pixel(min(from.y, to.y) - REACH).toInt().coerceAtLeast(0)..(pixel(max(from.y, to.y) + REACH) + 1).toInt().coerceAtMost(side - 1)
            val cols = pixel(min(from.x, to.x) - REACH).toInt().coerceAtLeast(0)..(pixel(max(from.x, to.x) + REACH) + 1).toInt().coerceAtMost(side - 1)
            for (row in rows) for (col in cols) {
                val x = place(col) - from.x; val y = place(row) - from.y
                val along = ((x * dx + y * dy) / length).coerceIn(0f, 1f)
                val done = (i - 1 + along) / steps
                val close = 1 - hypot(x - dx * along, y - dy * along) / REACH
                val at = row * side + col
                if (close > near[at]) {
                    near[at] = close
                    widths[at] = crack.width.first + (crack.width.second - crack.width.first) * done
                    opens[at] = crack.opens.first + (crack.opens.second - crack.opens.first) * done
                }
            }
        }
        return IntArray(side * side * 2) {
            if (it >= side * side) (255 shl 24) or ((widths[it - side * side] * 255).toInt() shl 16)
            else (255 shl 24) or ((near[it] * 255).toInt() shl 16) or ((opens[it].coerceIn(0f, 1f) * 255).toInt() shl 8) or piece[it]
        }
    }

    /** The place of [p] on the flat disc. The back of the ball is folded outwards, past the rim. */
    private fun flat(p: Point): Pair<Float, Float> {
        if (p.z >= 0) return p.x to p.y
        val r = max(hypot(p.x, p.y), 1e-4f)
        return p.x / r * (2 - r) to p.y / r * (2 - r)
    }

    companion object {
        /** How far the light of the widest crack reaches, in ball radii. */
        const val REACH = 0.12f
        private const val SHUT = 2f
        private const val TURN = 2 * PI.toFloat()
        /** Distances of the rings of corners from the impact, in radians. The last is right behind the ball. */
        private val RINGS = floatArrayOf(0.075f, 0.27f, 0.50f, 0.82f, 1.22f, 1.75f, 2.5f)
    }
}
