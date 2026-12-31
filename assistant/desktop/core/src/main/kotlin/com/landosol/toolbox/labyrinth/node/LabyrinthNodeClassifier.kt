package com.landosol.toolbox.labyrinth.node

import com.landosol.toolbox.labyrinth.vision.EntryPixelRect
import com.landosol.toolbox.labyrinth.vision.GradientTemplateMatcher
import com.landosol.toolbox.labyrinth.vision.LabyrinthEntryTemplateSet
import com.landosol.toolbox.vision.PixelImage
import kotlinx.serialization.Serializable
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 节点分类结果
 */
@Serializable
data class NodeClassification(
    val column: Int,
    val row: Int,
    val blockType: Int,
    val confidence: Double,
    val isClickable: Boolean,
    val screenRect: EntryPixelRect? = null,
    val templateId: String? = null,
    /** Local cyan activation evidence used by regular reachable nodes. */
    val cyanGlowScore: Double = 0.0,
    /** Share of sampled rows that contain a cyan frame segment, used to reject route lines. */
    val cyanGlowRowCoverage: Double = 0.0,
    /** Local magenta/purple activation evidence used by reachable EX nodes. */
    val purpleGlowScore: Double = 0.0,
    /** Share of upper side-frame rows containing bright magenta pixels. */
    val purpleGlowRowCoverage: Double = 0.0,
    /** Bright-magenta ratio in the upper left/right frame rails. */
    val purpleGlowSideScore: Double = 0.0,
    /** Bright-magenta ratio in the lower EX platform/label band. */
    val purpleGlowLowerScore: Double = 0.0,
    /** Stable lower-platform RGB evidence used to reject scenery/HUD gradient lookalikes. */
    val colorRoiScore: Double = 0.0,
    /** Structural similarity is not a probability of the assigned semantic type. */
    val typeConfidence: Double = confidence,
)

/** Translation-tolerant color features from the node icon and its lower activation frame. */
internal data class ActiveNodeColorEvidence(
    val cyanRatio: Double,
    val darkRatio: Double,
    val redRatio: Double,
    val magentaRatio: Double,
    val yellowRatio: Double,
    val greenRatio: Double,
    val lowerMagentaRatio: Double,
)

internal data class ActiveNodeTypeEvidence(
    val blockType: Int,
    val confidence: Double,
)

/**
 * Extract semantic colors from a small central icon ROI instead of the animated map background.
 * The lower band is sampled separately because EX has a purple frame/label while LINK can place
 * its pink statue lower in a slightly shifted search crop.
 */
internal fun activeNodeColorEvidence(
    frame: PixelImage,
    rect: EntryPixelRect,
): ActiveNodeColorEvidence? {
    if (rect.width < 10 || rect.height < 10) return null
    var centralSamples = 0
    var cyan = 0
    var dark = 0
    var red = 0
    var magenta = 0
    var yellow = 0
    var green = 0
    var y = rect.top + rect.height * ACTIVE_ICON_ROI_TOP_PERCENT / 100
    val centralBottom = rect.top + rect.height * ACTIVE_ICON_ROI_BOTTOM_PERCENT / 100
    while (y < centralBottom) {
        var x = rect.left + rect.width * ACTIVE_ICON_ROI_LEFT_PERCENT / 100
        val centralRight = rect.left + rect.width * ACTIVE_ICON_ROI_RIGHT_PERCENT / 100
        while (x < centralRight) {
            val color = frame[x, y]
            val r = color ushr 16 and 0xff
            val g = color ushr 8 and 0xff
            val b = color and 0xff
            val maxChannel = maxOf(r, g, b)
            if (b >= 150 && g >= 110 && b - r >= 35) cyan++
            if (maxChannel < 95) dark++
            if (r >= 100 && r - g >= 30 && r - b >= 10) red++
            if (r >= 140 && b >= 90 && r - g >= 45 && b - g >= 10) magenta++
            if (r >= 140 && g >= 100 && b < 110 && r - b >= 60) yellow++
            if (g >= 90 && g - r >= 20 && g - b >= -30) green++
            centralSamples++
            x += ACTIVE_COLOR_SAMPLE_STEP
        }
        y += ACTIVE_COLOR_SAMPLE_STEP
    }
    if (centralSamples < ACTIVE_COLOR_MIN_SAMPLES) return null

    var lowerSamples = 0
    var lowerMagenta = 0
    y = rect.top + rect.height * ACTIVE_LOWER_ROI_TOP_PERCENT / 100
    val lowerBottom = rect.top + rect.height * ACTIVE_LOWER_ROI_BOTTOM_PERCENT / 100
    while (y < lowerBottom) {
        var x = rect.left + rect.width * ACTIVE_LOWER_ROI_LEFT_PERCENT / 100
        val lowerRight = rect.left + rect.width * ACTIVE_LOWER_ROI_RIGHT_PERCENT / 100
        while (x < lowerRight) {
            val color = frame[x, y]
            val r = color ushr 16 and 0xff
            val g = color ushr 8 and 0xff
            val b = color and 0xff
            if (r >= 140 && b >= 90 && r - g >= 45 && b - g >= 10) lowerMagenta++
            lowerSamples++
            x += ACTIVE_COLOR_SAMPLE_STEP
        }
        y += ACTIVE_COLOR_SAMPLE_STEP
    }
    if (lowerSamples < ACTIVE_COLOR_MIN_SAMPLES) return null

    return ActiveNodeColorEvidence(
        cyanRatio = cyan.toDouble() / centralSamples,
        darkRatio = dark.toDouble() / centralSamples,
        redRatio = red.toDouble() / centralSamples,
        magentaRatio = magenta.toDouble() / centralSamples,
        yellowRatio = yellow.toDouble() / centralSamples,
        greenRatio = green.toDouble() / centralSamples,
        lowerMagentaRatio = lowerMagenta.toDouble() / lowerSamples,
    )
}

/** Infer only strongly separated active node types; ambiguous crops stay on the template path. */
internal fun inferActiveNodeType(evidence: ActiveNodeColorEvidence): ActiveNodeTypeEvidence? {
    val typeAndStrength = when {
        evidence.lowerMagentaRatio >= 0.20 &&
            evidence.magentaRatio >= 0.10 &&
            evidence.redRatio >= 0.08 -> LabyrinthNodeTypes.EX_BATTLE to maxOf(
            evidence.lowerMagentaRatio,
            evidence.magentaRatio + evidence.redRatio,
        )

        // The pink statue can fill the entire icon ROI; its cyan pedestal is below that ROI.
        // Require a non-magenta lower frame to separate it from a purple EX platform.
        evidence.magentaRatio >= 0.30 && evidence.lowerMagentaRatio < 0.15 ->
            LabyrinthNodeTypes.LINK to evidence.magentaRatio

        evidence.greenRatio >= 0.30 && evidence.greenRatio > evidence.magentaRatio * 2 ->
            LabyrinthNodeTypes.SHOP to evidence.greenRatio

        evidence.lowerMagentaRatio >= 0.20 ->
            LabyrinthNodeTypes.LINK to evidence.lowerMagentaRatio

        evidence.magentaRatio >= 0.12 && evidence.cyanRatio >= 0.10 ->
            LabyrinthNodeTypes.LINK to maxOf(evidence.magentaRatio, evidence.cyanRatio)

        evidence.yellowRatio >= 0.10 ->
            LabyrinthNodeTypes.EVENT to evidence.yellowRatio

        evidence.cyanRatio >= 0.30 && evidence.darkRatio < 0.15 ->
            LabyrinthNodeTypes.RELIC to evidence.cyanRatio

        evidence.darkRatio >= 0.15 && evidence.redRatio >= 0.015 ->
            LabyrinthNodeTypes.NORMAL_BATTLE to maxOf(evidence.darkRatio, evidence.redRatio * 2.0)

        else -> return null
    }
    return ActiveNodeTypeEvidence(
        blockType = typeAndStrength.first,
        confidence = (ACTIVE_TYPE_CONFIDENCE_BASE + typeAndStrength.second)
            .coerceAtMost(ACTIVE_TYPE_MAX_CONFIDENCE),
    )
}

/**
 * Compare only the stable lower node platform/label ROI in full RGB.
 *
 * The broad gradient matcher intentionally ignores color so animated map backgrounds do not hurt
 * node recognition, but that also lets rocks, HUD bars and bottom controls resemble LINK/EVENT
 * outlines. Node platforms retain their color in the middle 30%-78% band. Stopping before the
 * bottom of the crop is important because several legacy "bottom" templates contain the fixed
 * retreat/return buttons below the node; comparing those pixels would validate the HUD instead of
 * the node. Transparent template pixels are excluded.
 */
internal fun stableNodeColorRoiScore(
    frame: PixelImage,
    rect: EntryPixelRect,
    template: PixelImage,
): Double? {
    if (rect.width < 3 || rect.height < 3 || template.width < 3 || template.height < 3) return null
    val startY = (template.height * NODE_COLOR_ROI_START_RATIO).toInt().coerceIn(1, template.height - 2)
    val endY = (template.height * NODE_COLOR_ROI_END_RATIO).toInt().coerceIn(startY + 1, template.height - 1)
    val roiArea = template.width.toDouble() * (endY - startY)
    val step = maxOf(2, ceil(sqrt(roiArea / NODE_COLOR_ROI_MAX_SAMPLES)).toInt())
    var similarity = 0.0
    var samples = 0
    var y = startY
    while (y < endY) {
        var x = 1
        while (x < template.width - 1) {
            val templateColor = template[x, y]
            if (templateColor ushr 24 and 0xff >= NODE_COLOR_ROI_MIN_ALPHA) {
                val frameX = rect.left + mapNodeTemplateCoordinate(x, template.width, rect.width)
                val frameY = rect.top + mapNodeTemplateCoordinate(y, template.height, rect.height)
                val frameColor = frame[frameX, frameY]
                val channelDistance =
                    kotlin.math.abs((templateColor ushr 16 and 0xff) - (frameColor ushr 16 and 0xff)) +
                        kotlin.math.abs((templateColor ushr 8 and 0xff) - (frameColor ushr 8 and 0xff)) +
                        kotlin.math.abs((templateColor and 0xff) - (frameColor and 0xff))
                similarity += 1.0 - channelDistance / NODE_COLOR_MAX_CHANNEL_DISTANCE
                samples++
            }
            x += step
        }
        y += step
    }
    if (samples < NODE_COLOR_ROI_MIN_SAMPLES) return null
    return similarity / samples
}

private fun mapNodeTemplateCoordinate(value: Int, sourceSize: Int, targetSize: Int): Int =
    (value.toLong() * (targetSize - 1) / (sourceSize - 1)).toInt().coerceIn(1, targetSize - 2)

/** Optional route-aware restriction for the expensive node proposal search. */
data class NodeSearchHint(
    val targetBlockId: Long,
    val expectedCenterX: Int?,
    val expectedTypes: Set<Int>,
    val reachableColumns: IntRange,
    /** Target confirmed by the preceding frame's protocol-bound action planner. */
    val matchedTargetBlockId: Long? = null,
)

private enum class NodeSearchMode(val label: String) {
    DIRECTED("directed"),
    TYPED("typed"),
    FULL("full"),
}

/**
 * 黎明界节点分类器
 * 通过模板匹配识别屏幕上的节点类型
 */
class LabyrinthNodeClassifier(
    private val matcher: GradientTemplateMatcher = GradientTemplateMatcher(maxSamples = 2_400),
    /**
     * A matcher whose prepared frame features may be borrowed for the frame being scanned. The
     * entry frame processor prepares each frame once for its page anchors; when it has done so
     * for this exact frame, the scan shares that map instead of computing an identical one.
     * Template sampling density is per matcher and is not shared.
     */
    private val sharedFrameFeatures: GradientTemplateMatcher? = null,
) {
    private val proposalMatcher = GradientTemplateMatcher(maxSamples = 240)
    private val refinementMatcher = GradientTemplateMatcher(maxSamples = 700)
    private data class ViewportSignature(val width: Int, val height: Int, val colors: IntArray)
    private var previousFrame: ViewportSignature? = null
    private var previousTemplates: NodeTemplateSet? = null
    private var previousNodes: List<NodeClassification> = emptyList()
    private var trackedFrames = 0
    private var trackedStartedAtMillis = Long.MIN_VALUE
    private data class ScanMemo(
        val signature: ViewportSignature,
        val mode: NodeSearchMode,
        val hint: NodeSearchHint?,
        val templates: NodeTemplateSet,
        val result: List<NodeClassification>,
    )
    private var scanMemo: ScanMemo? = null
    private var scanMemoFrames = 0
    private var hintedTargetBlockId: Long? = null
    private var directedMissFrames: Int = 0
    private var typedMissFrames: Int = 0
    private var fullMissFrames: Int = 0
    var lastSearchMode: String = "full"
        private set
    /** Candidate windows scored by [classifyNode] during the most recent [classifyMapNodes]. */
    var lastSearchWindowCount: Int = 0
        private set
    /** Independent current-frame crop checks when search geometry is reused. */
    var lastRevalidationCount: Int = 0
        private set
    var lastEvidenceSource: NodeFrameEvidenceSource = NodeFrameEvidenceSource.NONE
        private set
    /**
     * Battle-label evidence by detection rect, kept across tracked/memo frames so a stable
     * viewport does not pay for the band search again. Cleared on [resetTracking] and replaced by
     * every fresh search pass.
     */
    private var battleLabelCache: HashMap<EntryPixelRect, BattleLabelEvidence?> = HashMap()

    fun resetTracking() {
        scanMemo = null
        scanMemoFrames = 0
        lastRevalidationCount = 0
        lastEvidenceSource = NodeFrameEvidenceSource.NONE
        battleLabelCache = HashMap()
        previousFrame = null
        previousTemplates = null
        previousNodes = emptyList()
        trackedFrames = 0
        trackedStartedAtMillis = Long.MIN_VALUE
        hintedTargetBlockId = null
        directedMissFrames = 0
        typedMissFrames = 0
        fullMissFrames = 0
        matcher.clearPreparedFrame()
        proposalMatcher.clearPreparedFrame()
        refinementMatcher.clearPreparedFrame()
    }
    /**
     * 识别指定区域的节点类型
     */
    fun classifyNode(
        frame: PixelImage,
        iconRect: EntryPixelRect,
        templates: NodeTemplateSet,
    ): NodeClassification? {
        if (iconRect.width < 10 || iconRect.height < 10) return null

        val scores = templates.gradientTemplates.mapValues { (_, template) ->
            matcher.score(
                frame = frame,
                rect = iconRect,
                template = template,
                minimumChannelScore = MIN_CHANNEL_SCORE,
            )
        }

        val cyanGlowEvidence = activeCyanGlowEvidence(frame, iconRect)
        val cyanGlowScore = cyanGlowEvidence.score
        val purpleGlowEvidence = activePurpleGlowEvidence(frame, iconRect)
        val purpleGlowScore = purpleGlowEvidence.score
        val hasPurpleActivation = labyrinthNodePurpleActivation(
            score = purpleGlowScore,
            sideScore = purpleGlowEvidence.sideScore,
            lowerScore = purpleGlowEvidence.lowerScore,
            rowCoverage = purpleGlowEvidence.rowCoverage,
        )
        val hasActiveGlow = cyanGlowScore >= ACTIVE_GLOW_MIN_RATIO || hasPurpleActivation
        val colorCandidates = buildSet {
            scores.entries
                .asSequence()
                .filter { it.value >= MIN_CONFIDENCE }
                .sortedByDescending { it.value }
                .take(COLOR_GATE_TOP_TEMPLATE_COUNT)
                .forEach { add(it.key) }
            scores
                .filterKeys { templateId ->
                    blockTypeForTemplate(templateId)?.let { type ->
                        isNodeTemplateClickable(templateId, type)
                    } == true
                }
                .maxByOrNull { it.value }
                ?.takeIf { it.value >= MIN_CONFIDENCE }
                ?.let { add(it.key) }
        }
        val colorScores = colorCandidates.associateWith { templateId ->
            stableNodeColorRoiScore(
                frame = frame,
                rect = iconRect,
                template = requireNotNull(templates.templates[templateId]),
            )
        }
        val gatedScores = scores.filter { (templateId, gradientScore) ->
            if (templateId !in colorCandidates) return@filter false
            val blockType = blockTypeForTemplate(templateId) ?: return@filter false
            val activeCapable = isNodeTemplateClickable(templateId, blockType)
            val minimumGradientScore = when {
                blockType == LabyrinthNodeTypes.BOSS -> MIN_BOSS_GRADIENT_CONFIDENCE
                activeCapable -> MIN_CONFIDENCE
                else -> MIN_INACTIVE_GRADIENT_CONFIDENCE
            }
            if (gradientScore < minimumGradientScore) return@filter false
            val colorScore = colorScores[templateId]
            val minimumColorScore = if (activeCapable) {
                MIN_ACTIVE_COLOR_ROI_SCORE
            } else {
                MIN_INACTIVE_COLOR_ROI_SCORE
            }
            colorScore == null || colorScore >= minimumColorScore
        }
        // Keep the original entry order and maxByOrNull's Double.compareTo tie/NaN semantics,
        // without constructing a filtered map for every candidate window.
        val strongestStructuralActive = gatedScores.strongestNodeEntryMatching { templateId ->
            blockTypeForTemplate(templateId)?.let { blockType ->
                isNodeTemplateClickable(templateId, blockType)
            } == true
        }
        val activeColorEvidence = activeNodeColorEvidence(frame, iconRect)
        val activeTypeEvidence = activeColorEvidence?.let(::inferActiveNodeType)
        if (hasActiveGlow && strongestStructuralActive != null) {
            val activeTypeTemplates = activeTypeEvidence?.let { evidence ->
                templates.templates.filterKeys { templateId ->
                    blockTypeForTemplate(templateId) == evidence.blockType &&
                        isNodeTemplateClickable(templateId, evidence.blockType)
                }
            }.orEmpty()
            if (activeTypeEvidence != null && activeTypeTemplates.isNotEmpty()) {
                // Evaluate templates of the colour-inferred class in descending structural order and
                // accept the strongest variant that also passes the color ROI gate, so a shifted
                // secondary template (e.g. node.link.active.map) cannot shadow a passing primary
                // template (e.g. node.link.active). A proven active platform can also have slight
                // negative gradient noise (~-0.03) when animated glow streaks differ from the
                // template capture (e.g. node_link_active.png), so re-score zeroed candidates with
                // a narrow negative channel tolerance while keeping the >= 0.28 and >= 0.75 gates.
                val bestMatch = activeTypeTemplates.entries
                    .asSequence()
                    .map { (templateId, template) ->
                        val baseScore = scores[templateId] ?: 0.0
                        val effectiveScore = if (baseScore >= ACTIVE_OVERRIDE_MIN_SCORE) {
                            baseScore
                        } else {
                            val gradientTemplate = templates.gradientTemplates[templateId] ?: template
                            matcher.score(
                                frame = frame,
                                rect = iconRect,
                                template = gradientTemplate,
                                minimumChannelScore = ACTIVE_OVERRIDE_MIN_CHANNEL_SCORE,
                            )
                        }
                        Triple(templateId, effectiveScore, template)
                    }
                    .filter { (_, effectiveScore, _) -> effectiveScore >= ACTIVE_OVERRIDE_MIN_SCORE }
                    .sortedByDescending { (_, effectiveScore, _) -> effectiveScore }
                    .firstNotNullOfOrNull { (templateId, effectiveScore, template) ->
                        val colorScore = stableNodeColorRoiScore(frame, iconRect, template) ?: 0.0
                        if (colorScore >= MIN_ACTIVE_COLOR_ROI_SCORE) Triple(templateId, effectiveScore, colorScore) else null
                    }
                // A colour override must have structural support from its own class. When that
                // support is absent, fall through to strongestStructuralActive rather than dropping
                // the valid detection entirely.
                if (bestMatch != null) {
                    val (bestTemplate, ownScore, ownColorScore) = bestMatch
                    return NodeClassification(
                        column = 0,
                        row = 0,
                        blockType = activeTypeEvidence.blockType,
                        // Geometry stays ranked by the proven structural match. Color evidence may
                        // correct semantics but must never let a glow-leaking neighbor win NMS.
                        confidence = strongestStructuralActive.value,
                        typeConfidence = minOf(ownScore, ownColorScore, activeTypeEvidence.confidence),
                        isClickable = true,
                        screenRect = iconRect,
                        templateId = bestTemplate,
                        cyanGlowScore = cyanGlowScore,
                        cyanGlowRowCoverage = cyanGlowEvidence.rowCoverage,
                        purpleGlowScore = purpleGlowScore,
                        purpleGlowRowCoverage = purpleGlowEvidence.rowCoverage,
                        purpleGlowSideScore = purpleGlowEvidence.sideScore,
                        purpleGlowLowerScore = purpleGlowEvidence.lowerScore,
                        colorRoiScore = ownColorScore,
                    )
                }
            }
        }
        // Stacked reachable battles partially cover each other, so their 280x350 templates can
        // fall just below the broad structural threshold even though the small icon/platform ROI
        // is unambiguous. Keep this fallback deliberately limited to NORMAL, purple EX, yellow
        // EVENT and an exceptionally strict blue-cube RELIC signature. Cyan scenery is otherwise
        // too easy to confuse with RELIC/LINK when a search crop is shifted.
        if (
            strongestStructuralActive == null &&
            activeColorEvidence != null &&
            activeTypeEvidence != null &&
            activeTypeEvidence.blockType in SEMANTIC_FALLBACK_NODE_TYPES
        ) {
            val fallbackTemplates = templates.templates.filterKeys { templateId ->
                blockTypeForTemplate(templateId) == activeTypeEvidence.blockType &&
                    isNodeTemplateClickable(templateId, activeTypeEvidence.blockType)
            }
            val fallback = fallbackTemplates.mapNotNull { (templateId, template) ->
                val gradientScore = scores[templateId] ?: return@mapNotNull null
                val colorScore = stableNodeColorRoiScore(frame, iconRect, template)
                    ?: return@mapNotNull null
                SemanticFallbackMatch(templateId, gradientScore, colorScore)
            }.maxByOrNull { match ->
                match.gradientScore * SEMANTIC_FALLBACK_GRADIENT_WEIGHT +
                    match.colorScore * SEMANTIC_FALLBACK_COLOR_WEIGHT
            }
            val fallbackAccepted = fallback?.let { match ->
                when (activeTypeEvidence.blockType) {
                    LabyrinthNodeTypes.NORMAL_BATTLE ->
                        cyanGlowScore >= NORMAL_FALLBACK_CYAN_GLOW_MIN_RATIO &&
                            activeColorEvidence.darkRatio >= NORMAL_FALLBACK_DARK_MIN_RATIO &&
                            activeColorEvidence.redRatio >= NORMAL_FALLBACK_RED_MIN_RATIO &&
                            match.gradientScore >= NORMAL_FALLBACK_GRADIENT_MIN_SCORE &&
                            match.colorScore >= NORMAL_FALLBACK_COLOR_MIN_SCORE

                    LabyrinthNodeTypes.EX_BATTLE ->
                        hasPurpleActivation &&
                            purpleGlowScore >= EX_FALLBACK_PURPLE_GLOW_MIN_RATIO &&
                            activeColorEvidence.lowerMagentaRatio >= EX_FALLBACK_LOWER_MAGENTA_MIN_RATIO &&
                            activeColorEvidence.magentaRatio >= EX_FALLBACK_MAGENTA_MIN_RATIO &&
                            activeColorEvidence.redRatio >= EX_FALLBACK_RED_MIN_RATIO &&
                            match.gradientScore >= EX_FALLBACK_GRADIENT_MIN_SCORE &&
                            match.colorScore >= EX_FALLBACK_COLOR_MIN_SCORE

                    LabyrinthNodeTypes.EVENT ->
                        cyanGlowScore >= EVENT_FALLBACK_CYAN_GLOW_MIN_RATIO &&
                            cyanGlowEvidence.rowCoverage >= EVENT_FALLBACK_CYAN_ROW_MIN_COVERAGE &&
                            activeColorEvidence.yellowRatio >= EVENT_FALLBACK_YELLOW_MIN_RATIO &&
                            match.gradientScore >= EVENT_FALLBACK_GRADIENT_MIN_SCORE &&
                            match.colorScore >= EVENT_FALLBACK_COLOR_MIN_SCORE

                    LabyrinthNodeTypes.RELIC ->
                        cyanGlowScore >= RELIC_FALLBACK_CYAN_GLOW_MIN_RATIO &&
                            cyanGlowEvidence.rowCoverage >= RELIC_FALLBACK_CYAN_ROW_MIN_COVERAGE &&
                            activeColorEvidence.cyanRatio >= RELIC_FALLBACK_ICON_CYAN_MIN_RATIO &&
                            activeColorEvidence.darkRatio <= RELIC_FALLBACK_ICON_DARK_MAX_RATIO &&
                            match.gradientScore >= RELIC_FALLBACK_GRADIENT_MIN_SCORE &&
                            match.colorScore >= RELIC_FALLBACK_COLOR_MIN_SCORE

                    else -> false
                }
            } == true
            if (fallbackAccepted && fallback != null) {
                return NodeClassification(
                    column = 0,
                    row = 0,
                    blockType = activeTypeEvidence.blockType,
                    confidence = (
                        fallback.gradientScore * SEMANTIC_FALLBACK_GRADIENT_WEIGHT +
                            fallback.colorScore * SEMANTIC_FALLBACK_COLOR_WEIGHT +
                            if (activeTypeEvidence.blockType == LabyrinthNodeTypes.EVENT) {
                                activeColorEvidence.yellowRatio * EVENT_FALLBACK_YELLOW_CONFIDENCE_WEIGHT
                            } else {
                                0.0
                            }
                        ).coerceAtLeast(MIN_CONFIDENCE),
                    typeConfidence = minOf(fallback.gradientScore, fallback.colorScore).coerceIn(0.0, 1.0),
                    isClickable = true,
                    screenRect = iconRect,
                    templateId = fallback.templateId,
                    cyanGlowScore = cyanGlowScore,
                    cyanGlowRowCoverage = cyanGlowEvidence.rowCoverage,
                    purpleGlowScore = purpleGlowScore,
                    purpleGlowRowCoverage = purpleGlowEvidence.rowCoverage,
                    purpleGlowSideScore = purpleGlowEvidence.sideScore,
                    purpleGlowLowerScore = purpleGlowEvidence.lowerScore,
                    colorRoiScore = fallback.colorScore,
                )
            }
        }
        val strongest = gatedScores.maxByOrNull { it.value } ?: return null
        val strongestActive = gatedScores.strongestNodeEntryMatching { templateId ->
            blockTypeForTemplate(templateId)?.let { type ->
                isNodeTemplateClickable(templateId, type)
            } == true
        }
        val strongestNonExplicitActive = gatedScores.strongestNodeEntryMatching { templateId ->
            !isExplicitActiveNodeTemplate(templateId)
        }
        // Animated backgrounds can make an inactive crop score a few thousandths higher than
        // the active crop of the same node. Prefer the active interpretation only for close ties
        // and only when the crop contains the activation frame. A nominally active match without
        // glow is scenery; if available, retain a strict inactive interpretation for topology.
        val best = if (hasActiveGlow) {
            strongestActive
                ?.takeIf { active ->
                    hasPurpleActivation || strongest.value - active.value <= ACTIVE_TEMPLATE_TIE_MARGIN
                }
                ?: strongest
        } else {
            strongest.takeUnless { isExplicitActiveNodeTemplate(it.key) }
                ?: strongestNonExplicitActive
                ?: return null
        }
        if (best.value < MIN_CONFIDENCE) return null

        val blockType = blockTypeForTemplate(best.key) ?: return null
        if (hasActiveGlow && blockType == LabyrinthNodeTypes.LINK &&
            activeTypeEvidence?.blockType != LabyrinthNodeTypes.LINK
        ) return null
        val templateAllowsClick = isNodeTemplateClickable(best.key, blockType)
        // EX nodes use a magenta/purple active frame. The large node template can still be
        // misclassified as EVENT/LINK because it contains changing character art, so strong
        // local purple evidence is allowed to bypass the inactive-template gate. The route
        // topology and destination-page confirmation remain the safety checks after this point.
        return NodeClassification(
            column = 0, // 由调用方设置
            row = 0,    // 由调用方设置
            blockType = blockType,
            confidence = best.value,
            // Require both an active-capable template and local cyan glow. The template gate
            // prevents a neighboring node's glow from making an inactive crop clickable; the
            // glow gate prevents animated background fragments from becoming active templates.
            // A strong purple frame is an explicit exception for EX because it is the active
            // visual state of that node, not the cyan state used by regular nodes. It may also
            // preserve an EVENT/LINK visual misclassification as a clickable topology candidate.
            isClickable = (templateAllowsClick || hasPurpleActivation) && (
                hasActiveGlow || blockType == LabyrinthNodeTypes.BOSS
                ),
            screenRect = iconRect,
            templateId = best.key,
            cyanGlowScore = cyanGlowScore,
            cyanGlowRowCoverage = cyanGlowEvidence.rowCoverage,
            purpleGlowScore = purpleGlowScore,
            purpleGlowRowCoverage = purpleGlowEvidence.rowCoverage,
            purpleGlowSideScore = purpleGlowEvidence.sideScore,
            purpleGlowLowerScore = purpleGlowEvidence.lowerScore,
            colorRoiScore = colorScores[best.key] ?: 1.0,
        )
    }

    /**
     * 批量识别多个节点
     */
    fun classifyNodes(
        frame: PixelImage,
        iconDefs: List<NodeIconDef>,
        templates: NodeTemplateSet,
    ): List<NodeClassification> {
        return iconDefs.mapNotNull { def ->
            val rect = NodeAnchorDefinitions.getNodeIconRect(def, frame.width, frame.height)
                ?: return@mapNotNull null
            classifyNode(frame, rect, templates)?.copy(column = def.column, row = def.row)
        }
    }

    private fun updateHintMissState(hint: NodeSearchHint?, mode: NodeSearchMode) {
        if (hint == null) return
        // Only the next frame's protocol-bound feedback can prove target acquisition.
        // Nearby visual proposals, including tracked ones, cannot clear target misses.
        when (mode) {
            NodeSearchMode.DIRECTED -> directedMissFrames++
            NodeSearchMode.TYPED -> typedMissFrames++
            NodeSearchMode.FULL -> fullMissFrames++
        }
    }

    /**
     * 在地图候选锚点附近寻找节点。地图纵向会滚动，不能只在一个固定矩形上匹配；
     * 这里保留列锚点，再对每个候选做小范围偏移搜索，并用中心距离做非极大值抑制。
     */
    fun classifyMapNodes(
        frame: PixelImage,
        templates: NodeTemplateSet,
        searchHint: NodeSearchHint? = null,
    ): List<NodeClassification> {
        com.landosol.toolbox.labyrinth.concurrent.LabyrinthFourThreadRuntime.cooperate()
        lastEvidenceSource = NodeFrameEvidenceSource.NONE
        lastRevalidationCount = 0
        lastSearchWindowCount = 0
        if (templates.templates.isEmpty()) return emptyList()
        if (searchHint?.targetBlockId != hintedTargetBlockId) {
            hintedTargetBlockId = searchHint?.targetBlockId
            directedMissFrames = 0
            typedMissFrames = 0
            fullMissFrames = 0
        }
        val targetConfirmed = searchHint != null && searchHint.matchedTargetBlockId == searchHint.targetBlockId
        if (targetConfirmed) {
            directedMissFrames = 0
            typedMissFrames = 0
            fullMissFrames = 0
        }
        // The ladder climbs once. It used to reset back to directed after two full scans, which
        // turned a target it could not acquire into an endless directed/typed/full cycle costing
        // ~25 s a lap (2026-09-20 bundle 212345: one 普通战斗#10402 hop looped three times for
        // 99.8 s, 39% of the whole run's node budget, and was finally acquired by an ordinary
        // scan once the frame changed). Re-climbing buys nothing: the scan is a pure function of
        // (frame, templates, hint), so a rung that missed on this frame will miss again on the
        // next identical frame no matter how many times the ladder walks past it.
        //
        // The escape from a stuck full scan is therefore not a cheaper rung, it is not scanning
        // at all — see the stable-frame memo below, which caps a stalled ladder at one real scan
        // per MAX_SCAN_MEMO_FRAMES instead of one per frame.
        val searchMode = when {
            searchHint == null -> NodeSearchMode.FULL
            // No camera prediction yet (area entry, tracker not fitted): still restrict the
            // template set to the route's neighbourhood so the first, most expensive frame of a
            // viewport is not a full 16-anchor by all-template scan.
            searchHint.expectedCenterX == null ->
                if (typedMissFrames < TYPED_MISS_FRAMES_BEFORE_FULL) NodeSearchMode.TYPED else NodeSearchMode.FULL
            directedMissFrames < DIRECTED_MISS_FRAMES_BEFORE_EXPAND ->
                NodeSearchMode.DIRECTED
            typedMissFrames < TYPED_MISS_FRAMES_BEFORE_FULL -> NodeSearchMode.TYPED
            else -> NodeSearchMode.FULL
        }
        val previous = previousFrame
        val trackedNodesStillCoverHint = searchHint == null || targetConfirmed
        val trackedWithinBudget = trackedFrames < 5 ||
            (trackedStartedAtMillis != Long.MIN_VALUE &&
                com.landosol.toolbox.core.MonotonicClock.elapsedRealtime() - trackedStartedAtMillis < 1_500L)
        if (previous != null && previousTemplates === templates && previousNodes.isNotEmpty() &&
            trackedNodesStillCoverHint &&
            trackedWithinBudget && isStableViewport(previous, frame)
        ) {
            val borrowedForTrack = sharedFrameFeatures?.takeIf { it.hasPreparedFrame(frame) }
            val refreshed = try {
                if (borrowedForTrack != null) matcher.sharePreparedFrame(borrowedForTrack) else matcher.prepareFrame(frame)
                val raw = previousNodes.mapNotNull { node ->
                    val rect = node.screenRect ?: return@mapNotNull null
                    lastRevalidationCount++
                    classifyNodeOrRecover(frame, rect, templates)?.copy(column = node.column, row = node.row)
                }
                applyBattleLabels(frame, raw, templates)
            } finally {
                matcher.clearPreparedFrame()
            }
            lastSearchWindowCount = refreshed.size
            if (refreshed.size == previousNodes.size && refreshed.zip(previousNodes).all { (now, old) ->
                    now.blockType == old.blockType && now.isClickable == old.isClickable
                }) {
                lastSearchMode = "tracked"
                lastEvidenceSource = NodeFrameEvidenceSource.TRACKED
                if (trackedFrames == 0) trackedStartedAtMillis = com.landosol.toolbox.core.MonotonicClock.elapsedRealtime()
                trackedFrames++
                previousNodes = refreshed
                return refreshed
            }
        }
        // Reuse only the expensive search geometry. The sampled viewport signature is not
        // proof that each node is still visible/active: an unchanged memo must never manufacture
        // three independent stable observations. Reclassify its crops against THIS frame before
        // returning actionable evidence, without repeating the full candidate search.
        val memo = scanMemo
        val maxMemoFrames = if (memo != null && memo.result.any { it.isClickable }) MAX_SCAN_MEMO_FRAMES
        else MAX_EMPTY_SCAN_MEMO_FRAMES
        if (
            memo != null &&
            memo.mode == searchMode &&
            memo.hint == searchHint &&
            memo.templates === templates &&
            scanMemoFrames < maxMemoFrames &&
            isStableViewport(memo.signature, frame)
        ) {
            val refreshed = revalidateMemoCrops(frame, memo.result, templates)
            if (refreshed.size == memo.result.size && refreshed.zip(memo.result).all { (now, old) ->
                    now.blockType == old.blockType && now.isClickable == old.isClickable
                }) {
                scanMemoFrames++
                lastSearchMode = searchMode.label
                lastSearchWindowCount = 0
                lastEvidenceSource = if (refreshed.isEmpty()) NodeFrameEvidenceSource.NONE
                    else NodeFrameEvidenceSource.MEMO_REVALIDATED
                updateHintMissState(searchHint, searchMode)
                return refreshed
            }
            // Lost/changed evidence cannot retain the old active crop. Use the existing search
            // ladder to locate current candidates; do not alter route or retry policy here.
            scanMemo = null
        }
        scanMemoFrames = 0
        lastSearchMode = searchMode.label
        trackedFrames = 0
        trackedStartedAtMillis = Long.MIN_VALUE
        // Coordinates can show different nodes after the viewport scrolls, so cached label
        // evidence only lives across stable frames guarded by the tracked/memo paths.
        battleLabelCache = HashMap()
        var scoredWindows = 0
        // Reuse the frame features the entry frame processor already prepared for this frame
        // instead of paying for a second identical full-frame pass.
        val borrowed = sharedFrameFeatures?.takeIf { it.hasPreparedFrame(frame) }
        try {
            if (borrowed != null) matcher.sharePreparedFrame(borrowed) else matcher.prepareFrame(frame)
            proposalMatcher.sharePreparedFrame(matcher)
            refinementMatcher.sharePreparedFrame(matcher)
            val expectedTypes = searchHint?.expectedTypes.orEmpty()
            val regularTemplates = templates.filterKeys { templateId ->
                isRegularNodeTemplate(templateId) &&
                    (searchMode == NodeSearchMode.FULL || expectedTypes.isEmpty() ||
                        blockTypeForTemplate(templateId) in expectedTypes)
            }
            // Directed search keeps every anchor at its reference position and keeps the full
            // offset sweep, so a prediction that is off by a node width still reaches the target.
            // The saving comes from dropping the windows that land far from the prediction: the
            // remaining budget concentrates on the predicted column and its two neighbours.
            // Only DIRECTED aims at the route prediction; every other mode scans the full width.
            val restrictedCenterX = searchHint?.expectedCenterX
                ?.takeIf { searchMode == NodeSearchMode.DIRECTED }
            val restrictedToleranceX =
                labyrinthReferenceColumnPitch(frame.height) * DIRECTED_CENTER_PITCH_TOLERANCE
            val offsets = NodeAnchorDefinitions.searchOffsets(
                frameWidth = frame.width,
                frameHeight = frame.height,
            )
            // Anchors overlap by design: each one sweeps +/-320 reference pixels, which is more
            // than the distance to its neighbour, so the same rectangle is proposed from several
            // anchors. Each of those repeats used to pay for a full 2400-sample classification.
            // The result depends only on (frame, rect, templates), all fixed for this pass, so one
            // memo per frame removes the repeats without changing a single decision.
            val classified = HashMap<EntryPixelRect, Optional>(1024)
            fun classifyOnce(rect: EntryPixelRect): NodeClassification? =
                classified.getOrPut(rect) { Optional(classifyNode(frame, rect, regularTemplates)) }.value
            val detections = NodeAnchorDefinitions.NODE_ICON_RECTS.flatMap { definition ->
                val rectangles = offsets.asSequence()
                    .mapNotNull { (offsetX, offsetY) ->
                        val rect = NodeAnchorDefinitions.getNodeIconRectAtOffset(
                            def = definition,
                            frameWidth = frame.width,
                            frameHeight = frame.height,
                            offsetX = offsetX,
                            offsetY = offsetY,
                        )
                        if (rect == null || !isInsideRegularNodeRecognitionRegion(rect, frame.width)) {
                            null
                        } else if (
                            restrictedCenterX != null &&
                            kotlin.math.abs(rect.left + rect.width / 2 - restrictedCenterX) > restrictedToleranceX
                        ) {
                            null
                        } else {
                            rect
                        }
                    }
                    .toList()
                // Locate the platform/label at low sample density before expensive whole-node
                // classification. Keep alternatives per type so a single common silhouette cannot
                // crowd out a rarer icon. Proposals never directly authorize a click.
                // Proposal counts are per template, so with a broad type hint they, not the
                // rectangle pool, dominate the window budget. A directed search has already
                // concentrated the rectangles on the predicted column, so far fewer alternatives
                // per template are needed to keep the target among the proposals.
                val platformProposalsPerTemplate = when (searchMode) {
                    NodeSearchMode.DIRECTED -> DIRECTED_PLATFORM_PROPOSALS_PER_TEMPLATE
                    else -> 8
                }
                val silhouetteProposalsPerTemplate = when (searchMode) {
                    NodeSearchMode.DIRECTED -> DIRECTED_SILHOUETTE_PROPOSALS_PER_TEMPLATE
                    else -> 3
                }
                val platformProposals = regularTemplates.platformTemplates.values
                    .flatMap { template ->
                        rectangles.topRectsByScore(platformProposalsPerTemplate) { rect ->
                            proposalMatcher.score(frame, rect, template)
                        }
                    }.distinct()
                val silhouetteProposals = regularTemplates.gradientTemplates.values.flatMap { template ->
                    rectangles.topRectsByScore(silhouetteProposalsPerTemplate) { rect ->
                        proposalMatcher.score(frame, rect, template)
                    }
                }
                val proposals = (platformProposals + silhouetteProposals).distinct()
                val refined = proposals.flatMap { rect ->
                    val possibleType = activeNodeColorEvidence(frame, rect)?.let(::inferActiveNodeType)?.blockType
                    val variants = regularTemplates.gradientTemplates.entries.map {
                        it to proposalMatcher.score(frame, rect, it.value)
                    }.sortedByDescending { it.second }.map { it.first }
                    // The colour-inferred alternative guards against a common silhouette winning
                    // the gradient vote. Directed search already restricts templates to the route
                    // neighbourhood, so the best variant alone is enough there.
                    val colourAlternative = if (searchMode == NodeSearchMode.DIRECTED) {
                        emptyList()
                    } else {
                        variants.firstOrNull { blockTypeForTemplate(it.key) == possibleType }?.let(::listOf).orEmpty()
                    }
                    val candidates = (variants.take(1) + colourAlternative).distinctBy { it.key }
                    candidates.map { (_, template) ->
                        val step = maxOf(2, (7.0 * frame.height / 1080).roundToInt())
                        val local = (-2..2).flatMap { dy ->
                            (-2..2).mapNotNull { dx -> rect.offsetInside(dx * step, dy * step, frame.width, frame.height) }
                        }
                        val best = local.maxByOrNull { refinementMatcher.score(frame, it, template) } ?: rect
                        val fine = maxOf(1, step / 2)
                        (-1..1).flatMap { dy -> (-1..1).mapNotNull { dx ->
                            best.offsetInside(dx * fine, dy * fine, frame.width, frame.height)
                        } }.maxByOrNull { refinementMatcher.score(frame, it, template) } ?: best
                    }
                }
                val candidateWindows = (proposals + refined).distinct()
                scoredWindows += candidateWindows.count { it !in classified }
                val candidateDetections = candidateWindows.mapNotNull(::classifyOnce)
                selectSpatiallyDistinct(candidateDetections, MAX_DETECTIONS_PER_SEARCH_ANCHOR)
                    .map { it.copy(column = definition.column, row = definition.row) }
            }
            val specialDetections = NodeAnchorDefinitions.visibleSpecialNodeRects(
                frame.width,
                frame.height,
            ).flatMap { candidate ->
                val specialTemplates = templates.filterKeys { templateId ->
                    when (candidate.id) {
                        "boss" -> templateId == "node.boss.yellow" ||
                            templateId == "node.boss.dragon"
                        "boss.platform" -> templateId == "node.boss.platform"
                        "clear" -> templateId == "node.clear"
                        else -> false
                    }
                }
                if (specialTemplates.templates.isEmpty()) return@flatMap emptyList()
                NodeAnchorDefinitions.specialSearchOffsets(candidate, frame.width, frame.height)
                    .asSequence()
                    .mapNotNull { (offsetX, offsetY) ->
                        val rect = candidate.rect.offsetInside(offsetX, offsetY, frame.width, frame.height)
                            ?: return@mapNotNull null
                        scoredWindows++
                        classifyNode(frame, rect, specialTemplates)
                    }
                    .maxByOrNull(NodeClassification::confidence)
                    ?.copy(column = candidate.column, row = 1)
                    ?.let(::listOf)
                    .orEmpty()
            }
            val spatialDetections = suppressOverlaps(detections + specialDetections) { candidate ->
                admitBattleLabel(frame, candidate, templates)
            }
            val labeled = applyBattleLabels(frame, spatialDetections, templates)
            // A node the player stands on is covered by the avatar, so structural templates see
            // nothing clickable at all. Only that state pays for the label-anchored recovery.
            val recovered = if (labeled.any { it.isClickable }) {
                emptyList()
            } else {
                recoverGlowLabeledNodes(frame, templates, labeled)
            }
            val result = assignVisualRows(
                rejectWeakIsolatedFarLeftDetections(
                    labeled + recovered,
                    frame.width,
                ),
            )
            updateHintMissState(searchHint, searchMode)
            val signature = viewportSignature(frame)
            previousFrame = signature
            previousTemplates = templates
            previousNodes = result
            scanMemo = ScanMemo(signature, searchMode, searchHint, templates, result)
            lastSearchWindowCount = scoredWindows
            lastEvidenceSource = NodeFrameEvidenceSource.SEARCH
            return result
        } finally {
            matcher.clearPreparedFrame()
            proposalMatcher.clearPreparedFrame()
            refinementMatcher.clearPreparedFrame()
        }
    }

    private fun revalidateMemoCrops(
        frame: PixelImage, nodes: List<NodeClassification>, templates: NodeTemplateSet,
    ): List<NodeClassification> {
        if (nodes.isEmpty()) return emptyList()
        val borrowed = sharedFrameFeatures?.takeIf { it.hasPreparedFrame(frame) }
        return try {
            if (borrowed != null) matcher.sharePreparedFrame(borrowed) else matcher.prepareFrame(frame)
            val raw = nodes.mapNotNull { node ->
                val rect = node.screenRect ?: return@mapNotNull null
                com.landosol.toolbox.labyrinth.concurrent.LabyrinthFourThreadRuntime.cooperate()
                lastRevalidationCount++
                classifyNodeOrRecover(frame, rect, templates)?.copy(column = node.column, row = node.row)
            }
            applyBattleLabels(frame, raw, templates)
        } finally {
            matcher.clearPreparedFrame()
        }
    }

    /**
     * Reconcile the final detections with the English difficulty label printed on TW battle
     * cards. Without label templates (mainland packs) this is a no-op.
     */
    private fun applyBattleLabels(
        frame: PixelImage,
        nodes: List<NodeClassification>,
        templates: NodeTemplateSet,
    ): List<NodeClassification> {
        val labelTemplates = templates.battleLabelTemplates
        if (labelTemplates.isEmpty() || nodes.isEmpty()) return nodes
        val result = ArrayList<NodeClassification>(nodes.size)
        for (node in nodes) {
            val blockType = node.blockType
            val rect = node.screenRect
            if (rect == null || blockType == LabyrinthNodeTypes.BOSS || blockType == LabyrinthNodeTypes.CLEAR) {
                result += node
                continue
            }
            applyBattleLabel(frame, node, evaluateBattleLabel(frame, rect, labelTemplates))?.let { result += it }
        }
        return result
    }

    /**
     * NMS admission check: a node that [applyBattleLabel] will later reject must not suppress a
     * valid sibling while duplicates are removed. Only suspicious nodes pay for a label search
     * here; plain inactive nodes are checked once after NMS.
     */
    private fun admitBattleLabel(
        frame: PixelImage,
        node: NodeClassification,
        templates: NodeTemplateSet,
    ): Boolean {
        val labelTemplates = templates.battleLabelTemplates
        if (labelTemplates.isEmpty()) return true
        val blockType = node.blockType
        if (blockType == LabyrinthNodeTypes.BOSS || blockType == LabyrinthNodeTypes.CLEAR) return true
        val purpleActive = purpleExActivation(frame, node)
        val unverifiedBattle = node.isClickable && isBattleNodeType(blockType)
        if (!purpleActive && !unverifiedBattle) return true
        val rect = node.screenRect ?: return false
        return applyBattleLabel(frame, node, evaluateBattleLabel(frame, rect, labelTemplates)) != null
    }

    /**
     * Whether a crop's purple glow is a real EX activation frame rather than a neighbour's leak.
     *
     * A 350px node crop overlaps the adjacent row by ~80px (rows sit ~271-280px apart), so a lit
     * pink LINK crown below an active EVENT can enter this crop's lower purple band and trip every
     * purple gate. A genuine EX card never combines a strong cyan activation frame with a non-EX
     * active colour signature (live EX measures cyanGlowScore ~0.017), so only in that proven
     * cyan-active non-EX case is the purple veto ignored.
     *
     * 2026-12-25 live: EVENT#20202, the middle node of a three-node column, was dropped by
     * [admitBattleLabel] on every frame by that neighbour leak; the route search could never see
     * the target and fell into ping-pong scrolling.
     */
    private fun purpleExActivation(
        frame: PixelImage,
        node: NodeClassification,
    ): Boolean {
        if (!labyrinthNodePurpleActivation(
                score = node.purpleGlowScore,
                sideScore = node.purpleGlowSideScore,
                lowerScore = node.purpleGlowLowerScore,
                rowCoverage = node.purpleGlowRowCoverage,
            )
        ) {
            return false
        }
        val rect = node.screenRect ?: return true
        val strongCyanActivation = node.cyanGlowScore >= ACTIVE_GLOW_MIN_RATIO &&
            node.cyanGlowRowCoverage >= CYAN_GLOW_ROW_MIN_RATIO
        if (!strongCyanActivation) return true
        val inferred = activeNodeColorEvidence(frame, rect)?.let(::inferActiveNodeType) ?: return true
        return inferred.blockType == LabyrinthNodeTypes.EX_BATTLE
    }

    /**
     * Re-evaluate a crop from the previous/memo result. When the structural templates lose an
     * already detected node (typically the player avatar covering it after a move) the label and
     * glow evidence can still keep that node; [classifyNode] alone would report null and force a
     * fresh search on every stable frame.
     */
    private fun classifyNodeOrRecover(
        frame: PixelImage,
        rect: EntryPixelRect,
        templates: NodeTemplateSet,
    ): NodeClassification? = classifyNode(frame, rect, templates)
        ?: if (templates.battleLabelTemplates.isEmpty()) {
            null
        } else {
            recoverLabeledNodeAt(frame, rect, templates)?.takeIf { it.isClickable }
        }

    /**
     * Label-anchored recovery for a TW battle card the structural templates cannot see.
     *
     * When the player avatar stands on the node it just moved to, the character art covers the
     * card body and [classifyNode] returns null for every crop over it, even though the
     * difficulty label and the activation frame are fully visible (2026-12-28 live run: EX#20503
     * stalled at "target-geometry-visible-but-classification-missing"). The active frame is
     * readable with two cheap sampled color integrals over the anchor-offset grid; only those
     * few glowing crops pay for a real label match, and a card is recovered only when the
     * high-confidence label and the per-type activation glow agree. Unlit cards, HELL labels,
     * CLEAR/SHOP glows and other scenery never produce a NORMAL/EXTREME label and stay rejected.
     */
    private fun recoverGlowLabeledNodes(
        frame: PixelImage,
        templates: NodeTemplateSet,
        existing: List<NodeClassification>,
    ): List<NodeClassification> {
        val labelTemplates = templates.battleLabelTemplates
        if (labelTemplates.isEmpty()) return emptyList()
        val purpleIntegral = SampledColorMaskIntegral.build(
            frame = frame,
            step = ACTIVE_GLOW_SAMPLE_STEP,
            matches = ::isGlowLabelPurplePixel,
        )
        val cyanIntegral = SampledColorMaskIntegral.build(
            frame = frame,
            step = ACTIVE_GLOW_SAMPLE_STEP,
            matches = ::isGlowLabelCyanPixel,
        )
        val offsets = NodeAnchorDefinitions.searchOffsets(frame.width, frame.height)
        val seen = HashSet<EntryPixelRect>()
        val candidates = ArrayList<GlowLabelCandidate>()
        val cellArea = (ACTIVE_GLOW_SAMPLE_STEP * ACTIVE_GLOW_SAMPLE_STEP).toDouble()
        for (definition in NodeAnchorDefinitions.NODE_ICON_RECTS) {
            for ((offsetX, offsetY) in offsets) {
                val rect = NodeAnchorDefinitions.getNodeIconRectAtOffset(
                    def = definition,
                    frameWidth = frame.width,
                    frameHeight = frame.height,
                    offsetX = offsetX,
                    offsetY = offsetY,
                ) ?: continue
                if (!isInsideRegularNodeRecognitionRegion(rect, frame.width)) continue
                if (!seen.add(rect)) continue
                val sideBand = maxOf(12, rect.width * PURPLE_GLOW_SIDE_BAND_PERCENT / 100)
                val lowerStart = rect.top + rect.height * PURPLE_GLOW_LOWER_BAND_PERCENT / 100
                val sideArea = 2.0 * sideBand * (lowerStart - rect.top)
                val lowerArea = rect.width.toDouble() * (rect.top + rect.height - lowerStart)
                val sideCount = purpleIntegral.rectSum(rect.left, rect.top, rect.left + sideBand, lowerStart) +
                    purpleIntegral.rectSum(
                        rect.left + rect.width - sideBand, rect.top, rect.left + rect.width, lowerStart,
                    )
                val lowerCount = purpleIntegral.rectSum(
                    rect.left, lowerStart, rect.left + rect.width, rect.top + rect.height,
                )
                val purpleScore = (sideCount + lowerCount) / maxOf(1.0, (sideArea + lowerArea) / cellArea)
                val sideRatio = sideCount / maxOf(1.0, sideArea / cellArea)
                val lowerRatio = lowerCount / maxOf(1.0, lowerArea / cellArea)
                if (purpleScore >= GLOW_LABEL_PURPLE_MIN_RATIO &&
                    sideRatio >= GLOW_LABEL_PURPLE_SIDE_MIN_RATIO &&
                    lowerRatio >= GLOW_LABEL_PURPLE_LOWER_MIN_RATIO
                ) {
                    candidates += GlowLabelCandidate(rect, definition.column, purpleScore)
                    continue
                }
                val cyanScore = cyanIntegral.rectSum(
                    rect.left, rect.top, rect.left + rect.width, rect.top + rect.height,
                ) / maxOf(1.0, rect.width.toDouble() * rect.height / cellArea)
                if (cyanScore >= GLOW_LABEL_CYAN_MIN_RATIO) {
                    candidates += GlowLabelCandidate(rect, definition.column, cyanScore)
                }
            }
        }
        if (candidates.isEmpty()) return emptyList()
        candidates.sortByDescending { it.score }
        val examined = ArrayList<EntryPixelRect>()
        val recovered = ArrayList<NodeClassification>()
        for (candidate in candidates) {
            if (examined.size >= MAX_GLOW_LABEL_CANDIDATES) break
            val rect = candidate.rect
            if (existing.any { overlapsForRecovery(it.screenRect, rect) }) continue
            if (examined.any { overlapsForRecovery(it, rect) }) continue
            examined += rect
            val node = recoverLabeledNodeAt(frame, rect, templates) ?: continue
            if (!node.isClickable) continue
            recovered += node.copy(column = candidate.column, row = 0)
        }
        return recovered
    }

    private fun recoverLabeledNodeAt(
        frame: PixelImage,
        rect: EntryPixelRect,
        templates: NodeTemplateSet,
    ): NodeClassification? {
        val evidence = evaluateBattleLabel(frame, rect, templates.battleLabelTemplates) ?: return null
        // A glow-recovered crop is an anchor-grid window, not the card itself: its top can sit
        // more than 100 px above the visible card, which pushed the 0.32 base click onto the
        // neighbouring card above (run23: EX#20502 tap landed on NORMAL#20503). Report the rect
        // anchored to the detected label instead, while sampling the activation glow over the
        // platform-aligned probe so the lit frame stays inside the side/lower sample bands.
        val labelRect = evidence.labelRect
        val cardRect = labelRect?.let { alignCardRectToLabel(rect, it, frame) } ?: rect
        val glowRect = labelRect?.let { glowProbeRectForLabel(rect, it, frame) } ?: rect
        val cyanEvidence = activeCyanGlowEvidence(frame, glowRect)
        val purpleEvidence = activePurpleGlowEvidence(frame, glowRect)
        val purpleActive = labyrinthNodePurpleActivation(
            score = purpleEvidence.score,
            sideScore = purpleEvidence.sideScore,
            lowerScore = purpleEvidence.lowerScore,
            rowCoverage = purpleEvidence.rowCoverage,
        )
        val clickable = when (evidence.blockType) {
            LabyrinthNodeTypes.EX_BATTLE -> purpleActive
            else -> cyanEvidence.score >= ACTIVE_GLOW_MIN_RATIO
        }
        return NodeClassification(
            column = 0,
            row = 0,
            blockType = evidence.blockType,
            confidence = evidence.score,
            isClickable = clickable,
            screenRect = cardRect,
            cyanGlowScore = cyanEvidence.score,
            cyanGlowRowCoverage = cyanEvidence.rowCoverage,
            purpleGlowScore = purpleEvidence.score,
            purpleGlowRowCoverage = purpleEvidence.rowCoverage,
            purpleGlowSideScore = purpleEvidence.sideScore,
            purpleGlowLowerScore = purpleEvidence.lowerScore,
            typeConfidence = evidence.score,
        )
    }

    /** Card top sits about half a crop height below the TW difficulty capsule. */
    private fun alignCardRectToLabel(
        rect: EntryPixelRect,
        labelRect: EntryPixelRect,
        frame: PixelImage,
    ): EntryPixelRect {
        val top = labelRect.top - (rect.height * BATTLE_LABEL_CARD_TOP_OFFSET_RATIO).roundToInt()
        return rect.copy(top = top.coerceIn(0, (frame.height - rect.height).coerceAtLeast(0)))
    }

    /**
     * Glow probe whose bottom meets the platform edge below the capsule, matching the canonical
     * structural crop. Derived from the label alone, so tracked revalidation of an aligned card
     * rect reproduces the same probe (and therefore the same activation evidence) every frame.
     */
    private fun glowProbeRectForLabel(
        rect: EntryPixelRect,
        labelRect: EntryPixelRect,
        frame: PixelImage,
    ): EntryPixelRect {
        val top = labelRect.top -
            (rect.height * (1.0 - BATTLE_LABEL_GLOW_BOTTOM_OFFSET_RATIO)).roundToInt()
        return rect.copy(top = top.coerceIn(0, (frame.height - rect.height).coerceAtLeast(0)))
    }

    private fun overlapsForRecovery(first: EntryPixelRect?, second: EntryPixelRect): Boolean {
        if (first == null) return false
        val firstCenterX = first.left + first.width / 2
        val firstCenterY = first.top + first.height / 2
        val secondCenterX = second.left + second.width / 2
        val secondCenterY = second.top + second.height / 2
        return kotlin.math.abs(firstCenterX - secondCenterX) < second.width * 1.10 &&
            kotlin.math.abs(firstCenterY - secondCenterY) < second.height * 0.55
    }

    private fun evaluateBattleLabel(
        frame: PixelImage,
        rect: EntryPixelRect,
        labelTemplates: Map<Int, PixelImage>,
    ): BattleLabelEvidence? {
        val cache = battleLabelCache
        if (cache.containsKey(rect)) return cache[rect]
        val evidence = detectBattleLabel(frame, rect, labelTemplates)
        cache[rect] = evidence
        return evidence
    }

    /**
     * Apply a label hit, or reject an unverified glowing battle.
     *
     * The label is the high-confidence difficulty evidence: card art alone can no longer decide
     * NORMAL from EX on TW, and a glowing node without a NORMAL/EXTREME label is either a HELL
     * battle (which the planner must avoid) or a false activation caused by a neighbour's glow.
     */
    private fun applyBattleLabel(
        frame: PixelImage,
        node: NodeClassification,
        evidence: BattleLabelEvidence?,
    ): NodeClassification? {
        val purpleActive = purpleExActivation(frame, node)
        if (evidence == null) {
            if (purpleActive) return null
            if (node.isClickable && isBattleNodeType(node.blockType)) return null
            return node
        }
        val clickable = when (evidence.blockType) {
            // EX lights up with the purple frame, NORMAL with the cyan frame.
            LabyrinthNodeTypes.EX_BATTLE -> purpleActive
            else -> node.cyanGlowScore >= ACTIVE_GLOW_MIN_RATIO
        }
        return node.copy(
            blockType = evidence.blockType,
            confidence = maxOf(node.confidence, evidence.score),
            isClickable = clickable,
            typeConfidence = evidence.score,
        )
    }

    /**
     * Locate the difficulty capsule printed under a TW battle card.
     *
     * The 176x40 label sits at a search-dependent offset inside the 280x350 node crop (measured
     * dx 26..82, dy 220..291), so this sweeps the lower band on a coarse grid and climbs to
     * single-pixel precision. Only the best label is returned, and only when it clears
     * [BATTLE_LABEL_MIN_SCORE] and beats the other label by [BATTLE_LABEL_MIN_MARGIN]; scenery,
     * HELL and non-battle nodes stay far below that gate.
     */
    internal fun detectBattleLabel(
        frame: PixelImage,
        iconRect: EntryPixelRect,
        labelTemplates: Map<Int, PixelImage>,
    ): BattleLabelEvidence? {
        if (labelTemplates.isEmpty() || iconRect.width < 20 || iconRect.height < 20) return null
        val scale = iconRect.width / BATTLE_LABEL_REFERENCE_WIDTH
        var bestType: Int? = null
        var bestScore = -1.0
        var bestMatch: LabelMatch? = null
        var runnerUp = -1.0
        for ((blockType, template) in labelTemplates) {
            val match = bestLabelMatchScore(frame, iconRect, template, scale)
            if (match.score > bestScore) {
                runnerUp = bestScore
                bestScore = match.score
                bestType = blockType
                bestMatch = match
            } else if (match.score > runnerUp) {
                runnerUp = match.score
            }
        }
        val type = bestType ?: return null
        val match = bestMatch ?: return null
        if (bestScore < BATTLE_LABEL_MIN_SCORE) return null
        if (bestScore - runnerUp < BATTLE_LABEL_MIN_MARGIN) return null
        return BattleLabelEvidence(
            blockType = type,
            score = bestScore,
            labelRect = EntryPixelRect(
                iconRect.left + match.dx,
                iconRect.top + match.dy,
                match.width,
                match.height,
            ),
        )
    }

    private fun bestLabelMatchScore(
        frame: PixelImage,
        iconRect: EntryPixelRect,
        template: PixelImage,
        scale: Double,
    ): LabelMatch {
        val width = (template.width * scale).roundToInt().coerceAtLeast(8)
        val height = (template.height * scale).roundToInt().coerceAtLeast(4)
        if (width > frame.width || height > frame.height) return LabelMatch(0.0, 0, 0, width, height)
        val dxMin = (BATTLE_LABEL_BAND_LEFT * scale).roundToInt()
        val dxMax = (BATTLE_LABEL_BAND_RIGHT * scale).roundToInt()
        val dyMin = (BATTLE_LABEL_BAND_TOP * scale).roundToInt()
        val dyMax = (BATTLE_LABEL_BAND_BOTTOM * scale).roundToInt()
        val coarseStep = maxOf(2, (BATTLE_LABEL_COARSE_STEP * scale).roundToInt())
        var bestScore = -1.0
        var bestDx = 0
        var bestDy = 0
        var dy = dyMin
        while (dy <= dyMax) {
            var dx = dxMin
            while (dx <= dxMax) {
                val left = iconRect.left + dx
                val top = iconRect.top + dy
                if (left >= 0 && top >= 0 && left + width <= frame.width && top + height <= frame.height) {
                    val score = matcher.score(frame, EntryPixelRect(left, top, width, height), template)
                    if (score > bestScore) {
                        bestScore = score
                        bestDx = dx
                        bestDy = dy
                    }
                }
                dx += coarseStep
            }
            dy += coarseStep
        }
        if (bestScore < 0.0) return LabelMatch(0.0, 0, 0, width, height)
        // A coarse grid can land on the neighbouring parity of the true maximum; climb back to
        // single-pixel precision so the two label templates are compared fairly.
        var step = coarseStep / 2
        while (step >= 1) {
            var improved = true
            var moves = 0
            while (improved && moves < BATTLE_LABEL_MAX_CLIMB_MOVES) {
                improved = false
                moves++
                for (oy in -step..step step step) {
                    for (ox in -step..step step step) {
                        if (ox == 0 && oy == 0) continue
                        val dx = bestDx + ox
                        val dy = bestDy + oy
                        val left = iconRect.left + dx
                        val top = iconRect.top + dy
                        if (left < 0 || top < 0 || left + width > frame.width || top + height > frame.height) continue
                        val score = matcher.score(frame, EntryPixelRect(left, top, width, height), template)
                        if (score > bestScore) {
                            bestScore = score
                            bestDx = dx
                            bestDy = dy
                            improved = true
                        }
                    }
                }
            }
            step /= 2
        }
        return LabelMatch(bestScore, bestDx, bestDy, width, height)
    }

    // Retain only the pixels used by the stability check, not an entire 1080p capture (~8 MiB).
    private fun viewportSignature(frame: PixelImage): ViewportSignature {
        val step = maxOf(8, frame.height / 45)
        val rows = frame.height / 7 until frame.height * 6 / 7 step step
        val columns = frame.width / 5 until frame.width * 19 / 20 step step
        val rowCount = if (rows.isEmpty()) 0 else (rows.last - rows.first) / step + 1
        val columnCount = if (columns.isEmpty()) 0 else (columns.last - columns.first) / step + 1
        // The signature outlives this scan. Keep its own primitive array, but avoid boxing every
        // sampled color into an ArrayList and copying it again with toIntArray().
        val colors = IntArray(rowCount * columnCount)
        var index = 0
        for (y in rows) {
            for (x in columns) {
                colors[index++] = frame[x, y]
            }
        }
        return ViewportSignature(frame.width, frame.height, colors)
    }

    /** Pixel-only viewport identity; remains available even when no node can be classified. */
    fun viewportSignatureKey(frame: PixelImage): String {
        val signature = viewportSignature(frame)
        return buildString {
            append(signature.width).append('x').append(signature.height).append(':')
            append(signature.colors.contentHashCode().toUInt().toString(16))
        }
    }

    /** Compare against the full-scan frame, not the previous frame: slow scrolling accumulates. */
    private fun isStableViewport(before: ViewportSignature, now: PixelImage): Boolean {
        if (before.width != now.width || before.height != now.height) return false
        var changed = 0
        var samples = 0
        val step = maxOf(8, now.height / 45)
        for (y in now.height / 7 until now.height * 6 / 7 step step) {
            for (x in now.width / 5 until now.width * 19 / 20 step step) {
                val a = before.colors[samples]
                val b = now[x, y]
                val delta = kotlin.math.abs((a ushr 16 and 255) - (b ushr 16 and 255)) +
                    kotlin.math.abs((a ushr 8 and 255) - (b ushr 8 and 255)) +
                    kotlin.math.abs((a and 255) - (b and 255))
                if (delta > 90) changed++
                samples++
            }
        }
        return samples > 0 && changed.toDouble() / samples < 0.06
    }

    /**
     * Lower scan anchors can overlap the current node, CLEAR marker and the floating control at
     * the far left. A real three-row destination column has vertical peers; a genuine isolated
     * destination still has a strong structural/glow match. Drop only isolated weak candidates,
     * leaving one-, two- and three-node columns available to the topology mapper.
     */
    private fun rejectWeakIsolatedFarLeftDetections(
        detections: List<NodeClassification>,
        frameWidth: Int,
    ): List<NodeClassification> = detections.filter { candidate ->
        val rect = candidate.screenRect ?: return@filter false
        val centerX = rect.left + rect.width / 2
        if (centerX >= frameWidth * FAR_LEFT_CENTER_X_RATIO) return@filter true
        val hasVerticalPeer = detections.any { other ->
            if (other === candidate) return@any false
            val otherRect = other.screenRect ?: return@any false
            val otherCenterX = otherRect.left + otherRect.width / 2
            val otherCenterY = otherRect.top + otherRect.height / 2
            val centerY = rect.top + rect.height / 2
            kotlin.math.abs(centerX - otherCenterX) <= rect.width * FAR_LEFT_PEER_X_RATIO &&
                kotlin.math.abs(centerY - otherCenterY) >= rect.height * FAR_LEFT_PEER_MIN_Y_RATIO
        }
        hasVerticalPeer || (
            candidate.isClickable &&
                candidate.confidence >= FAR_LEFT_ISOLATED_MIN_CONFIDENCE &&
                maxOf(candidate.cyanGlowScore, candidate.purpleGlowScore) >=
                FAR_LEFT_ISOLATED_MIN_GLOW_SCORE
            )
    }

    /** Candidate anchors are search windows; the visual row is the final
     * top-to-bottom order after offsets and overlap suppression. */
    private fun assignVisualRows(
        detections: List<NodeClassification>,
    ): List<NodeClassification> = detections
        .groupBy(NodeClassification::column)
        .flatMap { (column, columnDetections) ->
            columnDetections
                .sortedBy { it.screenRect?.top ?: Int.MAX_VALUE }
                .mapIndexed { index, detection ->
                    detection.copy(column = column, row = index + 1)
                }
        }
        .sortedWith(compareBy(NodeClassification::column, NodeClassification::row))

    private fun suppressOverlaps(
        detections: List<NodeClassification>,
        admit: (NodeClassification) -> Boolean = { true },
    ): List<NodeClassification> = selectSpatiallyDistinct(detections, admit = admit).sortedWith(
        compareBy(NodeClassification::column, NodeClassification::row),
    )

    private fun selectSpatiallyDistinct(
        detections: List<NodeClassification>,
        limit: Int = Int.MAX_VALUE,
        admit: (NodeClassification) -> Boolean = { true },
    ): List<NodeClassification> {
        val kept = mutableListOf<NodeClassification>()
        // Search offsets deliberately overlap. For one real node a locally glowing crop is more
        // trustworthy than a higher-scoring inactive crop from a neighboring offset; sorting
        // by confidence alone was the cause of taps landing to the right of link nodes. Keep an
        // active-template crop ahead of an inactive crop for diagnostics, but only a glowing
        // crop can enter the route action mapping.
        detections.asSequence().filter(admit).sortedWith(
            compareByDescending<NodeClassification> { it.isClickable }
                .thenByDescending {
                    it.templateId?.let(::isExplicitActiveNodeTemplate) == true
                }
                // A shifted crop can include only the lower part of a neighboring glowing node
                // and still score well as LINK. Prefer the crop whose cyan rails span more rows;
                // it is better aligned to the physical node and yields a safer base coordinate.
                // Keep coarse confidence first so a weak background crop cannot beat a materially
                // stronger node merely because the background contains many cyan rows.
                .thenByDescending { (it.confidence * 10.0).roundToInt() }
                .thenByDescending(NodeClassification::cyanGlowRowCoverage)
                .thenByDescending { it.confidence },
        ).forEach { candidate ->
            if (kept.size >= limit) return@forEach
            val candidateRect = candidate.screenRect ?: return@forEach
            val candidateCenterX = candidateRect.left + candidateRect.width / 2
            val candidateCenterY = candidateRect.top + candidateRect.height / 2
            val overlaps = kept.any { accepted ->
                val acceptedRect = accepted.screenRect ?: return@any false
                val acceptedCenterX = acceptedRect.left + acceptedRect.width / 2
                val acceptedCenterY = acceptedRect.top + acceptedRect.height / 2
                kotlin.math.abs(candidateCenterX - acceptedCenterX) < candidateRect.width * 1.10 &&
                    // Adjacent map rows are about 300 reference pixels apart, while a shifted
                    // search crop is 350 pixels high. A 0.75-height gate incorrectly suppresses
                    // the middle row when its low-confidence crop starts just below the top row.
                    // Keep same-node offset duplicates suppressed, but allow adjacent rows to
                    // survive for route-aware mapping.
                    kotlin.math.abs(candidateCenterY - acceptedCenterY) < candidateRect.height * 0.55
            }
            if (!overlaps) kept += candidate
        }
        return kept
    }

    /** Reachable regular nodes have two long cyan rails plus a cyan lower platform. */
    private fun activeCyanGlowEvidence(frame: PixelImage, rect: EntryPixelRect): CyanGlowEvidence {
        var cyan = 0
        var sampled = 0
        var cyanRows = 0
        var sampledRows = 0
        var y = rect.top
        while (y < rect.top + rect.height) {
            var rowCyan = 0
            var rowSamples = 0
            var x = rect.left
            while (x < rect.left + rect.width) {
                val color = frame[x, y]
                val red = color shr 16 and 0xff
                val green = color shr 8 and 0xff
                val blue = color and 0xff
                if (blue >= 180 && green >= 150 && blue - red >= 55 && green - red >= 25) {
                    cyan++
                    rowCyan++
                }
                sampled++
                rowSamples++
                x += ACTIVE_GLOW_SAMPLE_STEP
            }
            if (rowSamples > 0) {
                if (rowCyan.toDouble() / rowSamples >= CYAN_GLOW_ROW_MIN_RATIO) cyanRows++
                sampledRows++
            }
            y += ACTIVE_GLOW_SAMPLE_STEP
        }
        if (sampled == 0 || sampledRows == 0) return CyanGlowEvidence(0.0, 0.0)
        val pixelRatio = cyan.toDouble() / sampled
        val rowCoverage = cyanRows.toDouble() / sampledRows
        val continuityWeight = (rowCoverage / CYAN_GLOW_FULL_COVERAGE_RATIO).coerceIn(0.0, 1.0)
        return CyanGlowEvidence(
            score = pixelRatio * continuityWeight,
            rowCoverage = rowCoverage,
        )
    }

    /**
     * EX uses a *bright* magenta activation frame instead of the cyan frame used by regular nodes.
     * The area-3 background and even an inactive EX contain broad, dark purple regions, so a raw
     * purple-pixel ratio is not reachability evidence. A reachable EX has all three pieces of the
     * frame at once: continuous upper side rails and the bright lower platform/label band.
     */
    private fun activePurpleGlowEvidence(frame: PixelImage, rect: EntryPixelRect): PurpleGlowEvidence {
        val sideBand = maxOf(12, rect.width * PURPLE_GLOW_SIDE_BAND_PERCENT / 100)
        val lowerBandStart = rect.top + rect.height * PURPLE_GLOW_LOWER_BAND_PERCENT / 100
        var activationPurple = 0
        var activationSamples = 0
        var upperSidePurple = 0
        var upperSideSamples = 0
        var lowerPurple = 0
        var lowerSamples = 0
        var purpleSideRows = 0
        var sampledSideRows = 0
        var y = rect.top
        while (y < rect.top + rect.height) {
            var rowSidePurple = 0
            var rowSideSamples = 0
            var x = rect.left
            while (x < rect.left + rect.width) {
                val localX = x - rect.left
                val inSideBand = localX < sideBand || localX >= rect.width - sideBand
                val inLowerBand = y >= lowerBandStart
                val inActivationBand = inSideBand || inLowerBand
                if (inActivationBand) {
                    val color = frame[x, y]
                    val red = color ushr 16 and 0xff
                    val green = color ushr 8 and 0xff
                    val blue = color and 0xff
                    val isBrightPurple =
                        (red >= PURPLE_MIN_RED &&
                            blue >= PURPLE_MIN_BLUE &&
                            red - green >= PURPLE_MIN_RED_GREEN_DELTA &&
                            blue - green >= PURPLE_MIN_BLUE_GREEN_DELTA) ||
                            // TW's EXTREME frame is a blue-violet glow (red ~90-200, blue ~255)
                            // instead of the pink-magenta frame on the mainland map, so the
                            // magenta gate alone never lights it up. The tight blue/green gaps
                            // keep purple scenery and cyan-lit normal nodes out: measured on the
                            // live TW map the lit EX reads 0.11/0.09/0.13/0.53 while every unlit
                            // node and the cyan normal node stay at or below 0.01.
                            (blue >= VIOLET_MIN_BLUE &&
                                red >= VIOLET_MIN_RED &&
                                green <= VIOLET_MAX_GREEN &&
                                blue - green >= VIOLET_MIN_BLUE_GREEN_DELTA &&
                                red - green >= VIOLET_MIN_RED_GREEN_DELTA &&
                                blue - red >= VIOLET_MIN_BLUE_RED_DELTA)
                    if (isBrightPurple) activationPurple++
                    activationSamples++
                    if (inSideBand && !inLowerBand) {
                        if (isBrightPurple) {
                            upperSidePurple++
                            rowSidePurple++
                        }
                        upperSideSamples++
                        rowSideSamples++
                    }
                    if (inLowerBand) {
                        if (isBrightPurple) lowerPurple++
                        lowerSamples++
                    }
                }
                x += ACTIVE_GLOW_SAMPLE_STEP
            }
            if (y < lowerBandStart && rowSideSamples > 0) {
                if (rowSidePurple.toDouble() / rowSideSamples >= PURPLE_GLOW_ROW_MIN_RATIO) {
                    purpleSideRows++
                }
                sampledSideRows++
            }
            y += ACTIVE_GLOW_SAMPLE_STEP
        }
        return PurpleGlowEvidence(
            score = activationPurple.toDouble() / activationSamples.coerceAtLeast(1),
            rowCoverage = purpleSideRows.toDouble() / sampledSideRows.coerceAtLeast(1),
            sideScore = upperSidePurple.toDouble() / upperSideSamples.coerceAtLeast(1),
            lowerScore = lowerPurple.toDouble() / lowerSamples.coerceAtLeast(1),
        )
    }

    /** Bright magenta/violet frame pixel; same predicate as [activePurpleGlowEvidence]. */
    private fun isGlowLabelPurplePixel(red: Int, green: Int, blue: Int): Boolean =
        (red >= PURPLE_MIN_RED &&
            blue >= PURPLE_MIN_BLUE &&
            red - green >= PURPLE_MIN_RED_GREEN_DELTA &&
            blue - green >= PURPLE_MIN_BLUE_GREEN_DELTA) ||
            (blue >= VIOLET_MIN_BLUE &&
                red >= VIOLET_MIN_RED &&
                green <= VIOLET_MAX_GREEN &&
                blue - green >= VIOLET_MIN_BLUE_GREEN_DELTA &&
                red - green >= VIOLET_MIN_RED_GREEN_DELTA &&
                blue - red >= VIOLET_MIN_BLUE_RED_DELTA)

    /** Cyan glow pixel; same predicate as [activeCyanGlowEvidence]. */
    private fun isGlowLabelCyanPixel(red: Int, green: Int, blue: Int): Boolean =
        blue >= 180 && green >= 150 && blue - red >= 55 && green - red >= 25

    companion object {
        // Current map crops retain different animated backgrounds, so luminance correlation is
        // not stable across frames. Route/type/row matching, stable frames and page-transition
        // confirmation provide the action safety gates after this gradient-led detection.
        const val MIN_CONFIDENCE = 0.40
        /**
         * Directed frames allowed before the ladder drops the horizontal restriction.
         *
         * Measured over two live runs, a directed scan acquired the route target on 1 of 53 and
         * 1 of 50 frames — 2% in both — while typed acquired 40-79%. Per acquisition that is ~80 s
         * of directed against ~12 s of typed. One cheap aimed frame is still worth trying when
         * the camera fit is available; a second one just delays the rung that works.
         */
        private const val DIRECTED_MISS_FRAMES_BEFORE_EXPAND = 1
        private const val TYPED_MISS_FRAMES_BEFORE_FULL = 2
        /**
         * Full frames to spend before re-testing the camera-directed scan.
         *
         * Two full frames (~12 s) is long enough that a genuinely off-screen target has been
         * looked for properly, and short enough that a stuck run re-tests the cheap path every
         * few frames instead of never.
         */
        /**
         * How many frames a stalled ladder may serve from the last real scan before re-scanning.
         *
         * The memo is exact while the viewport is unchanged, but [isStableViewport] samples the
         * frame rather than comparing it whole, so a bounded re-scan keeps a change it sampled
         * past from stalling the run forever. At roughly 1.3 frames per second this holds for
         * about nine seconds.
         */
        private const val MAX_SCAN_MEMO_FRAMES = 12
        private const val MAX_EMPTY_SCAN_MEMO_FRAMES = 2
        /**
         * Windows whose centre is farther than this many column pitches from the tracker
         * prediction are dropped. Half a pitch keeps the predicted column plus the inner edge of
         * each neighbour, which absorbs a prediction error of about one node width.
         */
        private const val DIRECTED_CENTER_PITCH_TOLERANCE = 0.55
        /**
         * Proposal budget for the aiming modes, measured on the two node fixtures.
         *
         * 3+1 was tuned against the coarse offset grid. On the gap-free grid it finds the nodes
         * but localizes them badly: on node-target-missed the lower EVENT came back at y=612
         * where every richer mode agrees on 650, and on node-link at (664,188) against (689,176).
         * A crop offset by that much shifts the tap by the same amount, which is exactly the
         * failure that cost bundle 163307 three rejected taps on 连结#20602.
         *
         * 4+2 reproduces the expensive modes' positions exactly on both fixtures (~225 ms vs
         * ~180 ms). 6+2 and a colour alternative were also measured and changed neither the
         * detections nor their positions, so the budget stops here.
         */
        private const val DIRECTED_PLATFORM_PROPOSALS_PER_TEMPLATE = 4
        private const val DIRECTED_SILHOUETTE_PROPOSALS_PER_TEMPLATE = 2
        private const val MIN_CHANNEL_SCORE = 0.0
        private const val ACTIVE_OVERRIDE_MIN_SCORE = 0.28
        private const val ACTIVE_OVERRIDE_MIN_CHANNEL_SCORE = -0.08
        private const val MAX_DETECTIONS_PER_SEARCH_ANCHOR = 3
        private const val COLOR_GATE_TOP_TEMPLATE_COUNT = 4
        // Active nodes vary more because their glow and character/reward art animate. Inactive
        // candidates do not need that tolerance and are useful to topology only when both their
        // structure and color are clear; this keeps dark scenery out of the visual columns.
        private const val MIN_ACTIVE_COLOR_ROI_SCORE = 0.75
        private const val MIN_INACTIVE_COLOR_ROI_SCORE = 0.84
        private const val MIN_INACTIVE_GRADIENT_CONFIDENCE = 0.60
        private const val MIN_BOSS_GRADIENT_CONFIDENCE = 0.60
        private const val ACTIVE_TEMPLATE_TIE_MARGIN = 0.06
        private const val ACTIVE_GLOW_MIN_RATIO = 0.12
        private const val ACTIVE_GLOW_SAMPLE_STEP = 6
        private const val CYAN_GLOW_ROW_MIN_RATIO = 0.08
        private const val CYAN_GLOW_FULL_COVERAGE_RATIO = 0.30
        private const val PURPLE_GLOW_SIDE_BAND_PERCENT = 18
        private const val PURPLE_GLOW_LOWER_BAND_PERCENT = 68
        private const val PURPLE_GLOW_ROW_MIN_RATIO = 0.04
        private const val PURPLE_MIN_RED = 220
        private const val PURPLE_MIN_BLUE = 160
        private const val PURPLE_MIN_RED_GREEN_DELTA = 70
        private const val PURPLE_MIN_BLUE_GREEN_DELTA = 30
        // Blue-violet activation frame used by TW's EXTREME node.
        private const val VIOLET_MIN_BLUE = 200
        private const val VIOLET_MIN_RED = 90
        private const val VIOLET_MAX_GREEN = 110
        private const val VIOLET_MIN_BLUE_GREEN_DELTA = 110
        private const val VIOLET_MIN_RED_GREEN_DELTA = 35
        private const val VIOLET_MIN_BLUE_RED_DELTA = 60
        private val SEMANTIC_FALLBACK_NODE_TYPES = setOf(
            LabyrinthNodeTypes.NORMAL_BATTLE,
            LabyrinthNodeTypes.EX_BATTLE,
            LabyrinthNodeTypes.EVENT,
            LabyrinthNodeTypes.RELIC,
        )
        private const val SEMANTIC_FALLBACK_GRADIENT_WEIGHT = 0.75
        private const val SEMANTIC_FALLBACK_COLOR_WEIGHT = 0.25
        private const val NORMAL_FALLBACK_CYAN_GLOW_MIN_RATIO = 0.14
        private const val NORMAL_FALLBACK_DARK_MIN_RATIO = 0.15
        private const val NORMAL_FALLBACK_RED_MIN_RATIO = 0.03
        private const val NORMAL_FALLBACK_GRADIENT_MIN_SCORE = 0.34
        private const val NORMAL_FALLBACK_COLOR_MIN_SCORE = 0.75
        private const val EX_FALLBACK_PURPLE_GLOW_MIN_RATIO = 0.08
        private const val EX_FALLBACK_LOWER_MAGENTA_MIN_RATIO = 0.25
        private const val EX_FALLBACK_MAGENTA_MIN_RATIO = 0.15
        private const val EX_FALLBACK_RED_MIN_RATIO = 0.10
        private const val EX_FALLBACK_GRADIENT_MIN_SCORE = 0.20
        private const val EX_FALLBACK_COLOR_MIN_SCORE = 0.62
        private const val EVENT_FALLBACK_CYAN_GLOW_MIN_RATIO = 0.12
        private const val EVENT_FALLBACK_CYAN_ROW_MIN_COVERAGE = 0.30
        private const val EVENT_FALLBACK_YELLOW_MIN_RATIO = 0.20
        private const val EVENT_FALLBACK_GRADIENT_MIN_SCORE = 0.28
        private const val EVENT_FALLBACK_COLOR_MIN_SCORE = 0.76
        private const val EVENT_FALLBACK_YELLOW_CONFIDENCE_WEIGHT = 0.30
        private const val RELIC_FALLBACK_CYAN_GLOW_MIN_RATIO = 0.20
        private const val RELIC_FALLBACK_CYAN_ROW_MIN_COVERAGE = 0.55
        private const val RELIC_FALLBACK_ICON_CYAN_MIN_RATIO = 0.40
        private const val RELIC_FALLBACK_ICON_DARK_MAX_RATIO = 0.05
        private const val RELIC_FALLBACK_GRADIENT_MIN_SCORE = 0.18
        private const val RELIC_FALLBACK_COLOR_MIN_SCORE = 0.86
        private const val FAR_LEFT_CENTER_X_RATIO = 0.31
        private const val FAR_LEFT_PEER_X_RATIO = 0.75
        private const val FAR_LEFT_PEER_MIN_Y_RATIO = 0.45
        private const val FAR_LEFT_ISOLATED_MIN_CONFIDENCE = 0.55
        private const val FAR_LEFT_ISOLATED_MIN_GLOW_SCORE = 0.18
        // Difficulty-label band inside a 280x350 node crop (measured dx 26..82, dy 220..291) and
        // the coarse search grid. Real labels scored >= 0.78 while scenery and other node types
        // stayed <= 0.35, so 0.70 with a 0.10 margin between NORMAL and EXTREME leaves room.
        private const val BATTLE_LABEL_REFERENCE_WIDTH = 280.0
        private const val BATTLE_LABEL_BAND_LEFT = -30
        private const val BATTLE_LABEL_BAND_RIGHT = 140
        private const val BATTLE_LABEL_BAND_TOP = 150
        private const val BATTLE_LABEL_BAND_BOTTOM = 340
        private const val BATTLE_LABEL_COARSE_STEP = 8
        private const val BATTLE_LABEL_MAX_CLIMB_MOVES = 8
        private const val BATTLE_LABEL_MIN_SCORE = 0.70
        private const val BATTLE_LABEL_MIN_MARGIN = 0.10
        // Label-anchored recovery geometry inside a 280x350 crop. On TW the capsule top sits about
        // half a card height below the card's top and ~0.26H above the platform bottom that also
        // closes the canonical structural crop. Reporting the card rect as labelTop - 0.50H puts
        // getBaseClickPosition's 0.32 point at labelTop - 0.18H (mid card) instead of over the
        // neighbouring card above; the glow probe keeps its bottom at labelTop + 0.26H so the
        // activation frame still overlaps the side/lower purple and cyan sample bands.
        private const val BATTLE_LABEL_CARD_TOP_OFFSET_RATIO = 0.50
        private const val BATTLE_LABEL_GLOW_BOTTOM_OFFSET_RATIO = 0.26
        // Glow-frame prefilter for the label-anchored recovery of an avatar-covered card. The
        // sampled ratios approximate activePurpleGlowEvidence/activeCyanGlowEvidence with a
        // slightly looser gate; the full evidence functions and detectBattleLabel decide later.
        private const val GLOW_LABEL_PURPLE_MIN_RATIO = 0.05
        private const val GLOW_LABEL_PURPLE_SIDE_MIN_RATIO = 0.05
        private const val GLOW_LABEL_PURPLE_LOWER_MIN_RATIO = 0.04
        private const val GLOW_LABEL_CYAN_MIN_RATIO = 0.11
        private const val MAX_GLOW_LABEL_CANDIDATES = 4
        private fun isBattleNodeType(blockType: Int): Boolean =
            blockType == LabyrinthNodeTypes.NORMAL_BATTLE || blockType == LabyrinthNodeTypes.EX_BATTLE
        private fun blockTypeForTemplate(templateId: String): Int? = when {
            templateId.startsWith("node.ex_battle.") -> LabyrinthNodeTypes.EX_BATTLE
            templateId.startsWith("node.normal_battle.") -> LabyrinthNodeTypes.NORMAL_BATTLE
            templateId.startsWith("node.link.") -> LabyrinthNodeTypes.LINK
            templateId.startsWith("node.relic.") -> LabyrinthNodeTypes.RELIC
            templateId.startsWith("node.event.") -> LabyrinthNodeTypes.EVENT
            templateId.startsWith("node.shop.") -> LabyrinthNodeTypes.SHOP
            templateId.startsWith("node.boss.") -> LabyrinthNodeTypes.BOSS
            templateId == "node.clear" -> LabyrinthNodeTypes.CLEAR
            else -> null
        }
    }
}

private data class SemanticFallbackMatch(
    val templateId: String,
    val gradientScore: Double,
    val colorScore: Double,
)

/** High-confidence NORMAL/EXTREME difficulty label found below a TW battle node card. */
internal data class BattleLabelEvidence(
    val blockType: Int,
    val score: Double,
    /** Matched capsule position in frame pixels; null when no label was located. */
    val labelRect: EntryPixelRect? = null,
)

/** Best single-pixel label match: score plus the crop-relative offset of the matched capsule. */
private data class LabelMatch(
    val score: Double,
    val dx: Int,
    val dy: Int,
    val width: Int,
    val height: Int,
)

/** Candidate card crop whose activation frame passed the cheap color-integral prefilter. */
private data class GlowLabelCandidate(
    val rect: EntryPixelRect,
    val column: Int,
    val score: Double,
)

/**
 * Integral image of a boolean color mask sampled every [step] pixels. Built from the sampled
 * glow grid so a candidate frame ratio costs a handful of additions instead of a pixel sweep.
 */
private class SampledColorMaskIntegral(
    val step: Int,
    val cols: Int,
    val rows: Int,
    val sums: IntArray,
) {
    /** Number of sampled mask pixels inside the half-open rect [left, right) x [top, bottom). */
    fun rectSum(left: Int, top: Int, right: Int, bottom: Int): Int {
        if (right <= left || bottom <= top) return 0
        val x0 = ceilDividePositive(left, step).coerceIn(0, cols)
        val x1 = ceilDividePositive(right, step).coerceIn(0, cols)
        val y0 = ceilDividePositive(top, step).coerceIn(0, rows)
        val y1 = ceilDividePositive(bottom, step).coerceIn(0, rows)
        if (x1 <= x0 || y1 <= y0) return 0
        val stride = cols + 1
        return sums[y1 * stride + x1] - sums[y0 * stride + x1] -
            sums[y1 * stride + x0] + sums[y0 * stride + x0]
    }

    companion object {
        fun build(
            frame: PixelImage,
            step: Int,
            matches: (red: Int, green: Int, blue: Int) -> Boolean,
        ): SampledColorMaskIntegral {
            val cols = (frame.width + step - 1) / step
            val rows = (frame.height + step - 1) / step
            val stride = cols + 1
            val sums = IntArray((rows + 1) * stride)
            for (row in 0 until rows) {
                val y = row * step
                val rowBase = (row + 1) * stride
                val previousBase = row * stride
                var rowSum = 0
                for (col in 0 until cols) {
                    val color = frame[col * step, y]
                    val red = (color ushr 16) and 0xff
                    val green = (color ushr 8) and 0xff
                    val blue = color and 0xff
                    if (matches(red, green, blue)) rowSum++
                    sums[rowBase + col + 1] = sums[previousBase + col + 1] + rowSum
                }
            }
            return SampledColorMaskIntegral(step, cols, rows, sums)
        }
    }
}

private fun ceilDividePositive(value: Int, divisor: Int): Int =
    if (value <= 0) 0 else (value + divisor - 1) / divisor

private data class CyanGlowEvidence(
    val score: Double,
    val rowCoverage: Double,
)

private data class PurpleGlowEvidence(
    val score: Double,
    val rowCoverage: Double,
    val sideScore: Double,
    val lowerScore: Double,
)

private const val NODE_COLOR_ROI_START_RATIO = 0.30
private const val NODE_COLOR_ROI_END_RATIO = 0.78
private const val NODE_COLOR_ROI_MAX_SAMPLES = 750.0
private const val NODE_COLOR_ROI_MIN_ALPHA = 220
private const val NODE_COLOR_ROI_MIN_SAMPLES = 40
private const val NODE_COLOR_MAX_CHANNEL_DISTANCE = 255.0 * 3.0
private const val ACTIVE_ICON_ROI_LEFT_PERCENT = 22
private const val ACTIVE_ICON_ROI_RIGHT_PERCENT = 78
private const val ACTIVE_ICON_ROI_TOP_PERCENT = 10
private const val ACTIVE_ICON_ROI_BOTTOM_PERCENT = 52
private const val ACTIVE_LOWER_ROI_LEFT_PERCENT = 10
private const val ACTIVE_LOWER_ROI_RIGHT_PERCENT = 90
private const val ACTIVE_LOWER_ROI_TOP_PERCENT = 65
private const val ACTIVE_LOWER_ROI_BOTTOM_PERCENT = 94
private const val ACTIVE_COLOR_SAMPLE_STEP = 6
private const val ACTIVE_COLOR_MIN_SAMPLES = 40
private const val ACTIVE_TYPE_CONFIDENCE_BASE = 0.40
private const val ACTIVE_TYPE_MAX_CONFIDENCE = 0.99
/**
 * 节点模板集合
 */
class NodeTemplateSet private constructor(
    val templates: Map<String, PixelImage>,
    internal val gradientTemplates: Map<String, PixelImage>,
    internal val platformTemplates: Map<String, PixelImage>,
    /** Difficulty name crops (NORMAL / EXTREME) printed under TW battle node cards, keyed by block type. */
    internal val battleLabelTemplates: Map<Int, PixelImage>,
) {
    constructor(
        templates: Map<String, PixelImage>,
        battleLabelTemplates: Map<Int, PixelImage> = emptyMap(),
    ) : this(
        templates = templates,
        gradientTemplates = templates.mapValues { (templateId, template) ->
            template.withoutBottomHud(templateId)
        },
        platformTemplates = templates.mapValues { (_, template) ->
            val masked = template.pixels.copyOf()
            for (y in 0 until template.height) {
                if (y < template.height * 0.40 || y >= template.height * 0.78) {
                    for (x in 0 until template.width) masked[y * template.width + x] = 0
                }
            }
            PixelImage(template.width, template.height, masked)
        },
        battleLabelTemplates = battleLabelTemplates,
    )

    internal fun filterKeys(
        predicate: (String) -> Boolean,
    ): NodeTemplateSet = NodeTemplateSet(
        templates = templates.filterKeys(predicate),
        gradientTemplates = gradientTemplates.filterKeys(predicate),
        platformTemplates = platformTemplates.filterKeys(predicate),
        battleLabelTemplates = battleLabelTemplates,
    )
}

/**
 * Legacy `.bottom` captures include the fixed retreat/return buttons below the physical node.
 * Those controls are identical at every map position and can therefore create a high-confidence
 * EVENT candidate over empty scenery. Keep the original image for the node-body color gate, but
 * make the HUD band transparent in the copy consumed by [GradientTemplateMatcher].
 */
private fun PixelImage.withoutBottomHud(templateId: String): PixelImage {
    if (!templateId.endsWith(".bottom")) return this
    val firstHudRow = (height * BOTTOM_TEMPLATE_NODE_BODY_RATIO).toInt().coerceIn(1, height)
    val masked = pixels.copyOf()
    for (y in firstHudRow until height) {
        val rowStart = y * width
        for (x in 0 until width) {
            masked[rowStart + x] = masked[rowStart + x] and 0x00ffffff
        }
    }
    return PixelImage(width, height, masked)
}

private const val BOTTOM_TEMPLATE_NODE_BODY_RATIO = 0.78

/**
 * Most map templates distinguish active (reachable) and inactive nodes. EX and Boss currently
 * only have shared templates, so they remain eligible and are still protected by route matching.
 */
internal fun isNodeTemplateClickable(templateId: String, blockType: Int): Boolean {
    if (!LabyrinthNodeTypes.isClickable(blockType)) return false
    if (blockType == LabyrinthNodeTypes.EX_BATTLE || blockType == LabyrinthNodeTypes.BOSS) return true
    return ".inactive" !in templateId
}

/** Templates explicitly captured from a cyan-active node must also carry local glow evidence. */
internal fun isExplicitActiveNodeTemplate(templateId: String): Boolean = ".active" in templateId

/** Boss and clear markers use their own larger map anchors and must not compete with regular nodes. */
internal fun isRegularNodeTemplate(templateId: String): Boolean =
    !templateId.startsWith("node.boss.") && templateId != "node.clear"

/**
 * The far-left edge is occupied by the current node, game HUD and the automation overlay. Active
 * destination columns can still move as far left as x=320 on a 1920 frame, so their 280px search
 * crop has a center near x=400. A 22% cutoff discarded that legitimate column before semantic
 * validation; keep only the truly overlay-dominated strip excluded.
 */
/** Same first maximum as filterKeys(predicate).maxByOrNull { it.value }, with no filtered map. */
internal inline fun Map<String, Double>.strongestNodeEntryMatching(
    predicate: (String) -> Boolean,
): Map.Entry<String, Double>? {
    var best: Map.Entry<String, Double>? = null
    for (entry in entries) {
        if (!predicate(entry.key)) continue
        val previous = best
        if (previous == null || entry.value.compareTo(previous.value) > 0) best = entry
    }
    return best
}

/** Lets the per-frame classification memo store a real null result instead of recomputing it. */
private class Optional(val value: NodeClassification?)

/**
 * The [limit] highest-scoring rectangles, best first.
 *
 * Same result as `map { it to score(it) }.sortedByDescending { it.second }.take(limit).map { it.first }`,
 * including the stable-sort tie rule that keeps the earlier rectangle. That expression ran once per
 * template per search anchor over the whole rectangle pool, so it boxed a pair per rectangle and
 * then fully sorted the pool to keep eight of it: about 170k pairs and 380 throwaway lists for a
 * single 1080p frame with a typed hint (~5 MB), which is why the device logged roughly three
 * garbage collections a second during node selection while the heap sat at 9% free. Selecting into
 * a fixed buffer allocates nothing per rectangle and never sorts what it discards.
 */
internal inline fun List<EntryPixelRect>.topRectsByScore(
    limit: Int,
    score: (EntryPixelRect) -> Double,
): List<EntryPixelRect> {
    if (limit <= 0 || isEmpty()) return emptyList()
    val bestRects = arrayOfNulls<EntryPixelRect>(limit)
    val bestScores = DoubleArray(limit)
    var filled = 0
    for (rect in this) {
        val value = score(rect)
        // A score that cannot displace the current worst is discarded outright; on a tie the
        // rectangle already held keeps the slot, which is what the stable sort did.
        if (filled == limit && value <= bestScores[limit - 1]) continue
        var slot = minOf(filled, limit - 1)
        while (slot > 0 && bestScores[slot - 1] < value) {
            bestScores[slot] = bestScores[slot - 1]
            bestRects[slot] = bestRects[slot - 1]
            slot--
        }
        bestScores[slot] = value
        bestRects[slot] = rect
        if (filled < limit) filled++
    }
    return List(filled) { bestRects[it]!! }
}

internal fun isInsideRegularNodeRecognitionRegion(rect: EntryPixelRect, frameWidth: Int): Boolean {
    if (frameWidth <= 0) return false
    val centerX = rect.left + rect.width / 2
    return centerX >= frameWidth * REGULAR_NODE_MIN_CENTER_X_RATIO
}

private const val REGULAR_NODE_MIN_CENTER_X_RATIO = 0.20

private fun EntryPixelRect.offsetInside(
    offsetX: Int,
    offsetY: Int,
    frameWidth: Int,
    frameHeight: Int,
): EntryPixelRect? {
    val left = left + offsetX
    val top = top + offsetY
    if (left < 0 || top < 0 || left + width > frameWidth || top + height > frameHeight) return null
    return EntryPixelRect(left, top, width, height)
}

/**
 * Whether a node's purple aura says it is selectable right now.
 *
 * The aura is an animation, so a single frame samples it at an arbitrary phase and the four
 * measurements rise and fall together. The thresholds therefore have to sit below the trough of a
 * lit node, not inside its range — an unlit node reads ~0.00 on all four, so there is room.
 *
 * 2026-09-20 bundle 142732 measured EX战斗#40301 over 14 node frames, against the normal-battle
 * crops of those same frames:
 *
 *     metric         unlit crops     this lit node
 *     score          0.00 .. 0.02    0.04 .. 0.18
 *     sideScore      0.00            0.04 .. 0.14
 *     lowerScore     0.00 .. 0.03    0.04 .. 0.21
 *     rowCoverage    0.00            0.28 .. 0.53
 *
 * The old gates (0.06 / 0.06 / 0.05 / 0.30) each cut through the lit range, so the node read as
 * selectable on 3 of 14 frames. Requiring three *consecutive* selectable frames before tapping
 * then turned a flickering gate into no tap at all for ten minutes.
 */
internal fun labyrinthNodePurpleActivation(
    score: Double,
    sideScore: Double,
    lowerScore: Double,
    rowCoverage: Double,
): Boolean = score >= LABYRINTH_PURPLE_ACTIVE_GLOW_MIN_RATIO &&
    sideScore >= LABYRINTH_PURPLE_ACTIVE_SIDE_MIN_RATIO &&
    lowerScore >= LABYRINTH_PURPLE_ACTIVE_LOWER_MIN_RATIO &&
    rowCoverage >= LABYRINTH_PURPLE_ACTIVE_ROW_MIN_COVERAGE

internal const val LABYRINTH_PURPLE_ACTIVE_GLOW_MIN_RATIO = 0.035
internal const val LABYRINTH_PURPLE_ACTIVE_SIDE_MIN_RATIO = 0.035
internal const val LABYRINTH_PURPLE_ACTIVE_LOWER_MIN_RATIO = 0.030
internal const val LABYRINTH_PURPLE_ACTIVE_ROW_MIN_COVERAGE = 0.22
