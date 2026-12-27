package com.usageguard.data.category

import android.content.pm.ApplicationInfo
import com.usageguard.data.source.AppSource

/** 应用用途分类的固定 ID（预置 1–15，兜底「未分类」16）。 */
object CategoryIds {
    const val SOCIAL = 1
    const val VIDEO = 2
    const val MUSIC = 3
    const val GAME = 4
    const val NEWS = 5
    const val READING = 6
    const val WORK = 7
    const val FINANCE = 8
    const val SHOPPING = 9
    const val LIFE = 10
    const val MAPS = 11
    const val HEALTH = 12
    const val PHOTO = 13
    const val TOOLS = 14
    const val SYSTEM = 15
    const val UNCLASSIFIED = 16
}

data class PresetCategory(
    val id: Int,
    val nameZh: String,
    val nameEn: String,
    val color: Int,
)

/** 用户手动归类样本：自动归类时只学习同系列（名称/包名同族）应用，不跨品牌猜测。 */
data class ManualCategorySample(
    val pkg: String,
    val label: String,
    val categoryId: Int,
)

/** 预置分类定义、内置离线建议库、系统类别映射与自动归类规则（纯 Kotlin，可单测）。 */
object AppCategoryCatalog {
    val presets: List<PresetCategory> = listOf(
        PresetCategory(CategoryIds.SOCIAL, "社交", "Social", 0xFF2F80ED.toInt()),
        PresetCategory(CategoryIds.VIDEO, "视频", "Video", 0xFFF25F5C.toInt()),
        PresetCategory(CategoryIds.MUSIC, "音乐音频", "Music & Audio", 0xFF9B51E0.toInt()),
        PresetCategory(CategoryIds.GAME, "游戏", "Games", 0xFF6C5CE7.toInt()),
        PresetCategory(CategoryIds.NEWS, "新闻资讯", "News", 0xFFF2994A.toInt()),
        PresetCategory(CategoryIds.READING, "学习阅读", "Learning & Reading", 0xFF27AE60.toInt()),
        PresetCategory(CategoryIds.WORK, "工作办公", "Work & Office", 0xFF34495E.toInt()),
        PresetCategory(CategoryIds.FINANCE, "金融理财", "Finance", 0xFF16A085.toInt()),
        PresetCategory(CategoryIds.SHOPPING, "购物", "Shopping", 0xFFEB5757.toInt()),
        PresetCategory(CategoryIds.LIFE, "生活服务", "Life Services", 0xFFF2C94C.toInt()),
        PresetCategory(CategoryIds.MAPS, "出行地图", "Travel & Maps", 0xFF56CCF2.toInt()),
        PresetCategory(CategoryIds.HEALTH, "健康运动", "Health & Fitness", 0xFF00B894.toInt()),
        PresetCategory(CategoryIds.PHOTO, "摄影剪辑", "Photo & Video Editing", 0xFFBB6BD9.toInt()),
        PresetCategory(CategoryIds.TOOLS, "工具", "Tools", 0xFF4F6BED.toInt()),
        PresetCategory(CategoryIds.SYSTEM, "系统", "System", 0xFF7F8C8D.toInt()),
        PresetCategory(CategoryIds.UNCLASSIFIED, "未分类", "Uncategorized", 0xFF9AA0A6.toInt()),
    )

    /** 自定义分类可选 12 色。 */
    val customColors: List<Int> = listOf(
        0xFF2F80ED.toInt(), 0xFF56CCF2.toInt(), 0xFF27AE60.toInt(), 0xFF00B894.toInt(),
        0xFFF2C94C.toInt(), 0xFFF2994A.toInt(), 0xFFEB5757.toInt(), 0xFFF25F5C.toInt(),
        0xFFBB6BD9.toInt(), 0xFF9B51E0.toInt(), 0xFF6C5CE7.toInt(), 0xFF7F8C8D.toInt(),
    )

    fun presetById(id: Int): PresetCategory? = presets.firstOrNull { it.id == id }

    /** 预置分类若未改名则按语言显示，改名后始终显示用户名称。 */
    fun displayName(id: Int, storedName: String, english: Boolean): String {
        val preset = presetById(id) ?: return storedName
        if (storedName != preset.nameZh) return storedName
        return if (english) preset.nameEn else preset.nameZh
    }

    // ---- 内置离线常见应用建议库（覆盖常见应用，可被用户手动改） ----
    private val builtinExact: Map<String, Int> = mapOf(
        // 社交
        "com.tencent.mm" to CategoryIds.SOCIAL,
        "com.tencent.mobileqq" to CategoryIds.SOCIAL,
        "com.tencent.tim" to CategoryIds.SOCIAL,
        "com.sina.weibo" to CategoryIds.SOCIAL,
        "com.xingin.xhs" to CategoryIds.SOCIAL,
        "com.immomo.momo" to CategoryIds.SOCIAL,
        "com.duowan.kiwi" to CategoryIds.SOCIAL,
        // 视频
        "com.ss.android.ugc.aweme" to CategoryIds.VIDEO,
        "com.ss.android.ugc.aweme.lite" to CategoryIds.VIDEO,
        "com.smile.gifmaker" to CategoryIds.VIDEO,
        "com.kuaishou.nebula" to CategoryIds.VIDEO,
        "tv.danmaku.bili" to CategoryIds.VIDEO,
        "com.tencent.qqlive" to CategoryIds.VIDEO,
        "com.iqiyi.i18n" to CategoryIds.VIDEO,
        "com.qiyi.video" to CategoryIds.VIDEO,
        "com.youku.phone" to CategoryIds.VIDEO,
        "com.hunantv.imgo.activity" to CategoryIds.VIDEO,
        // 音乐音频
        "com.netease.cloudmusic" to CategoryIds.MUSIC,
        "com.tencent.qqmusic" to CategoryIds.MUSIC,
        "com.kugou.android" to CategoryIds.MUSIC,
        "com.luna.music" to CategoryIds.MUSIC,
        "com.ximalaya.ting.android" to CategoryIds.MUSIC,
        "com.kuwo.player" to CategoryIds.MUSIC,
        // 新闻资讯
        "com.ss.android.article.news" to CategoryIds.NEWS,
        "com.tencent.news" to CategoryIds.NEWS,
        "com.sohu.newsclient" to CategoryIds.NEWS,
        "com.netease.newsreader.activity" to CategoryIds.NEWS,
        "com.zhihu.android" to CategoryIds.NEWS,
        // 学习阅读
        "com.dragon.read" to CategoryIds.READING,
        "com.qidian.QDReader" to CategoryIds.READING,
        "com.tencent.weread" to CategoryIds.READING,
        "com.ss.android.article.lite" to CategoryIds.READING,
        "com.chaoxing.mobile" to CategoryIds.READING,
        // 工作办公
        "com.alibaba.android.rimet" to CategoryIds.WORK,
        "com.ss.android.lark" to CategoryIds.WORK,
        "com.tencent.wework" to CategoryIds.WORK,
        "com.wps.office" to CategoryIds.WORK,
        "com.microsoft.office.word" to CategoryIds.WORK,
        "com.microsoft.office.excel" to CategoryIds.WORK,
        "com.evernote" to CategoryIds.WORK,
        // 金融理财
        "com.eg.android.AlipayGphone" to CategoryIds.FINANCE,
        "com.icbc" to CategoryIds.FINANCE,
        "com.chinamworld.main" to CategoryIds.FINANCE,
        "com.cmbchina.ccd.pluto.cmbActivity" to CategoryIds.FINANCE,
        "com.unionpay" to CategoryIds.FINANCE,
        // 购物
        "com.taobao.taobao" to CategoryIds.SHOPPING,
        "com.jingdong.app.mall" to CategoryIds.SHOPPING,
        "com.xunmeng.pinduoduo" to CategoryIds.SHOPPING,
        "com.tmall.wireless" to CategoryIds.SHOPPING,
        "com.taobao.idlefish" to CategoryIds.SHOPPING,
        // 生活服务
        "com.sankuai.meituan" to CategoryIds.LIFE,
        "me.ele" to CategoryIds.LIFE,
        "com.dianping.v1" to CategoryIds.LIFE,
        "com.xunmeng.pinduoduo.service" to CategoryIds.LIFE,
        // 出行地图
        "com.autonavi.minimap" to CategoryIds.MAPS,
        "com.baidu.BaiduMap" to CategoryIds.MAPS,
        "com.sdu.didi.psnger" to CategoryIds.MAPS,
        "com.MobileTicket" to CategoryIds.MAPS,
        "com.tencent.map" to CategoryIds.MAPS,
        // 健康运动
        "com.gotokeep.keep" to CategoryIds.HEALTH,
        "com.huawei.health" to CategoryIds.HEALTH,
        "com.xiaomi.hm.health" to CategoryIds.HEALTH,
        "com.strava" to CategoryIds.HEALTH,
        // 摄影剪辑
        "com.mt.mtxx.mtxx" to CategoryIds.PHOTO,
        "com.lemon.lv" to CategoryIds.PHOTO,
        "com.wondershare.filmorago" to CategoryIds.PHOTO,
        "com.tencent.ttpic" to CategoryIds.PHOTO,
        // 工具
        "com.larus.nova" to CategoryIds.TOOLS,
        "com.android.calculator2" to CategoryIds.TOOLS,
        "com.android.calculator" to CategoryIds.TOOLS,
        "com.android.deskclock" to CategoryIds.TOOLS,
        "com.miui.calculator" to CategoryIds.TOOLS,
        "com.miui.compass" to CategoryIds.TOOLS,
        "com.android.fileexplorer" to CategoryIds.TOOLS,
        "com.android.vending" to CategoryIds.TOOLS,
        // 系统
        "com.android.settings" to CategoryIds.SYSTEM,
        "com.android.systemui" to CategoryIds.SYSTEM,
        "com.android.launcher" to CategoryIds.SYSTEM,
        "com.android.launcher3" to CategoryIds.SYSTEM,
        "com.miui.home" to CategoryIds.SYSTEM,
        "com.android.updater" to CategoryIds.SYSTEM,
        "com.android.providers.downloads" to CategoryIds.SYSTEM,
    )

    private val builtinPrefixes: List<Pair<String, Int>> = listOf(
        "com.tencent.tmgp." to CategoryIds.GAME,
        "com.miHoYo." to CategoryIds.GAME,
        "com.netease." to CategoryIds.GAME,
        "com.epicgames." to CategoryIds.GAME,
        "com.ea." to CategoryIds.GAME,
        "com.gameloft." to CategoryIds.GAME,
        "com.android.settings." to CategoryIds.SYSTEM,
        "com.android.providers." to CategoryIds.SYSTEM,
        "com.miui." to CategoryIds.SYSTEM,
        "com.xiaomi." to CategoryIds.SYSTEM,
        "com.huawei." to CategoryIds.SYSTEM,
        "com.hihonor." to CategoryIds.SYSTEM,
        "com.coloros." to CategoryIds.SYSTEM,
        "com.oplus." to CategoryIds.SYSTEM,
        "com.vivo." to CategoryIds.SYSTEM,
        "com.samsung.android." to CategoryIds.SYSTEM,
        "com.google.android.gms" to CategoryIds.SYSTEM,
    )

    /** 应用名称中的明确功能词：新闻/资讯优先于视频，剪辑/摄影优先于视频，避免新闻被划成视频。 */
    private val labelRules: List<Pair<List<String>, Int>> = listOf(
        listOf("新闻", "资讯", "日报", "晚报", "时报", "快讯", "头条", "澎湃", "财联社", "it之家", "学习强国") to CategoryIds.NEWS,
        listOf("阅读", "读书", "小说", "书城", "漫画", "听书", "学习", "课程", "题库", "背单词", "词典", "教育", "超星") to CategoryIds.READING,
        listOf("银行", "支付", "钱包", "理财", "证券", "股票", "基金", "信用卡", "贷款", "记账", "云闪付", "支付宝") to CategoryIds.FINANCE,
        listOf("商城", "购物", "淘宝", "京东", "拼多多", "闲鱼", "唯品会", "得物") to CategoryIds.SHOPPING,
        listOf("地图", "导航", "打车", "出行", "铁路", "航旅", "机票", "酒店", "旅行", "携程", "飞猪", "去哪儿", "滴滴", "高德") to CategoryIds.MAPS,
        listOf("健康", "运动", "健身", "计步", "跑步", "瑜伽", "keep") to CategoryIds.HEALTH,
        listOf("音乐", "电台", "播客", "唱吧", "全民k歌", "喜马拉雅") to CategoryIds.MUSIC,
        listOf("剪辑", "修图", "美图", "相机", "相册", "醒图", "剪映", "快影", "insta360", "全景") to CategoryIds.PHOTO,
        listOf("短视频", "视频", "影视", "直播", "影院", "电视剧", "电影", "优酷", "爱奇艺", "芒果tv", "哔哩哔哩", "抖音", "快手") to CategoryIds.VIDEO,
        listOf("办公", "文档", "表格", "演示", "邮件", "笔记", "待办", "协作", "wps", "飞书", "钉钉", "企业微信", "邮箱") to CategoryIds.WORK,
        listOf("游戏", "棋牌", "麻将", "斗地主", "王者荣耀", "和平精英", "原神") to CategoryIds.GAME,
        listOf("系统更新", "设置", "桌面", "启动器") to CategoryIds.SYSTEM,
        listOf("外卖", "美食", "菜谱", "天气", "团购", "家政", "美团", "饿了么", "大众点评") to CategoryIds.LIFE,
        listOf("云盘", "网盘", "文件", "浏览器", "输入法", "安全中心", "杀毒", "清理", "管家", "计算器", "时钟", "闹钟", "wifi", "万能钥匙", "传输", "解压", "压缩", "扫描", "翻译", "ai", "deepseek", "chatgpt", "appshare", "分享") to CategoryIds.TOOLS,
        listOf("微信", "qq", "微博", "小红书", "陌陌", "探探", "贴吧", "豆瓣") to CategoryIds.SOCIAL,
    )

    private val familySuffixes = listOf(
        "极速版", "大字版", "关怀版", "青春版", "学生版", "企业版", "国际版", "纯净版",
        "免费版", "精简版", "标准版", "正式版", "手机版", "客户端", "专业版", "概念版",
        "hd", "pro", "lite", "plus",
    )

    /** 去掉版本/渠道后缀，得到同一系列应用的稳定名称键。 */
    private fun normalizeFamilyLabel(label: String?): String {
        if (label.isNullOrBlank()) return ""
        var s = label.lowercase(java.util.Locale.ROOT)
            .replace(Regex("[\\s\\-_–—·.:：()（）【】\\[\\]|/]+"), "")
        var changed = true
        while (changed) {
            changed = false
            for (suf in familySuffixes) {
                if (s.endsWith(suf) && s.length > suf.length) {
                    s = s.dropLast(suf.length)
                    changed = true
                }
            }
        }
        return s
    }

    /** 从用户手动归类学习：仅同系列（版本后缀归一后同名，或同一应用包名子系列）才沿用，避免跨产品误判。 */
    fun learnedFromManual(pkg: String, label: String?, samples: List<ManualCategorySample>): Int? {
        if (samples.isEmpty()) return null
        val targetLabel = normalizeFamilyLabel(label)
        if (targetLabel.length >= 2) {
            for (s in samples) {
                if (s.categoryId == CategoryIds.UNCLASSIFIED) continue
                val sl = normalizeFamilyLabel(s.label)
                if (sl.length >= 2 && sl == targetLabel) return s.categoryId
            }
        }
        val targetPkg = pkg.lowercase(java.util.Locale.ROOT)
        for (s in samples) {
            if (s.categoryId == CategoryIds.UNCLASSIFIED) continue
            val sp = s.pkg.lowercase(java.util.Locale.ROOT)
            // 至少三段包名才做同族前缀，避免把 com.tencent.* 不同产品混为一类
            if (sp.count { it == '.' } >= 2 && targetPkg.startsWith("$sp.")) return s.categoryId
        }
        return null
    }

    private fun labelSuggestion(label: String?): Int? {
        if (label.isNullOrBlank()) return null
        val s = label.lowercase(java.util.Locale.ROOT).replace(Regex("\\s+"), "")
        for ((kws, id) in labelRules) {
            if (kws.any { s.contains(it.lowercase(java.util.Locale.ROOT)) }) return id
        }
        return null
    }

    /** 内置建议：先精确包名，再应用名称明确功能词，再包名关键词，再前缀规则。 */
    fun builtinSuggestion(pkg: String, label: String? = null): Int? {
        builtinExact[pkg]?.let { return it }
        labelSuggestion(label)?.let { return it }
        pkg.lowercase(java.util.Locale.US).let { p ->
            for ((kw, id) in keywordRules) {
                if (p.contains(kw)) return id
            }
        }
        for ((prefix, id) in builtinPrefixes) {
            if (pkg.startsWith(prefix)) return id
        }
        return null
    }

    private val keywordRules: List<Pair<String, Int>> = listOf(
        "music" to CategoryIds.MUSIC, "audio" to CategoryIds.MUSIC, "podcast" to CategoryIds.MUSIC,
        "cloudmusic" to CategoryIds.MUSIC, "kugou" to CategoryIds.MUSIC, "kuwo" to CategoryIds.MUSIC,
        // 新闻/阅读类关键词排在视频前，避免同时命中时把新闻归成视频
        "news" to CategoryIds.NEWS, "zhihu" to CategoryIds.NEWS,
        "reader" to CategoryIds.READING, "book" to CategoryIds.READING, "read" to CategoryIds.READING,
        "chaoxing" to CategoryIds.READING,
        "video" to CategoryIds.VIDEO, "bilibili" to CategoryIds.VIDEO, "danmaku" to CategoryIds.VIDEO,
        "douyin" to CategoryIds.VIDEO, "kuaishou" to CategoryIds.VIDEO, "qqlive" to CategoryIds.VIDEO,
        "iqiyi" to CategoryIds.VIDEO, "youku" to CategoryIds.VIDEO,
        "camera" to CategoryIds.PHOTO, "gallery" to CategoryIds.PHOTO, "photo" to CategoryIds.PHOTO,
        "mtxx" to CategoryIds.PHOTO, "filmora" to CategoryIds.PHOTO, "wondershare" to CategoryIds.PHOTO,
        "map" to CategoryIds.MAPS, "didi" to CategoryIds.MAPS, "amap" to CategoryIds.MAPS,
        "baidumap" to CategoryIds.MAPS, "trip" to CategoryIds.MAPS, "travel" to CategoryIds.MAPS,
        "alipay" to CategoryIds.FINANCE, "wallet" to CategoryIds.FINANCE, "bank" to CategoryIds.FINANCE,
        "unionpay" to CategoryIds.FINANCE,
        "taobao" to CategoryIds.SHOPPING, "jingdong" to CategoryIds.SHOPPING, "pinduoduo" to CategoryIds.SHOPPING,
        "tmall" to CategoryIds.SHOPPING, "idlefish" to CategoryIds.SHOPPING,
        "weibo" to CategoryIds.SOCIAL,
        "office" to CategoryIds.WORK, "wps" to CategoryIds.WORK, "mail" to CategoryIds.WORK,
        "doc" to CategoryIds.WORK, "note" to CategoryIds.WORK, "dingtalk" to CategoryIds.WORK, "lark" to CategoryIds.WORK,
        "health" to CategoryIds.HEALTH, "fitness" to CategoryIds.HEALTH, "sport" to CategoryIds.HEALTH,
        "keep" to CategoryIds.HEALTH, "step" to CategoryIds.HEALTH,
        "game" to CategoryIds.GAME, "tmgp" to CategoryIds.GAME, "mihoyo" to CategoryIds.GAME,
        "weather" to CategoryIds.LIFE, "meituan" to CategoryIds.LIFE, "ele.me" to CategoryIds.LIFE,
        "dianping" to CategoryIds.LIFE,
        "browser" to CategoryIds.TOOLS, "calculator" to CategoryIds.TOOLS, "deskclock" to CategoryIds.TOOLS,
        "compass" to CategoryIds.TOOLS, "fileexplorer" to CategoryIds.TOOLS, "filemanager" to CategoryIds.TOOLS,
        "settings" to CategoryIds.SYSTEM, "systemui" to CategoryIds.SYSTEM, "launcher" to CategoryIds.SYSTEM,
        "provider" to CategoryIds.SYSTEM, "inputmethod" to CategoryIds.SYSTEM, "keyboard" to CategoryIds.SYSTEM,
    )

    /** 将系统 ApplicationInfo.category 映射到预置分类；无明确类别返回 null。 */
    fun systemCategorySuggestion(androidCategory: Int): Int? = when (androidCategory) {
        ApplicationInfo.CATEGORY_GAME -> CategoryIds.GAME
        ApplicationInfo.CATEGORY_SOCIAL -> CategoryIds.SOCIAL
        ApplicationInfo.CATEGORY_VIDEO -> CategoryIds.VIDEO
        ApplicationInfo.CATEGORY_AUDIO -> CategoryIds.MUSIC
        ApplicationInfo.CATEGORY_IMAGE -> CategoryIds.PHOTO
        ApplicationInfo.CATEGORY_MAPS -> CategoryIds.MAPS
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> CategoryIds.WORK
        ApplicationInfo.CATEGORY_NEWS -> CategoryIds.NEWS
        else -> null
    }

    /**
     * 自动归类（手动归类由调用方先拦截）：
     * 学习手动同系列 → 内置包名/名称规则 → 系统类别 → 兜底（用户应用=未分类，系统应用=系统）。
     * 返回 categoryId 与来源 LEARNED_AUTO / BUILTIN_AUTO / SYSTEM_AUTO。
     */
    fun autoAssign(
        pkg: String,
        androidCategory: Int,
        isSystemApp: Boolean,
        label: String? = null,
        manualSamples: List<ManualCategorySample> = emptyList(),
        source: AppSource? = null,
    ): Pair<Int, String> {
        // 系统组件与系统模块（APEX）默认直接归“系统”，不走名称/包名规则；用户手动分类由调用方优先拦截
        if (source == AppSource.SYSTEM_COMPONENT || source == AppSource.SYSTEM_MODULE) {
            return CategoryIds.SYSTEM to "SYSTEM_AUTO"
        }
        learnedFromManual(pkg, label, manualSamples)?.let { return it to "LEARNED_AUTO" }
        builtinSuggestion(pkg, label)?.let { return it to "BUILTIN_AUTO" }
        systemCategorySuggestion(androidCategory)?.let { return it to "SYSTEM_AUTO" }
        return if (isSystemApp) CategoryIds.SYSTEM to "SYSTEM_AUTO"
        else CategoryIds.UNCLASSIFIED to "SYSTEM_AUTO"
    }
}