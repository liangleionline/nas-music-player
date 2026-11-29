// SPDX-License-Identifier: GPL-3.0-only
// Auto-fetch orchestration is derived from LDDC, commit 1ffa0e25426e654376e5d55d854b135ae601f43b.
// 移植自 github.com/liangleionline/fn-music-tv core/lyrics（GPL-3.0），包名适配本项目。
package com.lianglei.nasmusic.lyrics

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull

class LyricsMatchCoordinator(
    sources: List<LyricsSource>,
    private val policy: LyricsMatchPolicy = LyricsMatchPolicy(),
    private val sourceTimeoutMs: Long = 1_800L,
    // 两阶段整体预算：搜索/抓取各自最多等待这么久，超时取已完成源的结果，避免单个慢源把首屏拖到约 9s（v1.5.44）
    private val searchStageTimeoutMs: Long = 2_000L,
    private val fetchStageTimeoutMs: Long = 3_000L,
    private val scorer: LyricsCandidateScorer = LyricsCandidateScorer(policy),
) {
    private val sources = sources.distinctBy(LyricsSource::id)

    suspend fun match(request: LyricsMatchRequest): LyricsMatchResult {
        if (request.title.isBlank() || sources.isEmpty()) return LyricsMatchResult.NotFound
        val collected = collectMatches(request)
        val matches = collected.matches
        if (matches.isNotEmpty()) {
            val selected = matches.sortedWith(contentComparator()).first()
            return LyricsMatchResult.Found(selected.toMatchedLyrics())
        }
        return classifyFailure(collected.searchOutcomes, collected.fetchOutcomes)
    }

    /**
     * 一次并行抓取所有来源，返回每个来源质量最优的一条匹配（按整体质量排序）。
     * 供播放页“手动选择歌词来源”使用；[match] 仍只返回全局最佳一条，行为不变。
     */
    suspend fun matchAll(request: LyricsMatchRequest): List<MatchedLyrics> {
        if (request.title.isBlank() || sources.isEmpty()) return emptyList()
        val collected = collectMatches(request)
        return collected.matches
            .groupBy { it.scored.candidate.source }
            .mapNotNull { (_, sourceMatches) -> sourceMatches.sortedWith(contentComparator()).firstOrNull() }
            .sortedWith(contentComparator())
            .map { it.toMatchedLyrics() }
    }

    private suspend fun collectMatches(request: LyricsMatchRequest): AllMatches = supervisorScope {
        val primaryKeyword = buildList {
            request.artists.filter(String::isNotBlank).joinToString(" / ").takeIf(String::isNotBlank)?.let(::add)
            add(request.title)
        }.joinToString(" - ")
        val searchDefs = sources.map { source ->
            async { searchSource(source, primaryKeyword, request) }
        }
        // 搜索阶段整体预算：超时后只保留已完成源并取消仍在跑的慢源，避免 awaitAll 等满最慢源的两次搜索超时
        val searchOutcomes = withTimeoutOrNull(searchStageTimeoutMs) { searchDefs.awaitAll() }
            ?: searchDefs.mapIndexed { i, d ->
                val done = if (d.isCompleted && !d.isCancelled) runCatching { d.getCompleted() }.getOrNull() else null
                if (done == null) d.cancel()
                done ?: SearchOutcome(sources[i], emptyList())
            }
        val ranked = scorer.score(request, searchOutcomes.flatMap(SearchOutcome::candidates))
        val fetchDefs = sources.map { source ->
            val sourceCandidates = ranked.asSequence()
                .filter { it.candidate.source == source.id }
                .sortedWith(
                    compareByDescending<ScoredLyricsCandidate>(ScoredLyricsCandidate::metadataScore)
                        .thenByDescending(ScoredLyricsCandidate::consensusCount)
                        .thenBy { it.candidate.remoteId },
                )
                .take(MAX_FETCH_ATTEMPTS_PER_SOURCE)
                .toList()
            async { fetchSource(source, sourceCandidates, request) }
        }
        // 抓取阶段整体预算：每源最多串行抓 N 个候选，慢源超时后用已完成结果，不拖垮全局首屏
        val fetchOutcomes = withTimeoutOrNull(fetchStageTimeoutMs) { fetchDefs.awaitAll() }
            ?: fetchDefs.mapIndexed { i, d ->
                val done = if (d.isCompleted && !d.isCancelled) runCatching { d.getCompleted() }.getOrNull() else null
                if (done == null) d.cancel()
                done ?: FetchOutcome()
            }

        AllMatches(
            matches = fetchOutcomes.flatMap(FetchOutcome::matches),
            searchOutcomes = searchOutcomes,
            fetchOutcomes = fetchOutcomes,
        )
    }

    private fun ProviderMatch.toMatchedLyrics(): MatchedLyrics = MatchedLyrics(
        source = scored.candidate.source,
        candidate = scored.candidate,
        score = scored.score,
        lyrics = lyrics,
        quality = content.quality,
    )

    private data class AllMatches(
        val matches: List<ProviderMatch>,
        val searchOutcomes: List<SearchOutcome>,
        val fetchOutcomes: List<FetchOutcome>,
    )

    private suspend fun searchSource(
        source: LyricsSource,
        primaryKeyword: String,
        request: LyricsMatchRequest,
    ): SearchOutcome = try {
        val primaryCandidates = search(source, primaryKeyword, request)
        val candidates = if (
            primaryKeyword != request.title &&
            scorer.score(request, primaryCandidates).isEmpty()
        ) {
            (primaryCandidates + search(source, request.title, request))
                .distinctBy { it.source to it.remoteId }
        } else {
            primaryCandidates
        }
        SearchOutcome(source, candidates)
    } catch (cause: CancellationException) {
        throw cause
    } catch (cause: Throwable) {
        SearchOutcome(source, emptyList(), cause.toFailureKind())
    }

    private suspend fun fetchSource(
        source: LyricsSource,
        candidates: List<ScoredLyricsCandidate>,
        request: LyricsMatchRequest,
    ): FetchOutcome {
        if (candidates.isEmpty()) return FetchOutcome()

        var failure: FailureKind? = null
        val matches = mutableListOf<ProviderMatch>()
        candidates.forEach { scored ->
            try {
                val lyrics = withTimeoutOrNull(sourceTimeoutMs) { source.fetch(scored.candidate) }
                    ?: throw LyricsTransportException("${source.id} lyrics timed out")
                if (!lyrics.usable()) {
                    failure = FailureKind.InvalidResponse
                    return@forEach
                }
                val rawContent = evaluate(lyrics)
                val durationDeltaMs = knownDurationDelta(request.durationMs, scored.candidate.durationMs)
                val wordEligible = durationDeltaMs != null &&
                    durationDeltaMs <= policy.maximumWordTimingDeltaMs &&
                    rawContent.wordCoverage > 0.0
                val eligibleLyrics = if (wordEligible) lyrics else lyrics.flattenWords()
                matches += ProviderMatch(
                    scored = scored,
                    lyrics = eligibleLyrics,
                    content = evaluate(eligibleLyrics),
                    durationDeltaMs = durationDeltaMs,
                    wordEligible = wordEligible,
                )
            } catch (cause: CancellationException) {
                throw cause
            } catch (cause: Throwable) {
                failure = failure.combine(cause.toFailureKind())
            }
        }
        return FetchOutcome(
            matches = matches,
            failure = failure ?: if (matches.isEmpty()) FailureKind.InvalidResponse else null,
        )
    }

    private fun contentComparator(): Comparator<ProviderMatch> =
        compareByDescending<ProviderMatch> { it.content.translationCoverage > 0.0 }
            .thenByDescending { it.content.translationCoverage }
            .thenByDescending { it.wordEligible }
            .thenBy { it.durationDeltaMs ?: Long.MAX_VALUE }
            .thenBy { sourceOrderIndex(it.scored.candidate.source) }
            .thenBy { it.scored.candidate.remoteId }

    private fun evaluate(lyrics: RawLyrics): ContentProjection {
        val lines = lyrics.lines.filter { it.text.isNotBlank() }
        if (lines.isEmpty()) return ContentProjection(LyricsContentQuality.Basic, 0.0, 0.0, 0)
        val wordLines = lines.count { it.words.size >= 2 }
        val translatedLines = lines.count { !it.translation.isNullOrBlank() }
        val quality = when {
            wordLines > 0 -> LyricsContentQuality.WordTimed
            translatedLines > 0 -> LyricsContentQuality.Translated
            else -> LyricsContentQuality.Basic
        }
        return ContentProjection(
            quality = quality,
            wordCoverage = wordLines.toDouble() / lines.size,
            translationCoverage = translatedLines.toDouble() / lines.size,
            lineCount = lines.size,
        )
    }

    private fun knownDurationDelta(left: Long?, right: Long?): Long? =
        if (left != null && left > 0L && right != null && right > 0L) {
            kotlin.math.abs(left - right)
        } else {
            null
        }

    private fun classifyFailure(
        searchOutcomes: List<SearchOutcome>,
        fetchOutcomes: List<FetchOutcome>,
    ): LyricsMatchResult {
        val failures = searchOutcomes.mapNotNull(SearchOutcome::failure) +
            fetchOutcomes.mapNotNull(FetchOutcome::failure)
        return when {
            FailureKind.InvalidResponse in failures -> LyricsMatchResult.InvalidResponse
            FailureKind.NetworkFailure in failures -> LyricsMatchResult.NetworkFailure
            else -> LyricsMatchResult.NotFound
        }
    }

    private fun sourceOrderIndex(source: LyricsSourceId): Int =
        policy.sourceOrder.indexOf(source).takeIf { it >= 0 } ?: Int.MAX_VALUE

    private suspend fun search(
        source: LyricsSource,
        keyword: String,
        request: LyricsMatchRequest,
    ): List<LyricsCandidate> = withTimeoutOrNull(sourceTimeoutMs) {
        source.search(LyricsSearchQuery(keyword, request))
    } ?: throw LyricsTransportException("${source.id} search timed out")

    private fun Throwable.toFailureKind(): FailureKind =
        if (this is LyricsTransportException) FailureKind.NetworkFailure else FailureKind.InvalidResponse

    private fun FailureKind?.combine(other: FailureKind): FailureKind = when {
        this == FailureKind.InvalidResponse || other == FailureKind.InvalidResponse -> FailureKind.InvalidResponse
        else -> other
    }

    private data class SearchOutcome(
        val source: LyricsSource,
        val candidates: List<LyricsCandidate>,
        val failure: FailureKind? = null,
    )

    private data class FetchOutcome(
        val matches: List<ProviderMatch> = emptyList(),
        val failure: FailureKind? = null,
    )

    private data class ProviderMatch(
        val scored: ScoredLyricsCandidate,
        val lyrics: RawLyrics,
        val content: ContentProjection,
        val durationDeltaMs: Long?,
        val wordEligible: Boolean,
    )

    private data class ContentProjection(
        val quality: LyricsContentQuality,
        val wordCoverage: Double,
        val translationCoverage: Double,
        val lineCount: Int,
    )

    private enum class FailureKind { NetworkFailure, InvalidResponse }

    private companion object {
        const val MAX_FETCH_ATTEMPTS_PER_SOURCE = 3
    }
}
