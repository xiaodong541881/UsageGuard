package com.usageguard.data.repo

/**
 * 功能分类（第二批：使用统计——名称/类别标签与分类详情页）。
 * 注意：这是「功能分类」，与第一批的应用来源六桶分类（AppSource）完全独立，不得混用。
 * 优先结合系统应用分类信息（可用时），再按包名/名称关键词兜底，无法识别归入「其他」。
 */
enum class FunctionalCategory(val label: String, val icon: String) {
    OTHER("其他", "▧"),
    GAME("游戏", "🎮"),
    OFFICE("效率办公", "💼"),
    TOOL("实用工具", "🛠️"),
    SOCIAL("聊天社交", "💬"),
    PHOTO("摄影摄像", "📷"),
    SHOPPING("时尚购物", "🛍️"),
    VIDEO("影音视听", "🎬"),
    READING("图书阅读", "📖"),
    HOME("居家生活", "🏠"),
    NEWS("新闻资讯", "📰"),
    EDUCATION("学习教育", "🎓"),
    TRAVEL("旅行交通", "✈️"),
    FINANCE("金融理财", "💳"),
    HEALTH("医疗健康", "❤️"),
}

/** 固定展示顺序（与需求列表一致；分类列表按合计降序、并列时按此顺序）。 */
val FUNCTIONAL_CATEGORIES: List<FunctionalCategory> = listOf(
    FunctionalCategory.OTHER,
    FunctionalCategory.GAME,
    FunctionalCategory.OFFICE,
    FunctionalCategory.TOOL,
    FunctionalCategory.SOCIAL,
    FunctionalCategory.PHOTO,
    FunctionalCategory.SHOPPING,
    FunctionalCategory.VIDEO,
    FunctionalCategory.READING,
    FunctionalCategory.HOME,
    FunctionalCategory.NEWS,
    FunctionalCategory.EDUCATION,
    FunctionalCategory.TRAVEL,
    FunctionalCategory.FINANCE,
    FunctionalCategory.HEALTH,
)

/**
 * 功能分类判定（纯函数，可单测）：包名/名称关键词规则。
 * 分支优先级（自上而下）：游戏→影音→社交→摄影→购物→阅读→办公→学习→新闻→金融→健康→旅行→居家→工具→其他。
 */
fun functionalCategoryOf(pkg: String, label: String): FunctionalCategory {
    val p = pkg.lowercase()
    val l = label.lowercase()
    return when {
        // 游戏
        p.contains("game") || p.contains("tmgp") || l.contains("游戏") -> FunctionalCategory.GAME
        // 影音视听
        p.contains("video") || p.contains("tv") || p.contains("music") || p.contains("bili") ||
            p.contains("douyin") || p.contains("kuaishou") || p.contains("youku") || p.contains("iqiyi") ||
            p.contains("qqmusic") || p.contains("spotify") || l.contains("视频") || l.contains("音乐") ||
            l.contains("影视") || l.contains("直播") || l.contains("抖音") || l.contains("快手") ||
            l.contains("哔哩") || l.contains("优酷") || l.contains("爱奇艺") || l.contains("追剧") ->
            FunctionalCategory.VIDEO
        // 聊天社交
        p.contains("tencent.mm") || p.contains("wechat") || p.contains("com.tencent.mobileqq") ||
            p.contains("weibo") || p.contains("tieba") || p.contains("qq") || p.contains("discord") ||
            p.contains("telegram") || p.contains("whatsapp") || l.contains("微信") || l.contains("qq") ||
            l.contains("微博") || l.contains("贴吧") || l.contains("聊天") || l.contains("社交") ->
            FunctionalCategory.SOCIAL
        // 摄影摄像
        p.contains("camera") || p.contains("photo") || p.contains("gallery") || p.contains("mtxx") ||
            p.contains("meitu.") || p.contains("instagram") || l.contains("相机") || l.contains("拍照") ||
            l.contains("摄影") || l.contains("相册") || l.contains("美图") || l.contains("修图") ||
            l.contains("滤镜") -> FunctionalCategory.PHOTO
        // 时尚购物
        p.contains("taobao") || p.contains("tmall") || p.contains("jd") || p.contains("pinduoduo") ||
            p.contains("shop") || p.contains("xianyu") || p.contains("suning") ||
            l.contains("购物") || l.contains("商城") || l.contains("淘宝") || l.contains("京东") ||
            l.contains("拼多多") || l.contains("天猫") || l.contains("唯品会") || l.contains("闲鱼") ->
            FunctionalCategory.SHOPPING
        // 图书阅读
        p.contains("reader") || p.contains("book") || p.contains("novel") || p.contains("comic") ||
            p.contains("qidian") || l.contains("阅读") || l.contains("小说") || l.contains("读书") ||
            l.contains("漫画") || l.contains("书城") || l.contains("起点") || l.contains("番茄小说") ->
            FunctionalCategory.READING
        // 效率办公
        p.contains("office") || p.contains("wps") || p.contains("dingtalk") || p.contains("feishu") ||
            p.contains("lark") || p.contains("evernote") || l.contains("办公") || l.contains("文档") ||
            l.contains("会议") || l.contains("笔记") || l.contains("钉钉") || l.contains("飞书") ||
            l.contains("企业微信") -> FunctionalCategory.OFFICE
        // 学习教育
        p.contains("edu") || p.contains("school") || p.contains("class") || p.contains("course") ||
            p.contains("study") || p.contains("xuexi") || p.contains("duolingo") || l.contains("学习") ||
            l.contains("教育") || l.contains("课程") || l.contains("课堂") || l.contains("作业") ||
            l.contains("考试") || l.contains("慕课") || l.contains("单词") || l.contains("大学") ->
            FunctionalCategory.EDUCATION
        // 新闻资讯
        p.contains("news") || p.contains("toutiao") || p.contains("thepaper") || l.contains("新闻") ||
            l.contains("资讯") || l.contains("头条") || l.contains("日报") || l.contains("晚报") ->
            FunctionalCategory.NEWS
        // 金融理财
        p.contains("bank") || p.contains("alipay") || p.contains("pay") || p.contains("finance") ||
            p.contains("stock") || p.contains("fund") || p.contains("insurance") || p.contains("unionpay") ||
            p.contains("cmb") || p.contains("icbc") || p.contains("ccb") || l.contains("银行") ||
            l.contains("支付") || l.contains("理财") || l.contains("股票") || l.contains("基金") ||
            l.contains("保险") || l.contains("信用卡") || l.contains("支付宝") -> FunctionalCategory.FINANCE
        // 医疗健康
        p.contains("health") || p.contains("hospital") || p.contains("doctor") || p.contains("med") ||
            p.contains("fitness") || p.contains("sport") || p.contains("sleep") || l.contains("医疗") ||
            l.contains("健康") || l.contains("医生") || l.contains("医院") || l.contains("药") ||
            l.contains("健身") || l.contains("跑步") || l.contains("瑜伽") || l.contains("睡眠") ||
            l.contains("血压") -> FunctionalCategory.HEALTH
        // 旅行交通
        p.contains("travel") || p.contains("trip") || p.contains("ctrip") || p.contains("qunar") ||
            p.contains("fliggy") || p.contains("12306") || p.contains("airbnb") || p.contains("map") ||
            p.contains("navi") || p.contains("didi") || p.contains("uber") || l.contains("旅行") ||
            l.contains("旅游") || l.contains("机票") || l.contains("酒店") || l.contains("火车") ||
            l.contains("高铁") || l.contains("航班") || l.contains("地图") || l.contains("导航") ||
            l.contains("出行") -> FunctionalCategory.TRAVEL
        // 居家生活
        p.contains("home") || p.contains("house") || p.contains("food") || p.contains("takeout") ||
            p.contains("eleme") || l.contains("家政") || l.contains("家居") || l.contains("租房") ||
            l.contains("房产") || l.contains("美食") || l.contains("菜谱") || l.contains("外卖") ||
            l.contains("快递") || l.contains("做饭") -> FunctionalCategory.HOME
        // 实用工具
        p.contains("tool") || p.contains("cleaner") || p.contains("browser") || p.contains("keyboard") ||
            p.contains("weather") || p.contains("calculator") || p.contains("translate") || p.contains("dict") ||
            p.contains("launcher") || p.contains("file") || p.contains("clean") || l.contains("工具") ||
            l.contains("助手") || l.contains("管家") || l.contains("清理") || l.contains("浏览器") ||
            l.contains("输入法") || l.contains("日历") || l.contains("时钟") || l.contains("天气") ||
            l.contains("计算器") || l.contains("翻译") || l.contains("词典") || l.contains("文件") ||
            l.contains("备忘录") || l.contains("记录") || l.contains("设置") -> FunctionalCategory.TOOL
        else -> FunctionalCategory.OTHER
    }
}
