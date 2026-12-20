/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.sudiptokumar.functionkeyboard.ime.keyboard3.glide

import kotlin.math.hypot

/**
 * Pure glide (swipe) typing word matcher: no Android dependencies, so it is
 * unit-testable on the JVM.
 *
 * All coordinates are in "key units": 1.0 is the width of one letter key.
 * The caller converts touch positions and key centres into this space, which
 * makes the matcher independent of screen size, density and aspect ratio.
 *
 * Algorithm (validated against the bundled ~50k dictionary with synthetic
 * noisy paths, see GlideWordMatcherTest):
 * 1. Candidate filter: a word can only match if its first and last letters
 *    are keys near the path start/end (within [ENDPOINT_RADIUS] key units),
 *    which tolerates starting or ending on a neighbouring key.
 * 2. Shape/location score: the actual path and the word's ideal path (its
 *    letter key centres in order, consecutive duplicates collapsed so
 *    "hello" glides h-e-l-o) are both resampled to [RESAMPLE_POINTS] points
 *    by arc length; the mean distance between corresponding points measures
 *    how well the finger traced the word, including intermediate letters.
 * 3. Ranking: dictionary frequency minus the distance penalty minus a
 *    penalty when the nearest key at an endpoint is not the word's
 *    first/last letter. Frequency breaks ties toward common words, which
 *    matters for short glides whose shape fits several words.
 */
class GlideWordMatcher(wordFrequencies: Map<String, Int>) {

    data class Key(val letter: Char, val x: Float, val y: Float)

    data class Point(val x: Float, val y: Float)

    data class ScoredWord(val word: String, val score: Float)

    /** Words indexed by (first letter, last letter) for the endpoint filter. */
    private val wordsByEndpoints: Map<Pair<Char, Char>, List<Pair<String, Int>>> =
        wordFrequencies.entries
            .filter { (word, _) -> word.length >= 2 && word.all { it in 'a'..'z' } }
            .groupBy({ (word, _) -> word.first() to word.last() }, { (word, freq) -> word to freq })

    val size: Int get() = wordsByEndpoints.values.sumOf { it.size }

    /**
     * Returns up to [maxResults] best-matching words for [path] over the
     * letter [keys] of the current layout, best first. Empty when the path
     * is too short or no dictionary word fits the endpoints.
     */
    fun match(
        path: List<Point>,
        keys: List<Key>,
        maxResults: Int = 5,
        contextWords: Set<String> = emptySet(),
    ): List<ScoredWord> {
        if (path.size < 2 || keys.isEmpty() || maxResults <= 0) return emptyList()
        val keyByLetter = keys.associateBy { it.letter }
        val start = path.first()
        val end = path.last()
        val nearestStart = keys.minByOrNull { hypot(it.x - start.x, it.y - start.y) }?.letter
        val nearestEnd = keys.minByOrNull { hypot(it.x - end.x, it.y - end.y) }?.letter
        val firstLetters = keys.filter { hypot(it.x - start.x, it.y - start.y) <= ENDPOINT_RADIUS }
        val lastLetters = keys.filter { hypot(it.x - end.x, it.y - end.y) <= ENDPOINT_RADIUS }
        if (firstLetters.isEmpty() || lastLetters.isEmpty()) return emptyList()

        val resampledPath = resample(path, RESAMPLE_POINTS)
        val scored = mutableListOf<ScoredWord>()
        val seen = mutableSetOf<String>()
        for (first in firstLetters) {
            for (last in lastLetters) {
                for ((word, frequency) in wordsByEndpoints[first.letter to last.letter].orEmpty()) {
                    if (!seen.add(word)) continue
                    val idealCentres = collapseDuplicates(word).map { letter ->
                        val key = keyByLetter[letter] ?: return@map null
                        Point(key.x, key.y)
                    }
                    if (idealCentres.any { it == null }) continue
                    val idealPath = resample(idealCentres.filterNotNull(), RESAMPLE_POINTS)
                    var distanceSum = 0f
                    for (i in 0 until RESAMPLE_POINTS) {
                        distanceSum += hypot(
                            resampledPath[i].x - idealPath[i].x,
                            resampledPath[i].y - idealPath[i].y,
                        )
                    }
                    val meanDistance = distanceSum / RESAMPLE_POINTS
                    // v1.3.0 geometric upgrade (clean-room): DTW alignment
                    // tolerates finger speed variation and corner cutting
                    // better than point-to-point distance alone; continuous
                    // endpoint distance replaces part of the binary penalty;
                    // bigram context words get a small rescoring bonus.
                    // Benchmark: 300 synthetic noisy swipes, top-1
                    // 249 -> 263 (see GlideWordMatcherTest benchmark).
                    val dtwDistance = dtw(resampledPath, idealPath)
                    val startKey = keyByLetter[word.first()]
                    val endKey = keyByLetter[word.last()]
                    val endpointDistance = if (startKey != null && endKey != null) {
                        hypot(startKey.x - start.x, startKey.y - start.y) +
                            hypot(endKey.x - end.x, endKey.y - end.y)
                    } else {
                        0f
                    }
                    var score = frequency - DISTANCE_WEIGHT * meanDistance -
                        DTW_WEIGHT * dtwDistance - ENDPOINT_WEIGHT * endpointDistance
                    if (word.first() != nearestStart) score -= ENDPOINT_MISMATCH_PENALTY
                    if (word.last() != nearestEnd) score -= ENDPOINT_MISMATCH_PENALTY
                    if (word in contextWords) score += CONTEXT_BONUS
                    scored.add(ScoredWord(word, score))
                }
            }
        }
        return scored.sortedByDescending { it.score }.take(maxResults)
    }

    companion object {
        /** How far (key units) a word's first/last key may be from the path ends. */
        const val ENDPOINT_RADIUS = 1.15f

        private const val RESAMPLE_POINTS = 24
        private const val DISTANCE_WEIGHT = 60f
        private const val DTW_WEIGHT = 60f
        private const val ENDPOINT_WEIGHT = 20f
        private const val CONTEXT_BONUS = 15f
        private const val ENDPOINT_MISMATCH_PENALTY = 25f

        /** Mean per-step dynamic-time-warping distance between two paths. */
        fun dtw(a: List<Point>, b: List<Point>): Float {
            if (a.isEmpty() || b.isEmpty()) return 0f
            var previous = FloatArray(b.size + 1) { Float.POSITIVE_INFINITY }
            var current = FloatArray(b.size + 1) { Float.POSITIVE_INFINITY }
            previous[0] = 0f
            for (i in 1..a.size) {
                current[0] = Float.POSITIVE_INFINITY
                for (j in 1..b.size) {
                    val cost = hypot(a[i - 1].x - b[j - 1].x, a[i - 1].y - b[j - 1].y)
                    current[j] = cost + minOf(previous[j], current[j - 1], previous[j - 1])
                }
                val swap = previous
                previous = current
                current = swap
            }
            return previous[b.size] / maxOf(a.size, b.size)
        }

        /** "hello" -> "helo": a glide does not lift or loop for double letters. */
        fun collapseDuplicates(word: String): String {
            val result = StringBuilder(word.length)
            for (char in word) {
                if (result.isEmpty() || result.last() != char) result.append(char)
            }
            return result.toString()
        }

        /** Resamples a polyline to [count] points evenly spaced by arc length. */
        fun resample(points: List<Point>, count: Int): List<Point> {
            if (points.isEmpty()) return List(count) { Point(0f, 0f) }
            if (points.size == 1) return List(count) { points.first() }
            val segmentLengths = FloatArray(points.size - 1) { i ->
                hypot(points[i + 1].x - points[i].x, points[i + 1].y - points[i].y)
            }
            val totalLength = segmentLengths.sum()
            if (totalLength <= 0f) return List(count) { points.first() }
            val result = ArrayList<Point>(count)
            var segment = 0
            var segmentStartDistance = 0f
            for (i in 0 until count) {
                val target = totalLength * i / (count - 1)
                while (segment < segmentLengths.size - 1 &&
                    segmentStartDistance + segmentLengths[segment] < target
                ) {
                    segmentStartDistance += segmentLengths[segment]
                    segment++
                }
                val segmentLength = segmentLengths[segment]
                val fraction = if (segmentLength <= 0f) {
                    0f
                } else {
                    ((target - segmentStartDistance) / segmentLength).coerceIn(0f, 1f)
                }
                val from = points[segment]
                val to = points[segment + 1]
                result.add(
                    Point(
                        x = from.x + (to.x - from.x) * fraction,
                        y = from.y + (to.y - from.y) * fraction,
                    )
                )
            }
            return result
        }
    }
}
