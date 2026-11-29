package app.banread.library.internal

import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterRole
import java.io.File

internal data class ChapterForResolution(
    val ordinal: Int,
    val title: String,
    val role: ChapterRole,
    val sourceFiles: List<String>,
    val compiledHref: String,
    val blocks: List<ParsedBlock>,
    val blockIdToHtmlIds: Map<String, Set<String>> = emptyMap(),
    val virtualSplitParentOrdinal: Int? = null,
)

internal data class ChapterLinkMeta(
    val ordinal: Int,
    val title: String,
    val role: ChapterRole,
    val sourceFiles: List<String>,
    val virtualSplitParentOrdinal: Int? = null,
)

internal data class ResolvedRefTarget(
    val targetChapterOrdinal: Int,
    val targetBlockId: String,
    val compiledHref: String,
    val noteText: String,
    val markerDisplay: String,
)

internal data class FootnoteResolutionResult(
    val entities: List<FootnoteEntity>,
    val inlineTargetByRefKey: Map<RefLookupKey, ResolvedRefTarget>,
)

internal data class RefLookupKey(
    val sourceOrdinal: Int,
    val sourceBlockId: String,
    val markerKey: String,
    val occurrenceInBlock: Int,
    val listItemIndex: Int = -1,
)

internal object FootnoteResolver {

    private data class DefEntry(
        val chapterOrdinal: Int,
        val blockIndex: Int,
        val compiledHref: String,
        val blockId: String,
        val markerDisplay: String,
        val markerKey: String,
        val noteText: String,
        val headingPath: String,
        val sourceFiles: List<String>,
        val htmlIds: Set<String>,
        val isTranslatorOrBib: Boolean,
    )

    internal data class ChapterCandidateRank(
        val tier: Int,
        val subTier: Int,
        val distance: Int,
        val ordinal: Int,
    ) : Comparable<ChapterCandidateRank> {
        override fun compareTo(other: ChapterCandidateRank): Int {
            if (tier != other.tier) return tier.compareTo(other.tier)
            if (subTier != other.subTier) return subTier.compareTo(other.subTier)
            if (distance != other.distance) return distance.compareTo(other.distance)
            return ordinal.compareTo(other.ordinal)
        }
    }

    internal class ChapterPriorityContext(
        chapters: List<ChapterLinkMeta>,
    ) {
        private val sorted = chapters.sortedBy { it.ordinal }
        private val byOrdinal = sorted.associateBy { it.ordinal }
        private val normalizedSourceFilesByOrdinal = sorted.associate { ch ->
            ch.ordinal to ch.sourceFiles
                .map { File(it).name.lowercase().trim() }
                .filter { it.isNotEmpty() }
                .toSet()
        }
        private val titleBaseByOrdinal = sorted.associate { ch ->
            ch.ordinal to normalizeForMatch(extractLogicalTitleBase(ch.title))
        }
        private val multiChapterSharedFiles: Set<String> = buildSet {
            val chaptersByFile = linkedMapOf<String, MutableList<ChapterLinkMeta>>()
            for (ch in sorted) {
                for (sf in normalizedSourceFilesByOrdinal[ch.ordinal].orEmpty()) {
                    chaptersByFile.getOrPut(sf) { mutableListOf() }.add(ch)
                }
            }
            for ((sf, list) in chaptersByFile) {
                if (list.size > 2) {
                    val distinctParents = list.mapNotNull { it.virtualSplitParentOrdinal }.toSet()
                    val distinctTitleBases = list.mapNotNull {
                        titleBaseByOrdinal[it.ordinal]?.takeIf { b -> b.isNotEmpty() }
                    }.toSet()
                    if (distinctParents.size != 1 && distinctTitleBases.size >= 2) {
                        add(sf)
                    }
                }
            }
        }
        private val followingNotesCache = mutableMapOf<Int, Set<Int>>()

        fun isSameLogicalSource(sourceOrdinal: Int, targetOrdinal: Int): Boolean {
            if (sourceOrdinal == targetOrdinal) return true
            val src = byOrdinal[sourceOrdinal] ?: return false
            val tgt = byOrdinal[targetOrdinal] ?: return false

            if (src.virtualSplitParentOrdinal != null || tgt.virtualSplitParentOrdinal != null) {
                if (src.virtualSplitParentOrdinal != null &&
                    src.virtualSplitParentOrdinal == tgt.virtualSplitParentOrdinal
                ) {
                    return true
                }
                val srcBase = titleBaseByOrdinal[sourceOrdinal].orEmpty()
                val tgtBase = titleBaseByOrdinal[targetOrdinal].orEmpty()
                if (srcBase.isNotEmpty() && srcBase == tgtBase) {
                    return true
                }
                return false
            }

            val srcBase = titleBaseByOrdinal[sourceOrdinal].orEmpty()
            val tgtBase = titleBaseByOrdinal[targetOrdinal].orEmpty()
            if (srcBase.isNotEmpty() && srcBase == tgtBase) {
                return true
            }

            val srcFiles = normalizedSourceFilesByOrdinal[sourceOrdinal].orEmpty()
            val tgtFiles = normalizedSourceFilesByOrdinal[targetOrdinal].orEmpty()
            return srcFiles.any { it in tgtFiles && it !in multiChapterSharedFiles }
        }

        private fun immediateFollowingNotesOrdinals(sourceOrdinal: Int): Set<Int> =
            followingNotesCache.getOrPut(sourceOrdinal) {
                val out = linkedSetOf<Int>()
                for (ch in sorted) {
                    if (ch.ordinal <= sourceOrdinal) continue
                    if (isSameLogicalSource(sourceOrdinal, ch.ordinal)) continue
                    if (ch.role == ChapterRole.NOTES) {
                        out += ch.ordinal
                    } else if (ch.role == ChapterRole.BODY) {
                        break
                    }
                }
                out
            }

        fun rankForTarget(
            sourceOrdinal: Int,
            targetOrdinal: Int,
            targetHeadingHint: String = "",
        ): ChapterCandidateRank {
            if (targetOrdinal == sourceOrdinal) {
                return ChapterCandidateRank(tier = 0, subTier = 0, distance = 0, ordinal = targetOrdinal)
            }
            val src = byOrdinal[sourceOrdinal]
            val tgt = byOrdinal[targetOrdinal]

            if (isSameLogicalSource(sourceOrdinal, targetOrdinal)) {
                val isForward = targetOrdinal >= sourceOrdinal
                val isNote = tgt != null && isNoteChapterOrSlice(tgt.role, tgt.title)
                val subTier = when {
                    isForward && isNote -> 0
                    isForward -> 1
                    isNote -> 2
                    else -> 3
                }
                return ChapterCandidateRank(
                    tier = 1,
                    subTier = subTier,
                    distance = kotlin.math.abs(targetOrdinal - sourceOrdinal),
                    ordinal = targetOrdinal,
                )
            }

            if (targetOrdinal in immediateFollowingNotesOrdinals(sourceOrdinal)) {
                return ChapterCandidateRank(
                    tier = 2,
                    subTier = 0,
                    distance = targetOrdinal - sourceOrdinal,
                    ordinal = targetOrdinal,
                )
            }

            val srcTitleNorm = normalizeForMatch(src?.title.orEmpty())
            val tgtTitleNorm = normalizeForMatch(tgt?.title.orEmpty())
            val headingNorm = normalizeForMatch(targetHeadingHint)
            val headingMatch = srcTitleNorm.isNotEmpty() && (
                (headingNorm.isNotEmpty() && (srcTitleNorm in headingNorm || headingNorm in srcTitleNorm)) ||
                    (tgtTitleNorm.isNotEmpty() && (srcTitleNorm in tgtTitleNorm || tgtTitleNorm in srcTitleNorm))
                )

            if (tgt?.role == ChapterRole.NOTES) {
                return ChapterCandidateRank(
                    tier = 3,
                    subTier = if (headingMatch) 0 else 1,
                    distance = kotlin.math.abs(targetOrdinal - sourceOrdinal),
                    ordinal = targetOrdinal,
                )
            }

            return ChapterCandidateRank(
                tier = 4,
                subTier = if (headingMatch) 0 else 1,
                distance = targetOrdinal,
                ordinal = targetOrdinal,
            )
        }
    }

    fun buildPriorityContext(chapters: List<ChapterLinkMeta>): ChapterPriorityContext =
        ChapterPriorityContext(chapters)

    internal fun extractLogicalTitleBase(title: String): String {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return ""
        val beforeDot = trimmed.substringBefore(" · ").trim()
        val withoutSectionSuffix = beforeDot
            .replace(SECTION_SUFFIX_RE, "")
            .trim()
        return if (withoutSectionSuffix == "正文") "" else withoutSectionSuffix
    }

    internal fun isNoteChapterOrSlice(role: ChapterRole, title: String): Boolean {
        if (role == ChapterRole.NOTES) return true
        val trimmed = title.trim()
        if (RoleAndSplit.isNoteChapterTitle(trimmed)) return true
        val suffix = trimmed.substringAfter(" · ", "").trim()
        if (suffix.isNotEmpty() && RoleAndSplit.isNoteChapterTitle(suffix)) return true
        return TRAILING_NOTE_MARKER_RE.containsMatchIn(trimmed)
    }

    private fun normalizeForMatch(raw: String): String =
        raw.replace(NON_MATCH_CHAR_RE, "").lowercase()

    private val SECTION_SUFFIX_RE = Regex("""[（(]\s*第\s*\d+\s*节\s*[）)]\s*$""")
    private val TRAILING_NOTE_MARKER_RE = Regex(
        """(?:【\s*注\s*释\s*】|\[注\s*释\]|注\s*释|註\s*釋|脚\s*注|尾\s*注|notes|footnotes|endnotes)\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val NON_MATCH_CHAR_RE = Regex("""[\s\p{Punct}]+""")

    fun resolveAll(
        workId: String,
        chapters: List<ChapterForResolution>,
    ): FootnoteResolutionResult {
        val priorityContext = ChapterPriorityContext(
            chapters.map { ch ->
                ChapterLinkMeta(
                    ordinal = ch.ordinal,
                    title = ch.title,
                    role = ch.role,
                    sourceFiles = ch.sourceFiles,
                    virtualSplitParentOrdinal = ch.virtualSplitParentOrdinal,
                )
            },
        )
        val defsByChapterAndKey = mutableMapOf<Pair<Int, String>, MutableList<DefEntry>>()
        val defsByFileAndFragment = mutableMapOf<Pair<String, String>, DefEntry>()
        val defsByFileAndKey = mutableMapOf<Pair<String, String>, MutableList<DefEntry>>()
        val allDefsByKey = mutableMapOf<String, MutableList<DefEntry>>()

        for (ch in chapters) {
            val fileNames = ch.sourceFiles.map { File(it).name.lowercase() } +
                listOf(File(ch.compiledHref).name.lowercase())
            for (blk in ch.blocks) {
                val htmlIds = ch.blockIdToHtmlIds[blk.id].orEmpty()
                if (blk.kind == MarkdownBlockKind.FOOTNOTE && blk.fnMarkerKey.isNotEmpty()) {
                    val isBoilerplate = MarkdownBlockParser.isTranslatorOrBibNote(
                        marker = blk.fnMarkerDisplay,
                        noteText = blk.cleanText,
                        headingPath = blk.headingPath,
                    )
                    val entry = DefEntry(
                        chapterOrdinal = ch.ordinal,
                        blockIndex = blk.blockIndex,
                        compiledHref = ch.compiledHref,
                        blockId = blk.id,
                        markerDisplay = blk.fnMarkerDisplay.ifEmpty { blk.fnMarkerKey },
                        markerKey = blk.fnMarkerKey,
                        noteText = blk.cleanText,
                        headingPath = blk.headingPath,
                        sourceFiles = ch.sourceFiles,
                        htmlIds = htmlIds,
                        isTranslatorOrBib = isBoilerplate,
                    )
                    for (altKey in MarkdownBlockParser.markerAltKeys(blk.fnMarkerKey)) {
                        defsByChapterAndKey.getOrPut(ch.ordinal to altKey) { mutableListOf() }.add(entry)
                        allDefsByKey.getOrPut(altKey) { mutableListOf() }.add(entry)
                        for (fname in fileNames) {
                            if (fname.isNotEmpty()) {
                                defsByFileAndKey.getOrPut(fname to altKey) { mutableListOf() }.add(entry)
                            }
                        }
                    }
                    for (fname in fileNames) {
                        if (fname.isNotEmpty()) {
                            for (hid in htmlIds) {
                                defsByFileAndFragment[fname to hid] = entry
                            }
                        }
                    }
                } else if (htmlIds.isNotEmpty()) {
                    val entry = DefEntry(
                        chapterOrdinal = ch.ordinal,
                        blockIndex = blk.blockIndex,
                        compiledHref = ch.compiledHref,
                        blockId = blk.id,
                        markerDisplay = "",
                        markerKey = "",
                        noteText = blk.cleanText,
                        headingPath = blk.headingPath,
                        sourceFiles = ch.sourceFiles,
                        htmlIds = htmlIds,
                        isTranslatorOrBib = MarkdownBlockParser.isTranslatorOrBibNote("", blk.cleanText, blk.headingPath),
                    )
                    for (fname in fileNames) {
                        if (fname.isNotEmpty()) {
                            for (hid in htmlIds) {
                                defsByFileAndFragment[fname to hid] = entry
                            }
                        }
                    }
                }
            }
        }

        val entities = mutableListOf<FootnoteEntity>()
        val targetMap = linkedMapOf<RefLookupKey, ResolvedRefTarget>()
        val usedIds = hashSetOf<String>()

        for (ch in chapters) {
            val chFileNames = ch.sourceFiles.map { File(it).name.lowercase() } +
                listOf(File(ch.compiledHref).name.lowercase())

            fun resolveRefList(
                blkId: String,
                blkIndex: Int,
                refs: List<InlineFnRef>,
                listItemIndex: Int,
            ) {
                val perMarkerCounter = mutableMapOf<String, Int>()
                for (ref in refs) {
                    val occ = perMarkerCounter.getOrDefault(ref.markerKey, 0)
                    perMarkerCounter[ref.markerKey] = occ + 1

                    val resolved = findTarget(
                        sourceOrdinal = ch.ordinal,
                        sourceBlockIndex = blkIndex,
                        sourceFileNames = chFileNames,
                        ref = ref,
                        priorityContext = priorityContext,
                        defsByChapterAndKey = defsByChapterAndKey,
                        defsByFileAndFragment = defsByFileAndFragment,
                        defsByFileAndKey = defsByFileAndKey,
                        allDefsByKey = allDefsByKey,
                    ) ?: continue

                    val lookupKey = RefLookupKey(ch.ordinal, blkId, ref.markerKey, occ, listItemIndex)
                    targetMap[lookupKey] = ResolvedRefTarget(
                        targetChapterOrdinal = resolved.chapterOrdinal,
                        targetBlockId = resolved.blockId,
                        compiledHref = if (resolved.chapterOrdinal == ch.ordinal) {
                            "#${resolved.blockId}"
                        } else {
                            "${ChapterOrdinal(resolved.chapterOrdinal).let { "ch_${it.twoDigit()}.xhtml" }}#${resolved.blockId}"
                        },
                        noteText = resolved.noteText,
                        markerDisplay = ref.markerDisplay,
                    )

                    val baseId = "fn_ch${ChapterOrdinal(ch.ordinal).twoDigit()}_${blkId}_${ref.markerKey}"
                    var fnId = baseId
                    var suffix = 2
                    while (!usedIds.add(fnId)) {
                        fnId = "${baseId}_$suffix"
                        suffix++
                    }

                    entities += FootnoteEntity(
                        workId = workId,
                        footnoteId = fnId,
                        sourceChapterOrdinal = ch.ordinal,
                        sourceBlockId = blkId,
                        marker = ref.markerDisplay,
                        targetChapterOrdinal = resolved.chapterOrdinal,
                        targetBlockId = resolved.blockId,
                        noteText = resolved.noteText,
                        isTranslatorOrBib = resolved.isTranslatorOrBib,
                    )
                }
            }

            for (blk in ch.blocks) {
                if (blk.listItemRefs.isNotEmpty()) {
                    blk.listItemRefs.forEachIndexed { itemIdx, itemRefs ->
                        if (itemRefs.isNotEmpty()) {
                            resolveRefList(blk.id, blk.blockIndex, itemRefs, listItemIndex = itemIdx)
                        }
                    }
                } else if (blk.fnRefs.isNotEmpty()) {
                    resolveRefList(blk.id, blk.blockIndex, blk.fnRefs, listItemIndex = -1)
                }
            }
        }

        return FootnoteResolutionResult(
            entities = entities,
            inlineTargetByRefKey = targetMap,
        )
    }

    private fun findTarget(
        sourceOrdinal: Int,
        sourceBlockIndex: Int,
        sourceFileNames: List<String>,
        ref: InlineFnRef,
        priorityContext: ChapterPriorityContext,
        defsByChapterAndKey: Map<Pair<Int, String>, List<DefEntry>>,
        defsByFileAndFragment: Map<Pair<String, String>, DefEntry>,
        defsByFileAndKey: Map<Pair<String, String>, List<DefEntry>>,
        allDefsByKey: Map<String, List<DefEntry>>,
    ): DefEntry? {
        val targetFile = ref.targetFile.lowercase()
        val fragment = ref.targetFragment

        if (targetFile.isNotEmpty() && fragment.isNotEmpty()) {
            defsByFileAndFragment[targetFile to fragment]?.let { return it }
        }
        if (targetFile.isEmpty() && fragment.isNotEmpty()) {
            for (fname in sourceFileNames) {
                defsByFileAndFragment[fname to fragment]?.let { return it }
            }
        }
        val altKeys = MarkdownBlockParser.markerAltKeys(ref.markerKey)
        for (altKey in altKeys) {
            val localPool = defsByChapterAndKey[sourceOrdinal to altKey]
            if (!localPool.isNullOrEmpty()) {
                val after = localPool.filter { it.blockIndex > sourceBlockIndex }
                return if (after.isNotEmpty()) {
                    after.minBy { it.blockIndex - sourceBlockIndex }
                } else {
                    localPool.minBy { kotlin.math.abs(it.blockIndex - sourceBlockIndex) }
                }
            }
        }

        if (targetFile.isNotEmpty()) {
            for (altKey in altKeys) {
                val candidates = defsByFileAndKey[targetFile to altKey]
                if (!candidates.isNullOrEmpty()) {
                    return pickBestCandidate(candidates, sourceOrdinal, priorityContext)
                }
            }
        }

        val allCandidates = altKeys.flatMap { allDefsByKey[it].orEmpty() }
        if (allCandidates.isNotEmpty()) {
            return pickBestCandidate(allCandidates, sourceOrdinal, priorityContext)
        }

        return null
    }

    private fun pickBestCandidate(
        candidates: List<DefEntry>,
        sourceOrdinal: Int,
        priorityContext: ChapterPriorityContext,
    ): DefEntry {
        if (candidates.size == 1) return candidates.first()
        return candidates.minWith(
            compareBy<DefEntry> { entry ->
                priorityContext.rankForTarget(sourceOrdinal, entry.chapterOrdinal, entry.headingPath)
            }.thenBy { it.blockIndex },
        )
    }
}
