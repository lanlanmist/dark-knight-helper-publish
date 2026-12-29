package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.core.AppAssets

/**
 * Per visible title, at most three crop variants. Reads advance on completion, with backstops
 * for a silent engine and for repeated fingerprint changes that invalidate the reads.
 *
 * OCR runs on one shared serial queue at 2-5 s per read, so a fixed 3 s-per-round wall clock
 * retired titles whose only read was still in flight: 2026-09-21 bundle 134750 shows all three
 * shop titles stuck at READING with no text, yet ticked round 1 -> 2 -> 3 on a 3 s cadence and
 * were marked EXHAUSTED, closing the shop after just one or two purchases.
 */
internal class LabyrinthShopCategoryResolution {
    private data class State(val fingerprint: Long, var attempt: Int = 0, var variantStartedAt: Long,
        var lastRead: RelicOcrScheduler.Read? = null)
    private data class JitterState(val firstSeenAt: Long, var lastFingerprint: Long, var transitions: Int = 0) {
        fun record(fingerprint: Long) {
            if (lastFingerprint == fingerprint) return
            lastFingerprint = fingerprint
            transitions++
        }

        fun isExhausted(now: Long): Boolean =
            transitions >= MAX_FINGERPRINT_TRANSITIONS && now - firstSeenAt >= SLOT_JITTER_BUDGET_MILLIS
    }

    private val slots = mutableMapOf<String, State>()
    private val jitter = mutableMapOf<String, JitterState>()
    private val variant2Churn = mutableMapOf<String, JitterState>()

    /** When each slot first showed a nameless imprint; see [labelGraceOpen]. */
    private val labelGraceStartedAt = mutableMapOf<String, Long>()

    fun clear() {
        slots.clear()
        jitter.clear()
        variant2Churn.clear()
        labelGraceStartedAt.clear()
    }

    fun resetSlot(slot: String) {
        slots.remove(slot)
        jitter.remove(slot)
        variant2Churn.remove(slot)
        labelGraceStartedAt.remove(slot)
    }

    /** A role imprint whose role name OCR did not recover, so it cannot be bought yet. */
    fun needsRoleName(item: LabyrinthShopItemMatch): Boolean =
        item.kind == LabyrinthShopItemKind.ROLE_IMPRINT && item.roleImprintLabel.isNullOrBlank()

    /**
     * A nameless imprint is not yet "unidentifiable": the remaining crop variants get one bounded
     * grace window to read its role name before the shop policy may end the visit.
     *
     * Timed on the wall clock rather than on [attempt] because a changing title fingerprint
     * resets the variant counter, which would otherwise keep a visit parked for ever.
     */
    fun labelGraceOpen(slot: String, now: Long): Boolean {
        val startedAt = labelGraceStartedAt.getOrPut(slot) { now }
        return now - startedAt < LABEL_GRACE_MILLIS
    }

    /** The current crop-variant index (0..[MAX_ATTEMPTS]), including exhaustion from jitter. */
    fun attempt(slot: String, fingerprint: Long, now: Long): Int {
        jitter.getOrPut(slot) { JitterState(now, fingerprint) }.record(fingerprint)
        val state = slots[slot]?.takeIf { it.fingerprint == fingerprint }
            ?: State(fingerprint, variantStartedAt = now).also {
                slots[slot] = it
                variant2Churn.remove(slot)
            }
        return if (isJitterExhausted(slot, now)) MAX_ATTEMPTS else state.attempt
    }

    /** The expanded crop can change even while the title is stable. It shares the slot's time budget. */
    fun noteVariantChurn(slot: String, ocrFingerprint: Long, now: Long): Int {
        val title = jitter.getValue(slot)
        variant2Churn.getOrPut(slot) { JitterState(title.firstSeenAt, ocrFingerprint) }.record(ocrFingerprint)
        return if (isJitterExhausted(slot, now)) MAX_ATTEMPTS else slots.getValue(slot).attempt
    }

    fun isJitterExhausted(slot: String, now: Long): Boolean =
        jitter[slot]?.isExhausted(now) == true || variant2Churn[slot]?.isExhausted(now) == true

    fun exhaustedRead(slot: String): RelicOcrScheduler.Read? = slots[slot]?.lastRead

    /**
     * Retire the current variant and move to the next only when its OCR actually finished
     * ([completed]), or when the OCR engine itself has gone silent for
     * [ENGINE_SILENT_BACKSTOP_MILLIS].
     *
     * [engineLastCompletedAt] is the last time *any* slot got an answer. Timing this slot alone
     * would be wrong: reads share one serial queue, so a title queued behind the other two waits
     * for their reads even on a healthy device. Bundle 134750 measured completion-to-completion
     * gaps with a p90 of 5.4 s, which puts the third slot's turn ~16 s out; a per-variant clock
     * set below that retires titles whose only read has not run yet, which is the very bug this
     * class was fixed for. Engine liveness has no such queue component.
     */
    fun noteVariantOutcome(
        slot: String,
        fingerprint: Long,
        variant: Int,
        completed: Boolean,
        engineLastCompletedAt: Long,
        now: Long,
        engineLastStartedAt: Long = Long.MIN_VALUE,
        read: RelicOcrScheduler.Read? = null,
    ) {
        val state = slots[slot]?.takeIf { it.fingerprint == fingerprint } ?: return
        if (variant != state.attempt || state.attempt >= MAX_ATTEMPTS) return
        val lastProgress = maxOf(state.variantStartedAt, engineLastCompletedAt, engineLastStartedAt)
        if (completed || now - lastProgress >= ENGINE_SILENT_BACKSTOP_MILLIS) {
            state.lastRead = read
            state.attempt++
            state.variantStartedAt = now
        }
    }

    fun resolve(item: LabyrinthShopItemMatch, text: String?, evidenceId: Long?, attempt: Int): LabyrinthShopItemMatch {
        val imprint = LabyrinthShopItemText.looksLikeRoleImprint(text)
        val label = LabyrinthShopItemText.roleImprintLabel(text)
        val relicMatch = when {
            imprint -> null
            text.isNullOrBlank() -> item.relicMatch
            else -> resolveRelic(item, text)
        }
        val ready = imprint || (!text.isNullOrBlank() && relicMatch?.recognized == true)
        return item.copy(
            kind = when {
                imprint -> LabyrinthShopItemKind.ROLE_IMPRINT
                ready -> LabyrinthShopItemKind.RELIC
                else -> LabyrinthShopItemKind.UNKNOWN
            },
            relicMatch = relicMatch,
            roleImprintLabel = label,
            imprintLabelPending = false,
            choiceRoleImprint = imprint && LabyrinthShopItemText.isChoiceRoleImprint(text),
            titleText = text,
            titleEvidenceId = evidenceId,
            categoryState = when {
                ready -> LabyrinthShopCategoryState.READY
                attempt >= MAX_ATTEMPTS -> LabyrinthShopCategoryState.EXHAUSTED
                else -> LabyrinthShopCategoryState.READING
            },
            categoryAttempt = minOf(attempt + 1, MAX_ATTEMPTS),
        )
    }

    private fun resolveRelic(item: LabyrinthShopItemMatch, text: String): LabyrinthRelicMatch? {
        val match = item.relicMatch ?: return null
        if (match.recognized) return match
        val candidateId = match.suspectedRelicId?.takeIf { match.confidence >= item.minRelicConfidence } ?: return match
        val relic = relicsByTitle[titleKey(text)]?.singleOrNull()
            ?.takeIf { it.id == candidateId } ?: return match
        return match.copy(
            relicId = relic.id,
            displayName = relic.name,
            attribute = relic.templateAttribute(),
            attributeBonus = relic.markBonus,
            effect = relic.effect,
            rarity = relic.rarity.toIntOrNull() ?: 0,
        )
    }

    companion object {
        const val MAX_ATTEMPTS = 3
        private const val MAX_FINGERPRINT_TRANSITIONS = 3
        private const val SLOT_JITTER_BUDGET_MILLIS = 10_000L

        /**
         * Taiwan shop titles (master.mdb `v1_cf4d232d…`, 109 rows, 2026-12-26). The workbook keeps
         * the Japanese name, so without these the shop title cannot confirm a low-margin TW relic
         * icon. Verified against the D6 shop pages (`docs/tw-jp-research.md` §3.5).
         */
        private val twTitles = mapOf(
            "11001" to "加速玉飾",
            "11002" to "水蓮之盾",
            "11003" to "青輝之環",
            "11004" to "冷玉法杖",
            "11005" to "踏風之鞋",
            "12001" to "紫晶比薩利歐",
            "12002" to "魔杖梅吉那耶",
            "12003" to "暗劍劇毒",
            "12004" to "破防帽消解",
            "12005" to "崩刀山崎",
            "13001" to "殺手長矛",
            "13002" to "賞花之刀",
            "13003" to "劈裂拳套",
            "13004" to "暴擊之弓",
            "13005" to "吸收手斧",
            "14001" to "強化寶石",
            "14002" to "抗鐵板甲",
            "14003" to "抗魔禮服",
            "14004" to "蛇紋之劍",
            "14005" to "防守護甲",
            "15001" to "回生杖",
            "15002" to "豐命輪",
            "15003" to "鐵防甲",
            "15004" to "魔封衣",
            "15005" to "再生手鐲",
            "21001" to "流烈耳飾",
            "21002" to "星淚之輝盾",
            "21003" to "蒼珠手鐲",
            "21004" to "星光儀杖",
            "21005" to "疾風之翼鞋",
            "22001" to "闇至寶阿諾瑪里拉",
            "22002" to "邪眼杖末日",
            "22003" to "影刃劍普拉爾",
            "22004" to "薔薇飾帽消除",
            "22005" to "斬赤刃分割",
            "23001" to "死亡之槍",
            "23002" to "焰紅太刀",
            "23003" to "破空拳套",
            "23004" to "天擊之弓",
            "23005" to "吸收戰斧",
            "24001" to "進化耳環",
            "24002" to "紅反鋼盔甲",
            "24003" to "聖減術大地禮服",
            "24004" to "炎王絕劍",
            "24005" to "櫻監牢戰衣",
            "25001" to "創世綠杖",
            "25002" to "空命護珠",
            "25003" to "鋼裝堅鎧",
            "25004" to "魔護靈裝",
            "25005" to "綠護盾環",
            "30001" to "元素激流寶珠",
            "31001" to "瞬閃蝶之月飾",
            "31002" to "海寶華之煌盾",
            "31003" to "碧貴石之聖輪",
            "31004" to "永天鏡之王笏",
            "31005" to "熾天使之翔鞋",
            "31006" to "風神的護風恩寵",
            "32001" to "幻獸飾誘惑",
            "32002" to "深淵蝕杖詛咒",
            "32003" to "滅刻凶刃猛毒",
            "32004" to "燦然御纏阿諾拉\u2027貝拉",
            "32005" to "斷壁鎖刃碎片",
            "32006" to "霜影虛裝深淵大帝",
            "33001" to "致命長鉞",
            "33002" to "終局之刀",
            "33003" to "大地解構函式",
            "33004" to "審判之弓",
            "33005" to "收割之斧",
            "33006" to "天堂拳套",
            "34001" to "極醒護身符",
            "34002" to "拒絕斷刃的白銀",
            "34003" to "緋華榮華的石榴",
            "34004" to "霸光帝龍的榮光",
            "34005" to "華舞玲瓏的花之撫子",
            "34006" to "天戴冠的頂點之劍",
            "35001" to "妖精靈杖\u2027癒光",
            "35002" to "泉湧命環\u2027豐穰",
            "35003" to "白光輝鎧\u2027斷壁",
            "35004" to "幽玄煌裝\u2027絕魔",
            "35005" to "輪迴之翡翠珠輪",
            "35006" to "天命授環\u2027伊邪那",
            "40001" to "公主之力",
            "40002" to "星素爆發",
            "40003" to "咲戀育幼院戰鬥狀態",
            "40004" to "信仰騎士",
            "40005" to "拉比林斯專家",
            "40006" to "輝煌的慈樂之音",
            "40007" to "殘虐之夜",
            "40008" to "伊麗莎白守護者",
            "40009" to "高貴紫藤",
            "40010" to "兵法二海一流",
            "40011" to "羈絆蝴蝶結",
            "40012" to "琉球犬甲歌",
            "40013" to "森林和諧",
            "40014" to "致命魅惑",
            "50001" to "公主附魔",
            "50002" to "破曉吐息",
            "50003" to "咲戀育幼院之崇高",
            "50004" to "誓約慶典",
            "50005" to "拉比林斯之主",
            "50006" to "Voice For You",
            "50007" to "惡魔恐懼",
            "50008" to "橡實之魂",
            "50009" to "利維坦的呼喚",
            "50010" to "薔薇束帶",
            "50011" to "特技跑鞋",
            "50012" to "公主殿下親衛隊招募員",
            "50013" to "命運流星",
            "50014" to "絲絨唇膏",
        )

        /**
         * Whitespace-free title key. The TW master writes the middle dot as U+2027 while the
         * game renders U+00B7, so every dot variant folds to one before lookup.
         */
        private val titleDots = Regex("[\u2027\u30fb\uff65\u2022]")

        private fun titleKey(text: String): String =
            LabyrinthShopItemText.withoutWhitespace(text).replace(titleDots, "\u00b7")

        private val relicsByTitle by lazy {
            // The workbook carries the Japanese name. Include the exact titles seen in CN and TW shops.
            val cnTitles = mapOf("21001" to "流烈耳饰")
            LabyrinthRelicTemplateLoader(AppAssets()).loadRelics().flatMap { relic ->
                listOfNotNull(relic.name, cnTitles[relic.id], twTitles[relic.id])
                    .map(::titleKey)
                    .filter(String::isNotEmpty)
                    .distinct()
                    .map { title -> title to relic }
            }.groupBy({ it.first }, { it.second })
        }

        /**
         * How long the whole OCR engine may produce nothing before a waiting title gives up its
         * current crop. Roughly three times the slowest single read observed on the reporting
         * device (6.4 s), so only a genuinely stalled engine trips it.
         */
        private const val ENGINE_SILENT_BACKSTOP_MILLIS = 20_000L
        /**
         * How long a nameless imprint keeps its crop variants in play. Two banner reads (2-5 s
         * each) plus the queue wait have to fit, but a visit must never park on a title the OCR
         * simply cannot read: the 2026-11-09 bundle showed 职能印记 with no role name, which used
         * to close the shop with coins and a purchasable imprint still on the shelf.
         */
        private const val LABEL_GRACE_MILLIS = 12_000L
    }
}
