package com.landosol.toolbox.gamedata

/**
 * 内置资源包（`assets/resource-packs/<packId>/`）的统一入口。
 *
 * 国服（B 服/渠道服）沿用 `cn-bilibili`；台服（So-net）资源包为 `tw-sonet`。
 * 所有资产路径都写成 `resource-packs/<packId>/<relative>`，默认仍指向 `cn-bilibili`，
 * 因此未切换服务器时行为与改造前完全一致。
 */
object ResourcePacks {
    const val CN_BILIBILI = "cn-bilibili"
    const val TW_SONET = "tw-sonet"
    const val DEFAULT_ID = CN_BILIBILI

    /** 进程环境变量：启动时指定资源包（`cn-bilibili` / `tw-sonet`），未设置时用 [DEFAULT_ID]。 */
    const val PACK_ENV = "DK_RESOURCE_PACK"
    val KNOWN_IDS: List<String> = listOf(CN_BILIBILI, TW_SONET)

    /** 当前生效的资源包 ID；台服适配时切到 [TW_SONET]。 */
    @Volatile
    var activeId: String = DEFAULT_ID

    /** 已知资源包 ID 原样返回（去首尾空白），空或未知值回退到 [DEFAULT_ID]。 */
    fun resolveId(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        return if (trimmed in KNOWN_IDS) trimmed else DEFAULT_ID
    }

    /** 进程启动时调用一次（总控与 Worker 均在 `main` 开头）：按 [PACK_ENV] 切换 [activeId]，返回生效 ID。 */
    fun applyEnvironment(raw: String? = System.getenv(PACK_ENV)): String {
        val resolved = resolveId(raw)
        activeId = resolved
        return resolved
    }

    /** `resource-packs/<packId>`，不带尾部斜杠。 */
    fun root(packId: String = activeId): String {
        require(packId.isNotBlank()) { "Resource pack id is blank" }
        return "resource-packs/$packId"
    }

    /** `resource-packs/<packId>/<relative>`；[relative] 前导斜杠会被去掉。 */
    fun asset(relative: String, packId: String = activeId): String {
        val trimmed = relative.trimStart('/')
        require(trimmed.isNotEmpty()) { "Resource pack relative path is empty" }
        return "${root(packId)}/$trimmed"
    }
}
