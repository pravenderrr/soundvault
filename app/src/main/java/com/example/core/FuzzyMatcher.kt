package com.example.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Computes consistent 0..100 fuzzy match confidence scores between target track metadata
 * and stream candidates from JioSaavn, YouTube Music, or SoundCloud.
 */
object FuzzyMatcher {

    fun scoreTrackMatch(
        targetTitle: String,
        targetArtists: List<String>,
        targetDurationSec: Int,
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationSec: Int
    ): Int {
        val normTargetTitle = normalize(targetTitle)
        val normCandidateTitle = normalize(candidateTitle)
        val normTargetArtist = normalize(targetArtists.joinToString(" "))
        val normCandidateArtist = normalize(candidateArtist)

        val titleScore = tokenSortRatio(normTargetTitle, normCandidateTitle)
        val artistScore = if (normTargetArtist.isBlank() || normCandidateArtist.isBlank()) {
            60
        } else {
            val bestSingleArtist = targetArtists
                .map { tokenSortRatio(normalize(it), normCandidateArtist) }
                .maxOrNull() ?: 0
            max(tokenSortRatio(normTargetArtist, normCandidateArtist), bestSingleArtist)
        }

        val durationScore = if (targetDurationSec > 0 && candidateDurationSec > 0) {
            val diff = abs(targetDurationSec - candidateDurationSec)
            when {
                diff <= 2 -> 100
                diff <= 5 -> 90
                diff <= 10 -> 75
                diff <= 20 -> 50
                diff <= 35 -> 25
                else -> 5
            }
        } else {
            70
        }

        // Penalize mismatched live/remix/karaoke unless requested by target
        val penaltyWords = listOf("karaoke", "instrumental", "8d", "slowed", "reverb", "cover", "live")
        val penalty = penaltyWords.sumOf { word ->
            val inTarget = normTargetTitle.contains(word)
            val inCandidate = normCandidateTitle.contains(word)
            if (inCandidate && !inTarget) 10 else 0
        }

        val weighted = (titleScore * 0.50) + (artistScore * 0.30) + (durationScore * 0.20)
        return (weighted - penalty).toInt().coerceIn(0, 100)
    }

    fun tokenSortRatio(a: String, b: String): Int {
        if (a.isBlank() && b.isBlank()) return 100
        if (a.isBlank() || b.isBlank()) return 0
        if (a == b) return 100
        val sortedA = a.split(' ').filter { it.isNotBlank() }.sorted().joinToString(" ")
        val sortedB = b.split(' ').filter { it.isNotBlank() }.sorted().joinToString(" ")
        val directRatio = similarityPercent(sortedA, sortedB)
        val containmentBonus = if (sortedB.contains(sortedA) || sortedA.contains(sortedB)) 85 else 0
        return max(directRatio, containmentBonus).coerceIn(0, 100)
    }

    private fun similarityPercent(s1: String, s2: String): Int {
        val maxLen = max(s1.length, s2.length)
        if (maxLen == 0) return 100
        val dist = levenshtein(s1, s2)
        return (((maxLen - dist).toDouble() / maxLen) * 100.0).toInt().coerceIn(0, 100)
    }

    private fun levenshtein(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        val prev = IntArray(n + 1) { it }
        val curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    curr[j - 1] + 1,
                    prev[j] + 1,
                    prev[j - 1] + cost
                )
            }
            System.arraycopy(curr, 0, prev, 0, n + 1)
        }
        return prev[n]
    }

    fun normalize(raw: String): String {
        return raw
            .lowercase(Locale.ROOT)
            .replace(Regex("\\([^)]*feat[^)]*\\)|\\[[^]]*feat[^]]*]"), " ")
            .replace(Regex("\\(official[^)]*\\)|\\[official[^]]*]"), " ")
            .replace(Regex("\\(audio\\)|\\[audio]|\\(lyrics?\\)|\\[lyrics?]"), " ")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
