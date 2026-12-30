package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.core.logging.LogRedactor
import com.landosol.toolbox.desktop.shared.OcrRecognizedBox
import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
enum class LabyrinthEntryRedundancyKind {
    /** 数据/资源下载确认弹窗（优先选无语音，否则确认/下载）。 */
    DOWNLOAD_PROMPT,

    /** 数据/资源下载进度画面（等待推进，不点击，并放宽入口总超时）。 */
    DOWNLOAD_IN_PROGRESS,

    /** 下载失败/网络异常重试弹窗（不含「返回标题」）。 */
    DOWNLOAD_RETRY_PROMPT,

    /** 网络连接错误弹窗（如台服「錯誤代碼：1-2-0」→「前往標題」），交由会话恢复回标题重登。 */
    NETWORK_ERROR_PROMPT,

    /** 剧情/过场跳过确认弹窗（如「是否跳过剧情」→ 跳过/确认）。 */
    STORY_SKIP_CONFIRM,

    /** 剧情/过场动画界面（右上角「跳过」或「菜单」）。 */
    STORY_SKIP_ACTION,

    /** 兰德索尔杯赛马（选角色 / 开始 / 跳过 / 结束关闭）。 */
    LANDOSOL_CUP,

    /** 主页前通用弹窗/公告/签到/活动/结算提示（白名单安全按钮）。 */
    SAFE_DIALOG_DISMISS,

    /** 冷启动标题点击后的账号绑定询问弹窗：点「稍後」拒绝绑定。 */
    ACCOUNT_BIND_PROMPT,

    /** 底部导航栏清晰可见「冒险」，用于从活动皮肤/剧情页等偏离页面回到主线。 */
    BOTTOM_NAV_ADVENTURE,

    /** 需要更新客户端 APK：不自动点击，只提示人工更新。 */
    APK_UPDATE_REQUIRED,

    /** 识别到高危/需人工确认界面（撤退/消费/实名/商店更新等），禁止自动点击。 */
    BLOCKED_DANGEROUS,

    /** 登录验证界面，仅等待用户操作，不保留 OCR 原文。 */
    MANUAL_VERIFICATION,

    /** OCR 已完成且无危险提示，但当前画面无已知可点按钮（如纯动画/新角色介绍）。 */
    NO_ACTIONABLE_BUTTON,
}

@Serializable
data class LabyrinthEntryRedundancyObservation(
    val kind: LabyrinthEntryRedundancyKind,
    val label: String,
    val targetRect: EntryPixelRect? = null,
    val targetText: String? = null,
    /** 下载弹窗同时出现「无语音」选项与「确认/下载」按钮时的第二步目标。 */
    val secondaryTargetRect: EntryPixelRect? = null,
    val secondaryTargetText: String? = null,
    /** 为 true 时仅允许在已观察到标题/加载/公告/主页等进入前阶段后执行，防止中途误触。 */
    val requiresPreLabyrinthContext: Boolean = false,
    val signature: String = "",
    val progressText: String? = null,
    val ocrSummary: String? = null,
    val capturedAtMillis: Long = Long.MIN_VALUE,
    val evidenceId: Long = 0L,
)

/**
 * Pure semantic classifier for pre-home entry redundancy screens using boxed OCR output.
 *
 * All spatial checks run in the 1920x1080 FIT reference coordinate system so rules behave
 * identically across 1920x1080, 1280x720, and ultrawide captures. Returned click targets remain
 * in exact frame pixel coordinates.
 */
object LabyrinthEntryRedundancyAnalyzer {
    private val STANDARD_REFERENCE = EntryReferenceSize(1920, 1080)
    private val LANDOSOL_CUP_CONTESTANT_RECT = EntryReferenceRect(560, 460, 160, 200)
    private val HOME_ADVENTURE_REF_RECT = EntryReferenceRect(1013, 940, 129, 134)

    private const val MIN_BOX_CONFIDENCE = 0.50f
    private const val MAX_SUMMARY_CHARS = 120
    private const val HOME_ADVENTURE_STRONG_SCORE = 0.72
    private const val BATTLE_MENU_VETO_SCORE = 0.45

    private val PROGRESS_PERCENT_REGEX = Regex("""\d{1,3}(?:\.\d+)?%""")
    private val PROGRESS_SIZE_REGEX = Regex("""\d+(?:\.\d+)?\s*(?:KB|MB|GB)\s*/\s*\d+(?:\.\d+)?\s*(?:KB|MB|GB)?""")
    private val SIZE_UNIT_REGEX = Regex("""\d+(?:\.\d+)?\s*(?:KB|MB|GB)""")

    // 客户端 APK 更新：只提示人工更新，绝不自动点击任何按钮（匹配「前往商店/更新客户端」等强提示词）。
    private val APK_UPDATE_KEYWORDS = listOf(
        "前往应用商店", "前往應用程式商店", "應用程式商店", "前往商店更新", "更新客户端", "更新客戶端",
        "更新主程式", "更新主程序", "下載最新版本", "下载最新版本", "强制更新", "強制更新",
        "版本过旧", "版本過舊", "请更新至", "請更新至", "请更新版本", "請更新版本",
        "请至商店", "請至商店", "商店下载", "商店下載", "前往更新",
        "APPSTORE", "GOOGLEPLAY",
    )

    private val APK_UPDATE_BUTTON_LABELS = setOf(
        "前往更新", "前往商店", "前往商店更新", "前往應用程式商店", "前往应用商店", "前往應用商店", "開啟商店",
        "更新", "立即更新", "更新版本", "下載", "下载", "立即下載", "立即下载", "下載最新版本", "下载最新版本", "前往",
        "確定", "确认", "確認", "确定", "OK",
    )

    // 账号绑定询问：出现「帳號綁定」时点「稍後」拒绝绑定；找不到拒绝按钮则交人工。
    private val ACCOUNT_BIND_CONTEXT_KEYWORDS = listOf(
        "帳號綁定", "账号绑定", "绑定账号", "綁定帳號", "復原既有", "复原有",
    )

    private val ACCOUNT_BIND_DECLINE_LABELS = setOf(
        "稍後", "稍后", "稍後再說", "稍后再说",
    )

    private val CANCEL_BUTTON_LABELS = setOf(
        "取消", "取消下載", "取消下载", "暫不", "暂不",
    )

    private val MANUAL_VERIFICATION_KEYWORDS = listOf(
        "输入密码", "重新输入密码", "密码登录", "短信验证", "手机验证",
        "滑动验证", "滑块验证", "拖动滑块", "安全验证", "输入验证码",
        "验证码登录", "获取验证码", "重新获取", "短信验证码", "手机登录", "账号登录",
        // 繁体（台服）对应的登录验证界面。
        "輸入密碼", "重新輸入密碼", "密碼登入", "簡訊驗證", "手機驗證",
        "滑動驗證", "滑塊驗證", "拖動滑塊", "安全驗證", "輸入驗證碼",
        "驗證碼登入", "取得驗證碼", "簡訊驗證碼", "手機登入", "帳號登入",
    )

    private val SCREEN_HARD_VETO_KEYWORDS = listOf(
        // 迷宫内撤退/失败确认弹窗，绝不能由入口冗余代点。
        "结束确认",
        "撤退",
        "无报酬",
        "有报酬",
        "放弃挑战",
        "退场确认",
        // 账号/实名页面。
        "注销账号",
        "删除账号",
        "解除绑定",
        "实名认证",
        "防沉迷",
        // 客户端大版本更新（需要跳转外部商店/官网，不可自动点）。
        "前往应用商店",
        "前往商店更新",
        "更新客户端",
        "前往官网",
        "下载最新版本",
        "前往更新",
        // 繁体（台服）对应。
        "結束確認",
        "無報酬",
        "有報酬",
        "放棄挑戰",
        "退場確認",
        "註銷帳號",
        "刪除帳號",
        "解除綁定",
        "實名認證",
        "防沉迷",
        "前往應用程式商店",
        "應用程式商店",
        "前往商店更新",
        "更新客戶端",
        "前往官網",
        "下載最新版本",
        "前往更新",
    )

    private val SPENDING_OR_REDIRECT_KEYWORDS = listOf(
        "宝石",
        "钻石",
        "购买",
        "充值",
        "支付",
        "付款",
        "消费",
        "消耗",
        "抽取",
        "扭蛋",
        "退出游戏",
        "退出登录",
        "注销",
        "删除",
        "解绑",
        "撤退",
        "放弃",
        "是否前往",
        "前往礼物箱",
        "前往商店",
        "前往查看",
        "跳转到",
        // 繁体（台服）对应。
        "寶石",
        "鑽石",
        "購買",
        "儲值",
        "消費",
        "消耗",
        "抽取",
        "扭蛋",
        "退出遊戲",
        "登出遊戲",
        "退出登入",
        "登出",
        "註銷",
        "刪除",
        "解綁",
        "解除綁定",
        "撤退",
        "放棄",
        "是否前往",
        "前往禮物箱",
        "前往商店",
        "前往查看",
        "跳轉到",
        "前往",
    )

    private val FORBIDDEN_BUTTON_EXACT = setOf(
        "取消",
        "不下载",
        "暂不下载",
        "稍后下载",
        "取消下载",
        "前往",
        "立即前往",
        "前往查看",
        "详情",
        "查看详情",
        "去看看",
        "购买",
        "立即购买",
        "充值",
        "抽取",
        "扭蛋",
        "退出",
        "退出游戏",
        "退出登录",
        "卸载",
        "删除",
        "注销",
        "撤退",
        "放弃",
        "返回标题",
        "回到标题",
        "前往更新",
        "更新客户端",
        "今日不再提示",
        "今天不再提示",
        "今日不再显示",
        "今天不再显示",
        // 账号绑定只能选「稍後」，任何绑定/稍后下载按钮都禁止代点。
        "帳號綁定",
        "账号绑定",
        "綁定",
        "绑定",
        "稍後綁定",
        "稍后绑定",
        "設定帳號綁定",
        "设置账号绑定",
        // 繁体（台服）对应。
        "不下載",
        "暫不下載",
        "稍後下載",
        "取消下載",
        "立即前往",
        "前往查看",
        "詳情",
        "查看詳情",
        "去看看",
        "購買",
        "立即購買",
        "儲值",
        "抽取",
        "扭蛋",
        "退出",
        "退出遊戲",
        "登出",
        "退出登入",
        "卸載",
        "刪除",
        "註銷",
        "撤退",
        "放棄",
        "返回標題",
        "回到標題",
        "前往更新",
        "更新客戶端",
        "今日不再提示",
        "今天不再提示",
        "今日不再顯示",
        "今天不再顯示",
    )

    private val FORBIDDEN_BUTTON_SUBSTRINGS = listOf(
        "取消",
        "购买",
        "充值",
        "前往",
        "退出",
        "撤退",
        "放弃",
        "返回标题",
        "注销",
        "删除",
        "不下载",
        "不再提示",
        // 繁体（台服）对应。
        "購買",
        "儲值",
        "退出",
        "登出",
        "撤退",
        "放棄",
        "返回標題",
        "回到標題",
        "註銷",
        "刪除",
        "不下載",
        "不再提示",
        "不再顯示",
        "綁定",
        "绑定",
        "前往更新",
        "更新客戶端",
    )

    private val DOWNLOAD_CONTEXT_KEYWORDS = listOf(
        "数据下载",
        "下载数据",
        "下载确认",
        "追加数据",
        "资源下载",
        "语音下载",
        "声音下载",
        "需要下载",
        "发现新数据",
        "数据更新",
        "更新数据",
        "下载语音",
        "下载资源",
        "下载以下",
        "下载全部",
        "批量下载",
        "无语音下载",
        "不下载语音",
        "不含语音",
        "下载新数据",
        // 繁体（台服）对应。
        "下載資料",
        "資料下載",
        "下載確認",
        "追加資料",
        "資源下載",
        "語音下載",
        "聲音下載",
        "需要下載",
        "發現新資料",
        "發現新數據",
        "資料更新",
        "更新資料",
        "下載語音",
        "下載資源",
        "下載以下",
        "下載全部",
        "批次下載",
        "無語音下載",
        "不下載語音",
        "不含語音",
        "下載新資料",
        "下載新數據",
    )

    private val DOWNLOAD_NO_VOICE_EXACT = setOf(
        "无语音",
        "无语音下载",
        "不下载语音",
        "不含语音",
        "无声音",
        "不下载声音",
        "仅下载必要数据",
        "仅基本数据",
        "关闭语音",
        "语音关闭",
        "不下载", // Never matched due to forbidden check; kept excluded below.
        // 繁体（台服）对应。
        "無語音",
        "無語音下載",
        "不下載語音",
        "不含語音",
        "無聲音",
        "不下載聲音",
        "僅下載必要資料",
        "僅基本資料",
        "關閉語音",
        "語音關閉",
    ) - setOf("不下载")

    private val DOWNLOAD_CONFIRM_PRIORITY = listOf(
        "开始下载",
        "确认下载",
        "立即下载",
        "下载",
        "确认",
        "确定",
        "OK",
        "同意",
        "继续",
        // 繁体（台服）对应。
        "開始下載",
        "確認下載",
        "立即下載",
        "下載",
        "確認",
        "確定",
        "同意",
        "繼續",
    )

    private val DOWNLOAD_RETRY_CONTEXT_KEYWORDS = listOf(
        "下载失败",
        "数据下载失败",
        "重新下载",
        "获取数据失败",
        "连接超时",
        "连接失败",
        "通信错误",
        "网络错误",
        "网络异常",
        "再次尝试",
        // 繁体（台服）对应。
        "下載失敗",
        "資料下載失敗",
        "重新下載",
        "獲取資料失敗",
        "取得資料失敗",
        "獲取失敗",
        "取得失敗",
        "連線逾時",
        "連線失敗",
        "通訊錯誤",
        "網路錯誤",
        "網路異常",
        "再次嘗試",
    )

    private val DOWNLOAD_RETRY_BUTTON_PRIORITY = listOf(
        "重试",
        "重新下载",
        "再次尝试",
        "重新连接",
        "再试一次",
        "确认",
        "确定",
        "OK",
        // 繁体（台服）对应。
        "重試",
        "重新下載",
        "再次嘗試",
        "重新連線",
        "再試一次",
        "確認",
        "確定",
    )

    // 网络连接错误弹窗：台服实机文案「錯誤／發生了網路連線上的錯誤。／錯誤代碼：1-2-0／前往標題」。
    private val NETWORK_ERROR_CONTEXT_KEYWORDS = listOf(
        "網路連線",
        "錯誤代碼",
        "網路錯誤",
        "網路異常",
        "連線錯誤",
        "連線失敗",
        "通訊錯誤",
        "网络连接",
        "错误代码",
        "网络错误",
        "网络异常",
        "连接错误",
        "连接失败",
        "通信错误",
    )

    // 只有带错误代码时才在按钮缺失时仍阻断路线动作；普通下载失败仍由重试分支处理。
    private val NETWORK_ERROR_CODE_KEYWORDS = listOf(
        "錯誤代碼",
        "错误代码",
    )

    // 台服回标题按钮文案是「前往標題」，与简体既有「返回标题」锚点链路完全不同。
    private val RETURN_TO_TITLE_REDIRECT_LABELS = listOf(
        "前往標題",
        "前往标题",
    )

    private val DOWNLOAD_PROGRESS_STRICT_KEYWORDS = listOf(
        "正在下载",
        "下载中",
        "数据下载中",
        "资源下载中",
        "正在更新数据",
        "正在解压",
        "解压中",
        "DOWNLOADING",
        // 繁体（台服）对应。
        "正在下載",
        "下載中",
        "資料下載中",
        "資源下載中",
        "正在更新資料",
        "正在解壓縮",
        "解壓縮中",
    )

    private val DOWNLOAD_PROGRESS_SUPPORT_KEYWORDS = listOf(
        "数据下载",
        "下载数据",
        "资源更新",
        "数据更新",
        "正在更新",
        "更新中",
        "正在读取",
        "正在加载",
        "LOADING",
        "NOWLOADING",
        "请稍候",
        "请稍等",
        "切勿关闭",
        "不要关闭",
        "剩余",
        "下载",
        // 繁体（台服）对应。
        "資料下載",
        "下載資料",
        "資源更新",
        "資料更新",
        "正在更新",
        "更新中",
        "正在讀取",
        "正在載入",
        "請稍候",
        "請稍等",
        "切勿關閉",
        "不要關閉",
        "剩餘",
        "下載",
    )

    private val STORY_SKIP_CONFIRM_KEYWORDS = listOf(
        "跳过剧情",
        "是否跳过",
        "要跳过",
        "确认跳过",
        "跳过此剧情",
        "跳过演出",
        "跳过动画",
        "跳过教程",
        "跳过开场",
        "剧情概要",
        "内容摘要",
        // 繁体（台服）对应。
        "跳過劇情",
        "是否跳過",
        "要跳過",
        "確認跳過",
        "跳過此劇情",
        "跳過演出",
        "跳過動畫",
        "跳過教學",
        "跳過開場",
        "劇情概要",
        "內容摘要",
    )

    private val STORY_SKIP_CONFIRM_BUTTON_PRIORITY = listOf(
        "跳过",
        "SKIP",
        "确认",
        "确定",
        "OK",
        // 繁体（台服）对应。
        "跳過",
        "確認",
        "確定",
    )

    private val STORY_DIRECT_SKIP_EXACT = setOf(
        "跳过",
        "SKIP",
        "跳过剧情",
        "跳过动画",
        "跳过演出",
        // 繁体（台服）对应。
        "跳過",
        "跳過劇情",
        "跳過動畫",
        "跳過演出",
    )

    private val STORY_MENU_EXACT = setOf("菜单", "選單", "MENU")

    private val LANDOSOL_CUP_BUTTON_PRIORITY = listOf(
        "跳过",
        "SKIP",
        "关闭",
        "领取",
        "全部领取",
        "开始",
        "出赛",
        "确认",
        "确定",
        "OK",
        "下一步",
        "继续",
        // 繁体（台服）对应。
        "跳過",
        "關閉",
        "領取",
        "全部領取",
        "開始",
        "出賽",
        "確認",
        "確定",
        "下一步",
        "繼續",
    )

    private val PURE_DISMISS_BUTTON_PRIORITY = listOf(
        "关闭",
        "关闭窗口",
        "知道了",
        "我知道了",
        "稍后再说",
        "以后再说",
        "暂不",
        "暂不更新",
        "不再提醒",
        "不再显示",
        // 繁体（台服）对应。
        "關閉",
        "關閉視窗",
        "知道了",
        "我知道了",
        "稍後再說",
        "以後再說",
        "暫不",
        "暫不更新",
        "不再提醒",
        "不再顯示",
    )

    private val SAFE_DIRECT_ACTION_BUTTON_PRIORITY = listOf(
        "全部领取",
        "领取奖励",
        "领取",
        "收下",
        "返回主页",
        "回到主页",
        "进入游戏",
        // 繁体（台服）对应。
        "全部領取",
        "領取獎勵",
        "領取",
        "收下",
        "返回主頁",
        "回到主頁",
        "進入遊戲",
    )

    private val CONTEXT_CONFIRM_BUTTON_PRIORITY = listOf(
        "确认",
        "确定",
        "OK",
        "好的",
        "同意",
        "下一步",
        "继续",
        "开始",
        // 繁体（台服）对应。
        "確認",
        "確定",
        "好的",
        "同意",
        "下一步",
        "繼續",
        "開始",
    )

    private val SAFE_PRE_HOME_CONTEXT_KEYWORDS = listOf(
        "登录奖励",
        "每日登录",
        "特别登录",
        "签到",
        "奖励",
        "获得",
        "礼物",
        "公告",
        "通知",
        "维护",
        "活动",
        "更新",
        "生日",
        "结算",
        "排名",
        "竞技场",
        "公会战",
        "团队战",
        "露娜之塔",
        "提示",
        "系统",
        "欢迎",
        "回归",
        "称号",
        "剧情",
        "纪念",
        "日期",
        "赠送",
        "免费",
        "数据",
        // 繁体（台服）对应。
        "登入獎勵",
        "每日登入",
        "特別登入",
        "簽到",
        "獎勵",
        "獲得",
        "禮物",
        "公告",
        "通知",
        "維護",
        "活動",
        "更新",
        "生日",
        "結算",
        "排名",
        "競技場",
        "公會戰",
        "團隊戰",
        "露娜之塔",
        "提示",
        "系統",
        "歡迎",
        "回歸",
        "稱號",
        "劇情",
        "紀念",
        "日期",
        "贈送",
        "免費",
        "資料",
    )

    private val BOTTOM_NAV_COMPANION_LABELS = setOf(
        "我的主页",
        "主页",
        "角色",
        "剧情",
        "公会之家",
        "扭蛋",
        "菜单",
        // 繁体（台服）对应。
        "我的主頁",
        "主頁",
        "劇情",
        "公會小屋",
        "選單",
    )

    private data class ProjectedBox(
        val rawText: String,
        val norm: String,
        val confidence: Float,
        val frameRect: EntryPixelRect,
        val refCenterX: Double,
        val refCenterY: Double,
        val refWidth: Double,
        val refHeight: Double,
    )

    fun analyze(
        boxes: List<OcrRecognizedBox>,
        frameWidth: Int,
        frameHeight: Int,
        anchorScores: LabyrinthAnchorScores? = null,
        capturedAtMillis: Long = Long.MIN_VALUE,
        evidenceId: Long = 0L,
    ): LabyrinthEntryRedundancyObservation {
        if (frameWidth <= 0 || frameHeight <= 0) {
            return LabyrinthEntryRedundancyObservation(
                kind = LabyrinthEntryRedundancyKind.NO_ACTIONABLE_BUTTON,
                label = "无效画面尺寸",
                capturedAtMillis = capturedAtMillis,
                evidenceId = evidenceId,
            )
        }
        val projected = projectBoxes(boxes, frameWidth, frameHeight)
        val fullText = projected.joinToString("|") { it.norm }
        if (MANUAL_VERIFICATION_KEYWORDS.any { fullText.contains(it) }) {
            return LabyrinthEntryRedundancyObservation(
                kind = LabyrinthEntryRedundancyKind.MANUAL_VERIFICATION,
                label = "检测到登录验证界面",
                signature = "manual-verification",
                ocrSummary = null,
                capturedAtMillis = capturedAtMillis,
                evidenceId = evidenceId,
            )
        }
        val summary = buildSummary(projected)
        val baseSignature = buildSignature(projected)

        // 0A-pre. Client APK update prompt: never auto-click, only surface a manual-update notice.
        // Requires a plausible store/update action button so news bodies mentioning 版本/更新 do not trip it.
        val apkUpdateButton = projected
            .filter { box -> box.norm in APK_UPDATE_BUTTON_LABELS && box.refCenterY in 540.0..1040.0 }
            .maxByOrNull { it.confidence }
        val apkUpdateKeyword = APK_UPDATE_KEYWORDS.firstOrNull { fullText.contains(it) }
        val hasVersionUpdateContext = fullText.contains("版本") &&
            (fullText.contains("更新") || fullText.contains("升級") || fullText.contains("升级"))
        if (apkUpdateButton != null && (apkUpdateKeyword != null || hasVersionUpdateContext)) {
            return LabyrinthEntryRedundancyObservation(
                kind = LabyrinthEntryRedundancyKind.APK_UPDATE_REQUIRED,
                label = "检测到需要更新客户端APK，请人工更新后重试",
                signature = "apk-update:${apkUpdateKeyword.orEmpty()}:$baseSignature",
                ocrSummary = summary,
                capturedAtMillis = capturedAtMillis,
                evidenceId = evidenceId,
            )
        }

        // 0A-pre2. Account bind prompt after title tap: decline linking by tapping 「稍後」.
        if (ACCOUNT_BIND_CONTEXT_KEYWORDS.any { fullText.contains(it) }) {
            val decline = projected
                .filter { box ->
                    box.norm in ACCOUNT_BIND_DECLINE_LABELS &&
                        !isForbiddenButton(box.norm) &&
                        box.refCenterY in 540.0..980.0
                }
                .maxWithOrNull(
                    compareBy<ProjectedBox> { it.confidence }
                        .thenBy { -abs(it.refCenterX - 960.0) },
                )
            if (decline != null) {
                return LabyrinthEntryRedundancyObservation(
                    kind = LabyrinthEntryRedundancyKind.ACCOUNT_BIND_PROMPT,
                    label = "账号绑定询问：点击「${decline.rawText}」跳过绑定",
                    targetRect = decline.frameRect,
                    targetText = decline.rawText,
                    requiresPreLabyrinthContext = true,
                    signature = "bind-decline:${decline.norm}:${bucket(decline.refCenterX)}:${bucket(decline.refCenterY)}",
                    ocrSummary = summary,
                    capturedAtMillis = capturedAtMillis,
                    evidenceId = evidenceId,
                )
            }
            return LabyrinthEntryRedundancyObservation(
                kind = LabyrinthEntryRedundancyKind.BLOCKED_DANGEROUS,
                label = "检测到账号绑定界面（未找到「稍後」），需人工处理",
                signature = "blocked-bind:$baseSignature",
                ocrSummary = summary,
                capturedAtMillis = capturedAtMillis,
                evidenceId = evidenceId,
            )
        }

        // 0A. Hard screen-level veto: never touch retreat/auth/store-update dialogs.
        SCREEN_HARD_VETO_KEYWORDS.firstOrNull { fullText.contains(it) }?.let { hit ->
            return LabyrinthEntryRedundancyObservation(
                kind = LabyrinthEntryRedundancyKind.BLOCKED_DANGEROUS,
                label = "检测到需人工确认界面（$hit）",
                signature = "blocked:$hit:$baseSignature",
                ocrSummary = summary,
                capturedAtMillis = capturedAtMillis,
                evidenceId = evidenceId,
            )
        }

        // 0A2. Network connection error prompt (TW 「錯誤代碼：1-2-0」 → 「前往標題」).
        // Map the OCR button box to NETWORK_ERROR_PROMPT so session recovery taps the exact
        // button and re-enters the login flow instead of driving the dimmed map underneath.
        val networkErrorContext = NETWORK_ERROR_CONTEXT_KEYWORDS.firstOrNull { fullText.contains(it) }
        val redirectToTitleButton = projected
            .filter { box ->
                box.confidence >= 0.60f && box.refCenterY in 420.0..1000.0 &&
                    RETURN_TO_TITLE_REDIRECT_LABELS.any { label ->
                        box.norm == label ||
                            (box.norm.length <= label.length + 2 && box.norm.startsWith(label))
                    }
            }
            .maxWithOrNull(
                compareBy<ProjectedBox> { it.confidence }
                    .thenBy { -abs(it.refCenterX - 960.0) },
            )
        if (networkErrorContext != null && redirectToTitleButton != null) {
            return LabyrinthEntryRedundancyObservation(
                kind = LabyrinthEntryRedundancyKind.NETWORK_ERROR_PROMPT,
                label = "网络连接错误弹窗：点击「${redirectToTitleButton.rawText}」返回标题",
                targetRect = redirectToTitleButton.frameRect,
                targetText = redirectToTitleButton.rawText,
                signature = "network-error:${redirectToTitleButton.norm}:" +
                    "${bucket(redirectToTitleButton.refCenterX)}:${bucket(redirectToTitleButton.refCenterY)}",
                ocrSummary = summary,
                capturedAtMillis = capturedAtMillis,
                evidenceId = evidenceId,
            )
        }
        val hasNetworkErrorCode = NETWORK_ERROR_CODE_KEYWORDS.any { fullText.contains(it) }
        val hasRetryButton = DOWNLOAD_RETRY_BUTTON_PRIORITY.any { label ->
            projected.any { box -> box.norm == label && box.refCenterY in 540.0..980.0 }
        }
        if (networkErrorContext != null && hasNetworkErrorCode && !hasRetryButton) {
            return LabyrinthEntryRedundancyObservation(
                kind = LabyrinthEntryRedundancyKind.NETWORK_ERROR_PROMPT,
                label = "检测到网络连接错误弹窗（未找到「前往標題」按钮），等待识别",
                signature = "network-error:missing-button:$baseSignature",
                ocrSummary = summary,
                capturedAtMillis = capturedAtMillis,
                evidenceId = evidenceId,
            )
        }

        // 0B. Yield "返回标题" dialogs cleanly to SessionBlockClassifier / RecoveryDomainModule.
        val hasReturnTitleButton = projected.any { box ->
            box.norm == "返回标题" || box.norm == "回到标题" ||
                box.norm == "返回標題" || box.norm == "回到標題"
        }
        if (hasReturnTitleButton) {
            return LabyrinthEntryRedundancyObservation(
                kind = LabyrinthEntryRedundancyKind.NO_ACTIONABLE_BUTTON,
                label = "交由会话恢复处理返回标题弹窗",
                signature = "yield-return-title:$baseSignature",
                ocrSummary = summary,
                capturedAtMillis = capturedAtMillis,
                evidenceId = evidenceId,
            )
        }

        // 1A. Download confirmation dialog (prefer no-voice option, then confirm/download).
        val hasDownloadContext = DOWNLOAD_CONTEXT_KEYWORDS.any { fullText.contains(it) } ||
            (fullText.contains("下载") &&
                (SIZE_UNIT_REGEX.containsMatchIn(fullText) ||
                    fullText.contains("语音") ||
                    fullText.contains("数据") ||
                    fullText.contains("资源") ||
                    fullText.contains("WIFI"))) ||
            (fullText.contains("下載") &&
                (SIZE_UNIT_REGEX.containsMatchIn(fullText) ||
                    fullText.contains("語音") ||
                    fullText.contains("資料") ||
                    fullText.contains("數據") ||
                    fullText.contains("資源") ||
                    fullText.contains("WIFI")))
        if (hasDownloadContext) {
            val noVoice = findNoVoiceButton(projected)
            val confirm = findPriorityButton(projected, DOWNLOAD_CONFIRM_PRIORITY, minRefY = 540.0, maxRefY = 980.0)
            if (noVoice != null) {
                return LabyrinthEntryRedundancyObservation(
                    kind = LabyrinthEntryRedundancyKind.DOWNLOAD_PROMPT,
                    label = "数据下载弹窗：优先选择「${noVoice.rawText}」",
                    targetRect = noVoice.frameRect,
                    targetText = noVoice.rawText,
                    secondaryTargetRect = confirm?.frameRect,
                    secondaryTargetText = confirm?.rawText,
                    signature = "download:${noVoice.norm}:${confirm?.norm.orEmpty()}",
                    ocrSummary = summary,
                    capturedAtMillis = capturedAtMillis,
                    evidenceId = evidenceId,
                )
            }
            if (confirm != null) {
                return LabyrinthEntryRedundancyObservation(
                    kind = LabyrinthEntryRedundancyKind.DOWNLOAD_PROMPT,
                    label = "数据下载弹窗：点击「${confirm.rawText}」",
                    targetRect = confirm.frameRect,
                    targetText = confirm.rawText,
                    signature = "download:${confirm.norm}",
                    ocrSummary = summary,
                    capturedAtMillis = capturedAtMillis,
                    evidenceId = evidenceId,
                )
            }
        }

        // 1B. Download / connection retry prompt (without 返回标题).
        val hasRetryContext = DOWNLOAD_RETRY_CONTEXT_KEYWORDS.any { fullText.contains(it) }
        if (hasRetryContext) {
            val retryButton = findPriorityButton(
                projected,
                DOWNLOAD_RETRY_BUTTON_PRIORITY,
                minRefY = 540.0,
                maxRefY = 980.0,
            )
            if (retryButton != null) {
                return LabyrinthEntryRedundancyObservation(
                    kind = LabyrinthEntryRedundancyKind.DOWNLOAD_RETRY_PROMPT,
                    label = "下载/连接异常弹窗：点击「${retryButton.rawText}」",
                    targetRect = retryButton.frameRect,
                    targetText = retryButton.rawText,
                    signature = "download-retry:${retryButton.norm}",
                    ocrSummary = summary,
                    capturedAtMillis = capturedAtMillis,
                    evidenceId = evidenceId,
                )
            }
        }

        // 1C. Active download progress screen (wait without clicking, extend timeout budget).
        val progressText = extractDownloadProgressText(fullText)
        val hasStrictDownloadProgress = DOWNLOAD_PROGRESS_STRICT_KEYWORDS.any { fullText.contains(it) }
        val hasSupportedDownloadProgress = progressText != null &&
            DOWNLOAD_PROGRESS_SUPPORT_KEYWORDS.any { fullText.contains(it) }
        if (hasStrictDownloadProgress || hasSupportedDownloadProgress) {
            val suffix = progressText?.let { "（$it）" }.orEmpty()
            return LabyrinthEntryRedundancyObservation(
                kind = LabyrinthEntryRedundancyKind.DOWNLOAD_IN_PROGRESS,
                label = "正在下载游戏数据$suffix",
                signature = "downloading:${progressText.orEmpty()}",
                progressText = progressText,
                ocrSummary = summary,
                capturedAtMillis = capturedAtMillis,
                evidenceId = evidenceId,
            )
        }

        // 2A. Story skip confirmation dialog.
        val hasStorySkipConfirmContext = STORY_SKIP_CONFIRM_KEYWORDS.any { fullText.contains(it) }
        if (hasStorySkipConfirmContext) {
            val skipConfirm = findPriorityButton(
                projected,
                STORY_SKIP_CONFIRM_BUTTON_PRIORITY,
                minRefY = 540.0,
                maxRefY = 980.0,
            )
            if (skipConfirm != null) {
                return LabyrinthEntryRedundancyObservation(
                    kind = LabyrinthEntryRedundancyKind.STORY_SKIP_CONFIRM,
                    label = "跳过剧情确认：点击「${skipConfirm.rawText}」",
                    targetRect = skipConfirm.frameRect,
                    targetText = skipConfirm.rawText,
                    signature = "story-skip-confirm:${skipConfirm.norm}",
                    ocrSummary = summary,
                    capturedAtMillis = capturedAtMillis,
                    evidenceId = evidenceId,
                )
            }
        }

        // 2B. Story/cutscene skip or top-right menu.
        val battleMenuScore = anchorScores?.get(EntryAnchorId.BATTLE_IN_PROGRESS_MENU_BUTTON) ?: 0.0
        val homeAdventureScore = anchorScores?.get(EntryAnchorId.HOME_ADVENTURE) ?: 0.0
        if (battleMenuScore < BATTLE_MENU_VETO_SCORE) {
            val directSkip = projected
                .filter { box ->
                    box.norm in STORY_DIRECT_SKIP_EXACT &&
                        ((box.refCenterX >= 1200.0 && box.refCenterY <= 260.0) ||
                            (box.refCenterX >= 1350.0 && box.refCenterY >= 840.0))
                }
                .maxByOrNull { it.confidence }
            if (directSkip != null) {
                return LabyrinthEntryRedundancyObservation(
                    kind = LabyrinthEntryRedundancyKind.STORY_SKIP_ACTION,
                    label = "过场剧情：点击「${directSkip.rawText}」",
                    targetRect = directSkip.frameRect,
                    targetText = directSkip.rawText,
                    signature = "story-skip:${directSkip.norm}",
                    ocrSummary = summary,
                    capturedAtMillis = capturedAtMillis,
                    evidenceId = evidenceId,
                )
            }

            if (homeAdventureScore < BATTLE_MENU_VETO_SCORE) {
                val topRightMenu = projected
                    .filter { box ->
                        box.norm in STORY_MENU_EXACT &&
                            box.refCenterX >= 1450.0 &&
                            box.refCenterY <= 180.0
                    }
                    .maxByOrNull { it.confidence }
                if (topRightMenu != null) {
                    return LabyrinthEntryRedundancyObservation(
                        kind = LabyrinthEntryRedundancyKind.STORY_SKIP_ACTION,
                        label = "过场剧情：打开「${topRightMenu.rawText}」以跳过",
                        targetRect = topRightMenu.frameRect,
                        targetText = topRightMenu.rawText,
                        requiresPreLabyrinthContext = true,
                        signature = "story-menu:${topRightMenu.norm}",
                        ocrSummary = summary,
                        capturedAtMillis = capturedAtMillis,
                        evidenceId = evidenceId,
                    )
                }
            }
        }

        // 3. Landosol Cup login mini-game.
        val isLandosolCup = fullText.contains("兰德索尔杯") || fullText.contains("蘭德索爾盃") ||
            ((fullText.contains("赛马") || fullText.contains("賽馬")) &&
                listOf(
                    "出赛", "选择", "应援", "排名", "名次", "第1名", "奖励",
                    "出賽", "選擇", "應援", "排名", "名次", "第1名", "獎勵",
                ).any { fullText.contains(it) })
        if (isLandosolCup) {
            val cupSkip = projected
                .filter { box ->
                    (box.norm == "跳过" || box.norm == "跳過" || box.norm == "SKIP") &&
                        box.refCenterX >= 1200.0 &&
                        box.refCenterY <= 260.0
                }
                .maxByOrNull { it.confidence }
            val cupButton = cupSkip ?: findPriorityButton(
                projected,
                LANDOSOL_CUP_BUTTON_PRIORITY,
                minRefY = 540.0,
                maxRefY = 1050.0,
            )
            if (cupButton != null) {
                return LabyrinthEntryRedundancyObservation(
                    kind = LabyrinthEntryRedundancyKind.LANDOSOL_CUP,
                    label = "兰德索尔杯：点击「${cupButton.rawText}」",
                    targetRect = cupButton.frameRect,
                    targetText = cupButton.rawText,
                    signature = "landosol-cup:${cupButton.norm}",
                    ocrSummary = summary,
                    capturedAtMillis = capturedAtMillis,
                    evidenceId = evidenceId,
                )
            }
            if (listOf("选择", "请选择", "应援", "参赛", "角色", "選擇", "請選擇", "應援", "參賽", "角色").any { fullText.contains(it) }) {
                val pickRect = ReferenceFitMapper.map(
                    frameWidth = frameWidth,
                    frameHeight = frameHeight,
                    referenceSize = STANDARD_REFERENCE,
                    referenceRect = LANDOSOL_CUP_CONTESTANT_RECT,
                )
                if (pickRect != null) {
                    return LabyrinthEntryRedundancyObservation(
                        kind = LabyrinthEntryRedundancyKind.LANDOSOL_CUP,
                        label = "兰德索尔杯：选择参赛角色",
                        targetRect = pickRect,
                        targetText = "参赛角色",
                        signature = "landosol-cup:pick-contestant",
                        ocrSummary = summary,
                        capturedAtMillis = capturedAtMillis,
                        evidenceId = evidenceId,
                    )
                }
            }
        }

        // 4. Safe pre-home dialogs (announcements, promo banners, login rewards, settlements).
        // Pure dismissal buttons ("关闭"/"知道了") stay safe even when a promo banner mentions gacha/packs.
        val pureDismiss = findPureDismissButton(projected)
        if (pureDismiss != null) {
            return LabyrinthEntryRedundancyObservation(
                kind = LabyrinthEntryRedundancyKind.SAFE_DIALOG_DISMISS,
                label = "主页前弹窗：点击「${pureDismiss.rawText}」",
                targetRect = pureDismiss.frameRect,
                targetText = pureDismiss.rawText,
                signature = "dismiss:${pureDismiss.norm}:${bucket(pureDismiss.refCenterX)}:${bucket(pureDismiss.refCenterY)}",
                ocrSummary = summary,
                capturedAtMillis = capturedAtMillis,
                evidenceId = evidenceId,
            )
        }

        val spendingHit = SPENDING_OR_REDIRECT_KEYWORDS.firstOrNull { fullText.contains(it) }
        val confirmCandidate = findPriorityButton(
            projected,
            CONTEXT_CONFIRM_BUTTON_PRIORITY,
            minRefY = 540.0,
            maxRefY = 1040.0,
        )
        if (spendingHit != null) {
            if (confirmCandidate != null) {
                return LabyrinthEntryRedundancyObservation(
                    kind = LabyrinthEntryRedundancyKind.BLOCKED_DANGEROUS,
                    label = "检测到消费/跳转敏感弹窗（$spendingHit），禁止自动确认",
                    signature = "blocked-confirm:$spendingHit:$baseSignature",
                    ocrSummary = summary,
                    capturedAtMillis = capturedAtMillis,
                    evidenceId = evidenceId,
                )
            }
        } else {
            val safeDirectAction = findPriorityButton(
                projected,
                SAFE_DIRECT_ACTION_BUTTON_PRIORITY,
                minRefY = 540.0,
                maxRefY = 1050.0,
            )
            if (safeDirectAction != null) {
                return LabyrinthEntryRedundancyObservation(
                    kind = LabyrinthEntryRedundancyKind.SAFE_DIALOG_DISMISS,
                    label = "主页前奖励/提示：点击「${safeDirectAction.rawText}」",
                    targetRect = safeDirectAction.frameRect,
                    targetText = safeDirectAction.rawText,
                    signature = "safe-action:${safeDirectAction.norm}",
                    ocrSummary = summary,
                    capturedAtMillis = capturedAtMillis,
                    evidenceId = evidenceId,
                )
            }

            if (confirmCandidate != null) {
                val hasSafeContext = SAFE_PRE_HOME_CONTEXT_KEYWORDS.any { fullText.contains(it) }
                val hasCancelButton = projected.any { box ->
                    box.norm in CANCEL_BUTTON_LABELS && box.refCenterY in 540.0..1040.0
                }
                val centeredSingleButton = !hasCancelButton &&
                    confirmCandidate.refCenterX in 680.0..1240.0 &&
                    confirmCandidate.refCenterY in 620.0..980.0
                if (hasSafeContext || centeredSingleButton) {
                    return LabyrinthEntryRedundancyObservation(
                        kind = LabyrinthEntryRedundancyKind.SAFE_DIALOG_DISMISS,
                        label = "主页前提示窗：点击「${confirmCandidate.rawText}」",
                        targetRect = confirmCandidate.frameRect,
                        targetText = confirmCandidate.rawText,
                        requiresPreLabyrinthContext = !hasSafeContext,
                        signature = "safe-confirm:${confirmCandidate.norm}:${bucket(confirmCandidate.refCenterX)}:${bucket(confirmCandidate.refCenterY)}",
                        ocrSummary = summary,
                        capturedAtMillis = capturedAtMillis,
                        evidenceId = evidenceId,
                    )
                }
            }
        }

        // 5. Bottom navigation recovery when HOME_LEVEL was occluded or client landed on a sibling tab.
        val bottomNavBoxes = projected.filter { it.refCenterY >= 920.0 }
        val companionNavCount = bottomNavBoxes
            .mapNotNull { box -> BOTTOM_NAV_COMPANION_LABELS.firstOrNull { label -> box.norm == label } }
            .distinct()
            .size
        val adventureTab = bottomNavBoxes
            .filter { box -> (box.norm == "冒险" || box.norm == "冒險") && box.refCenterX in 840.0..1280.0 }
            .maxByOrNull { it.refCenterY }
        if (adventureTab != null && companionNavCount >= 2) {
            return LabyrinthEntryRedundancyObservation(
                kind = LabyrinthEntryRedundancyKind.BOTTOM_NAV_ADVENTURE,
                label = "底部导航可见「冒险」，回到主线入口",
                targetRect = adventureTab.frameRect,
                targetText = adventureTab.rawText,
                signature = "bottom-nav:adventure",
                ocrSummary = summary,
                capturedAtMillis = capturedAtMillis,
                evidenceId = evidenceId,
            )
        }
        if (homeAdventureScore >= HOME_ADVENTURE_STRONG_SCORE && companionNavCount >= 1) {
            val mappedAdventure = adventureTab?.frameRect ?: ReferenceFitMapper.map(
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                referenceSize = STANDARD_REFERENCE,
                referenceRect = HOME_ADVENTURE_REF_RECT,
            )
            if (mappedAdventure != null) {
                return LabyrinthEntryRedundancyObservation(
                    kind = LabyrinthEntryRedundancyKind.BOTTOM_NAV_ADVENTURE,
                    label = "底部导航锚点可见「冒险」，回到主线入口",
                    targetRect = mappedAdventure,
                    targetText = "冒险",
                    signature = "bottom-nav:adventure-anchor",
                    ocrSummary = summary,
                    capturedAtMillis = capturedAtMillis,
                    evidenceId = evidenceId,
                )
            }
        }

        return LabyrinthEntryRedundancyObservation(
            kind = LabyrinthEntryRedundancyKind.NO_ACTIONABLE_BUTTON,
            label = "未发现已知弹窗按钮",
            signature = "none:$baseSignature",
            ocrSummary = summary,
            capturedAtMillis = capturedAtMillis,
            evidenceId = evidenceId,
        )
    }

    private fun findNoVoiceButton(boxes: List<ProjectedBox>): ProjectedBox? = boxes
        .asSequence()
        .filter { box ->
            box.refCenterY in 360.0..960.0 &&
                !isForbiddenButton(box.norm) &&
                (box.norm in DOWNLOAD_NO_VOICE_EXACT ||
                    (box.norm.length <= 8 &&
                        (box.norm.contains("无语音") ||
                            box.norm.contains("不下载语音") ||
                            box.norm.contains("不含语音") ||
                            box.norm.contains("無語音") ||
                            box.norm.contains("不下載語音") ||
                            box.norm.contains("不含語音") ||
                            box.norm.contains("無聲音"))))
        }
        .sortedWith(
            compareByDescending<ProjectedBox> { it.norm in DOWNLOAD_NO_VOICE_EXACT }
                .thenByDescending { it.refCenterY }
                .thenByDescending { it.confidence },
        )
        .firstOrNull()

    private fun findPureDismissButton(boxes: List<ProjectedBox>): ProjectedBox? {
        for (label in PURE_DISMISS_BUTTON_PRIORITY) {
            val matches = boxes.filter { box ->
                box.norm == label &&
                    !isForbiddenButton(box.norm) &&
                    (box.refCenterY in 540.0..1050.0 ||
                        (box.refCenterX >= 1520.0 && box.refCenterY <= 220.0))
            }
            if (matches.isNotEmpty()) {
                return matches.minWithOrNull(
                    compareBy<ProjectedBox> { abs(it.refCenterX - 960.0) }
                        .thenByDescending { it.refCenterY },
                )
            }
        }
        return null
    }

    private fun findPriorityButton(
        boxes: List<ProjectedBox>,
        priority: List<String>,
        minRefY: Double,
        maxRefY: Double,
    ): ProjectedBox? {
        for (label in priority) {
            val matches = boxes.filter { box ->
                box.norm == label &&
                    !isForbiddenButton(box.norm) &&
                    box.refCenterY in minRefY..maxRefY
            }
            if (matches.isNotEmpty()) {
                // In two-button PCR dialogs, confirm/positive actions sit on the right side.
                return matches.maxWithOrNull(
                    compareBy<ProjectedBox> { it.refCenterX }
                        .thenBy { it.refCenterY }
                        .thenBy { it.confidence },
                )
            }
        }
        return null
    }

    private fun isForbiddenButton(norm: String): Boolean =
        norm in FORBIDDEN_BUTTON_EXACT || FORBIDDEN_BUTTON_SUBSTRINGS.any { norm.contains(it) }

    private fun extractDownloadProgressText(fullText: String): String? {
        val percent = PROGRESS_PERCENT_REGEX.find(fullText)?.value
        val sizePair = PROGRESS_SIZE_REGEX.find(fullText)?.value
        return when {
            percent != null && sizePair != null -> "$percent $sizePair"
            percent != null -> percent
            sizePair != null -> sizePair
            else -> null
        }
    }

    private fun projectBoxes(
        boxes: List<OcrRecognizedBox>,
        frameWidth: Int,
        frameHeight: Int,
    ): List<ProjectedBox> {
        val scale = minOf(
            frameWidth.toDouble() / STANDARD_REFERENCE.width,
            frameHeight.toDouble() / STANDARD_REFERENCE.height,
        )
        if (scale <= 0.0) return emptyList()
        val offsetX = (frameWidth - STANDARD_REFERENCE.width * scale) / 2.0
        val offsetY = (frameHeight - STANDARD_REFERENCE.height * scale) / 2.0
        return boxes.mapNotNull { box ->
            if (box.confidence < MIN_BOX_CONFIDENCE) return@mapNotNull null
            val raw = box.text.trim()
            val norm = normalizeText(raw)
            if (norm.isEmpty()) return@mapNotNull null
            val left = box.left.coerceIn(0, frameWidth - 1)
            val top = box.top.coerceIn(0, frameHeight - 1)
            val right = box.right.coerceIn(left + 1, frameWidth)
            val bottom = box.bottom.coerceIn(top + 1, frameHeight)
            val width = right - left
            val height = bottom - top
            if (width < 2 || height < 2) return@mapNotNull null
            val cx = left + width / 2.0
            val cy = top + height / 2.0
            ProjectedBox(
                rawText = raw,
                norm = norm,
                confidence = box.confidence,
                frameRect = EntryPixelRect(left, top, width, height),
                refCenterX = (cx - offsetX) / scale,
                refCenterY = (cy - offsetY) / scale,
                refWidth = width / scale,
                refHeight = height / scale,
            )
        }
    }

    private fun buildSummary(boxes: List<ProjectedBox>): String? {
        if (boxes.isEmpty()) return null
        val joined = boxes.joinToString(" | ") { it.rawText }.trim()
        if (joined.isEmpty()) return null
        return LogRedactor.redact(joined).take(MAX_SUMMARY_CHARS)
    }

    private fun buildSignature(boxes: List<ProjectedBox>): String =
        boxes.take(6).joinToString(",") { it.norm }.take(64)

    private fun bucket(refCoord: Double): Int = (refCoord / 40.0).toInt()

    /**
     * 事件 OCR 文本里读到台服 1-2-0 网络错误弹窗时返回 true；
     * 路线阶段据此临时放行入口冗余 OCR，拿到「前往標題」按钮框。
     */
    internal fun isLabyrinthNetworkErrorText(rawText: String?): Boolean {
        if (rawText.isNullOrBlank()) return false
        val normalized = normalizeText(rawText)
        if (normalized.isEmpty()) return false
        val hasContext = NETWORK_ERROR_CONTEXT_KEYWORDS.any { normalized.contains(it) }
        if (!hasContext) return false
        val hasRedirectButton = RETURN_TO_TITLE_REDIRECT_LABELS.any { normalized.contains(it) }
        val hasErrorCode = NETWORK_ERROR_CODE_KEYWORDS.any { normalized.contains(it) }
        return hasRedirectButton || hasErrorCode
    }

    internal fun normalizeText(value: String): String {
        val sb = StringBuilder(value.length)
        for (ch in value) {
            if (ch.isWhitespace() || ch == '\u3000') continue
            val normalized = when (ch) {
                in '０'..'９' -> ('0'.code + (ch.code - '０'.code)).toChar()
                in 'Ａ'..'Ｚ' -> ('A'.code + (ch.code - 'Ａ'.code)).toChar()
                in 'ａ'..'ｚ' -> ('A'.code + (ch.code - 'ａ'.code)).toChar()
                in 'a'..'z' -> ch.uppercaseChar()
                '（' -> '('
                '）' -> ')'
                '％' -> '%'
                '．' -> '.'
                '／' -> '/'
                '：' -> ':'
                else -> ch
            }
            sb.append(normalized)
        }
        return sb.toString()
    }
}
