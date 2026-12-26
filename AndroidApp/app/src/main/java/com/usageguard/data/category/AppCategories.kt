package com.usageguard.data.category

import android.content.pm.ApplicationInfo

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

    /** 内置建议：先精确包名，再名称/包名关键词，再前缀规则。 */
    fun builtinSuggestion(pkg: String): Int? {
        builtinExact[pkg]?.let { return it }
        pkg.toLowerCase(java.util.Locale.US).let { p ->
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
        "news" to CategoryIds.NEWS, "zhihu" to CategoryIds.NEWS, "weibo" to CategoryIds.SOCIAL,
        "reader" to CategoryIds.READING, "book" to CategoryIds.READING, "read" to CategoryIds.READING,
        "chaoxing" to CategoryIds.READING,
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
     * 内置建议 → 系统类别 → 兜底（用户应用=未分类，系统应用=系统）。
     * 返回 categoryId 与来源 BUILTIN_AUTO / SYSTEM_AUTO。
     */
    fun autoAssign(pkg: String, androidCategory: Int, isSystemApp: Boolean): Pair<Int, String> {
        builtinSuggestion(pkg)?.let { return it to "BUILTIN_AUTO" }
        systemCategorySuggestion(androidCategory)?.let { return it to "SYSTEM_AUTO" }
        return if (isSystemApp) CategoryIds.SYSTEM to "SYSTEM_AUTO"
        else CategoryIds.UNCLASSIFIED to "SYSTEM_AUTO"
    }
}