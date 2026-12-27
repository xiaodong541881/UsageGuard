package com.usageguard.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.usageguard.data.repo.AppGraph
import com.usageguard.data.repo.FunctionalCategory
import com.usageguard.monitor.MonitorManager
import com.usageguard.ui.common.UsageModeViewModel
import com.usageguard.ui.common.UsageMode
import kotlinx.coroutines.flow.MutableStateFlow
import com.usageguard.data.category.CategoryIds
import com.usageguard.ui.screens.AppsScreen
import com.usageguard.ui.screens.CategoryStatsScreen
import com.usageguard.ui.screens.CategoryDetailScreen
import com.usageguard.ui.screens.CategoryManageScreen
import com.usageguard.ui.screens.CategoryAssignScreen
import com.usageguard.ui.screens.DisplayScreen
import com.usageguard.ui.screens.LanguageScreen
import com.usageguard.ui.screens.NetworkDetailScreen
import com.usageguard.ui.screens.InstallTimelineScreen
import com.usageguard.ui.screens.AppStorageScreen
import com.usageguard.ui.screens.AppStorageDetailScreen
import com.usageguard.ui.screens.OwnStorageScreen
import com.usageguard.ui.screens.PrivacyRiskScanScreen
import com.usageguard.ui.screens.StandbyScreen
import com.usageguard.ui.screens.StandbyDetailScreen
import com.usageguard.ui.screens.NotificationStatsScreen
import com.usageguard.ui.screens.ReminderSettingsScreen
import com.usageguard.ui.screens.BatteryDiagnosisScreen
import com.usageguard.ui.screens.DailyReportScreen
import com.usageguard.ui.screens.AboutScreen
import com.usageguard.ui.screens.ContactAuthorScreen
import com.usageguard.ui.screens.SupportAuthorScreen
import com.usageguard.ui.screens.AppDetailScreen
import com.usageguard.ui.screens.AppProfileScreen
import com.usageguard.ui.screens.BackupAppScreen
import com.usageguard.ui.screens.ChangelogDetailScreen
import com.usageguard.ui.screens.ChangelogListScreen
import com.usageguard.ui.screens.FeaturesScreen
import com.usageguard.ui.screens.HomeScreen
import com.usageguard.ui.screens.LicenseScreen
import com.usageguard.ui.screens.ThirdPartyLicensesScreen
import com.usageguard.ui.screens.ThirdPartyLicenseDetailScreen
import com.usageguard.ui.screens.OnboardScreen
import com.usageguard.ui.screens.AdvancedSetupScreen
import com.usageguard.ui.screens.PairingScreen
import com.usageguard.ui.screens.PermManageScreen
import com.usageguard.ui.screens.PermissionsScreen
import com.usageguard.ui.screens.RecordsAppScreen
import com.usageguard.ui.screens.RecordsCategoryScreen
import com.usageguard.ui.screens.RecordsScreen
import com.usageguard.ui.screens.RulesScreen
import com.usageguard.ui.screens.PrivacyScreen
import com.usageguard.ui.screens.SettingsScreen
import com.usageguard.ui.screens.SystemHistoryScreen
import com.usageguard.ui.screens.ExclusionsScreen
import com.usageguard.ui.screens.CaptureScreen
import com.usageguard.ui.screens.NotificationsScreen
import com.usageguard.ui.screens.DataScreen
import com.usageguard.ui.screens.BatteryAppDetailScreen
import com.usageguard.ui.screens.ExportScreen
import com.usageguard.ui.screens.BatteryAppsScreen
import com.usageguard.ui.screens.BatteryHomeScreen
import com.usageguard.ui.screens.BatteryUsageScreen
import com.usageguard.ui.screens.EventDetailScreen
import com.usageguard.ui.screens.WeeklyReportScreen
import com.usageguard.ui.screens.UsageAppsScreen
import com.usageguard.ui.screens.UsageCategoryDetailScreen
import com.usageguard.ui.screens.UsageOverviewScreen
import com.usageguard.notify.Notifier
import com.usageguard.update.UpdateManager
import com.usageguard.ui.theme.Bg
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.UsageGuardTheme
import com.usageguard.ui.update.UpdateDialog
import com.usageguard.util.Range

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 生产环境使用真实数据仓库（Room + 系统记录解析）
        AppGraph.init(applicationContext)
        // v2.5.1：English 模式已撤下，历史英文偏好自动回落为简体中文
        val bootPrefs = applicationContext.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE)
        if (bootPrefs.getString("language", "system") == "en") {
            bootPrefs.edit().putString("language", "zh").apply()
        }
        UpdateManager.initialize(applicationContext)
        // AppGraph.init 已创建 MonitorManager 并接线事件落库；补一次探针广播注册与通道状态检查
        AppGraph.monitor?.init()
        // 常驻监控状态 + 异常提醒通知通道
        Notifier.ensureChannels(applicationContext)
        handleUpdateIntent(intent)
        // 隐藏最近任务：根据偏好立即生效（设置页开关，防止最近任务截图暴露隐私）
        applyHideRecentTasks()
        setContent {
            // 主题档位由设置页写入 prefs（切换时 Activity.recreate() 使此处重新执行）
            val prefs = applicationContext.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE)
            val themeMode = prefs.getString("theme_mode", "system")
            UsageGuardTheme(
                darkTheme = when (themeMode) {
                    "light" -> false
                    "dark" -> true
                    else -> null
                }
            ) {
                UsageGuardApp()
            }
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUpdateIntent(intent)
    }
    override fun onResume() {
        super.onResume()
        UpdateManager.onAppForeground(applicationContext)
    }
    override fun onPause() {
        super.onPause()
        UpdateManager.onAppBackground()
    }
    /** 通知“新版本已下载，点击安装”进入 App 时，清掉待安装提示并请求调起系统安装确认。 */
    private fun handleUpdateIntent(intent: Intent?) {
        if (intent?.action == Notifier.ACTION_OPEN_UPDATE_INSTALL) {
            UpdateManager.onInstallNotificationOpened(applicationContext)
            intent.action = null
        }
    }
    /** 最近任务隐私保护：FLAG_SECURE 使系统最近任务/截图不再显示本应用内容。 */
    private fun applyHideRecentTasks() {
        val prefs = getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE)
        val flags = window.attributes.flags
        val wantSecure = prefs.getBoolean("hide_recent_tasks", false)
        val hasSecure = (flags and android.view.WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (wantSecure && !hasSecure) {
            window.setFlags(
                android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE
            )
        } else if (!wantSecure && hasSecure) {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
/** 全局共享的时间范围状态。 */
class RangeViewModel : ViewModel() {
    var range by mutableStateOf(Range.TODAY)
}
/** 主 Tab 导航：确定性地切换到主页面。
 *  popUpTo("home"){inclusive=false} 先弹出当前 tab 的所有栈帧回到首页（保留首页），
 *  launchSingleTop 防止重复入栈。不使用 saveState/restoreState——
 *  Navigation 2.8.4 的 restoreState 在目标为 startDestination 时会恢复最近一次保存的
 *  栈（实测从 [home, apps] 返回首页会错误地恢复到 apps），导致返回失效。 */
private fun navToMain(navController: androidx.navigation.NavHostController, route: String) {
    navController.navigate(route) {
        popUpTo("home") { inclusive = false }
        launchSingleTop = true
    }
}
@Composable
fun UsageGuardApp(
    rangeVm: RangeViewModel = viewModel(),
    usageModeVm: UsageModeViewModel = viewModel(),
) {
    val navController = rememberNavController()
    val repo = AppGraph.repository
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE)
    // v2.3.0：新安装默认 90 天保留；老用户已有配置保持不变。
    if (!prefs.contains("data_retention")) {
        prefs.edit().putInt("data_retention", 90).apply()
    }
    LaunchedEffect(Unit) { com.usageguard.notify.ReportAlarms.sync(context) }
    var onboarded by rememberSaveable {
        mutableStateOf(prefs.getBoolean("onboarded", false))
    }
    // 数据版本号：刷新后自增，触发首页与应用列表重新计算
    var dataTick by rememberSaveable { mutableStateOf(0L) }
    val scope = rememberCoroutineScope()
    val range = rangeVm.range
    val monitor = AppGraph.monitor
    val monitorState by (monitor?.state ?: remember { MutableStateFlow(MonitorManager.UiState()) }).collectAsState()
    val advanced = monitorState.advanced
    val usageMode = if (advanced) usageModeVm.mode else UsageMode.SCREEN
    LaunchedEffect(advanced) {
        if (!advanced) usageModeVm.mode = UsageMode.SCREEN
    }
    val updateState by UpdateManager.state.collectAsState()
    LaunchedEffect(updateState.installRequestToken) {
        if (updateState.installRequestToken > 0L) {
            UpdateManager.launchInstaller(context)
        }
    }
    // 每次打开应用自动刷新数据；首次流程完成后也会触发（onboarded false→true）
    // 同时用首次流程选择的方式自动开始监控
    LaunchedEffect(onboarded) {
        if (onboarded) {
            // 启动自动刷新放到 IO 线程：解析系统 AppOps 大段数据耗时 2-3 秒，
            // 之前在 Main 线程执行会卡住启动画面（MIUIScout 实测主线程阻塞 2.5-3.4s）。
            withContext(Dispatchers.IO) {
                AppGraph.repository.refresh()
                // v1.3.0：数据保留策略——清理超出保留期的旧记录（设置页数据管理配置）
                val keepDays = prefs.getInt("data_retention", 0)
                if (keepDays > 0) {
                    val cutoff = System.currentTimeMillis() - keepDays * 86_400_000L
                    val date = java.time.Instant.ofEpochMilli(cutoff)
                        .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
                    (AppGraph.repository as? com.usageguard.data.repo.RealUsageRepository)
                        ?.pruneOlderThan(cutoff, date)
                }
                // 冷启动不再弹出「某应用今日已用…」的底部 Toast：使用时长已经在首页/应用页展示，
                // 用户明确要求去掉启动打扰（保留设置页的每日超时提醒功能本身）。
            }
            dataTick++
            AppGraph.monitor?.autoStartIfNeeded()
        }
    }
    // 页面常开时定时刷新：今日屏幕使用时长/小时柱状图/记录数必须随时间实时更新，
// 不能只在冷启动时算一次。12s 一次，切后台立即停止。
    val lifecycleOwner = LocalLifecycleOwner.current
    var foreground by remember { mutableStateOf(true) }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> foreground = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> foreground = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(onboarded, foreground) {
        if (!onboarded || !foreground) return@LaunchedEffect
        while (true) {
            delay(12_000)
            withContext(Dispatchers.IO) { runCatching { AppGraph.repository.refresh() } }
            dataTick++
        }
    }
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val mainTabs = remember {
        listOf(
            MainTab("home", "首页", Icons.Filled.Home),
            MainTab("apps", "应用", Icons.AutoMirrored.Filled.List),
            MainTab("records", "记录", Icons.Filled.Warning),
            MainTab("settings", "设置", Icons.Filled.Settings),
        )
    }
    val mainTabIndex = remember(mainTabs) {
        mainTabs.mapIndexed { index, tab -> tab.route to index }.toMap()
    }
    val onMainTab = mainTabs.any { it.route == currentRoute }
    // 页面返回逻辑：次级页走 NavHost 默认返回；主 tab 页返回先回首页，首页再按一次退出
    var lastBackAt by rememberSaveable { mutableStateOf(0L) }
    if (onMainTab) {
        BackHandler {
            if (currentRoute == "home") {
                val now = SystemClock.elapsedRealtime()
                if (now - lastBackAt < 2000L) {
                    (context as? Activity)?.finish()
                } else {
                    lastBackAt = now
                    Toast.makeText(context, "再按一次退出应用", Toast.LENGTH_SHORT).show()
                }
            } else {
                navToMain(navController, "home")
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        Scaffold(
        containerColor = Bg,
        bottomBar = {
            if (onMainTab) {
                NavigationBar(containerColor = Bg) {
                    mainTabs.forEach { tab ->
                        val selected = currentRoute == tab.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (!selected) navToMain(navController, tab.route)
                            },
                            modifier = Modifier.testTag("tab_${tab.route}"),
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label, fontSize = 12.sp) },
                            colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                selectedIconColor = Primary,
                                selectedTextColor = Primary,
                                unselectedIconColor = TextSub,
                                unselectedTextColor = TextSub,
                                indicatorColor = Primary.copy(alpha = 0.14f)
                            )
                        )
                    }
                }
            }
        }
    ) { inner ->
        val tabDirection = { fromRoute: String?, toRoute: String? ->
            val from = mainTabIndex[fromRoute]
            val to = mainTabIndex[toRoute]
            if (from != null && to != null) {
                if (to > from) 1 else -1
            } else 0
        }
        NavHost(
            navController = navController,
            startDestination = if (onboarded) "home" else "onboard",
            modifier = Modifier.padding(inner),
            enterTransition = {
                val dir = tabDirection(initialState.destination.route, targetState.destination.route)
                if (dir != 0) {
                    slideInHorizontally(
                        animationSpec = tween(150, easing = FastOutSlowInEasing)
                    ) { (it * 0.08f * dir).toInt() } + fadeIn(animationSpec = tween(140))
                } else {
                    slideInHorizontally(
                        animationSpec = tween(240, easing = FastOutSlowInEasing)
                    ) { (it * 0.24f).toInt() } + fadeIn(animationSpec = tween(200))
                }
            },
            exitTransition = {
                val dir = tabDirection(initialState.destination.route, targetState.destination.route)
                if (dir != 0) {
                    slideOutHorizontally(
                        animationSpec = tween(140, easing = FastOutSlowInEasing)
                    ) { (-it * 0.05f * dir).toInt() } + fadeOut(animationSpec = tween(130))
                } else {
                    slideOutHorizontally(
                        animationSpec = tween(170, easing = FastOutSlowInEasing)
                    ) { (-it * 0.10f).toInt() } + fadeOut(animationSpec = tween(170))
                }
            },
            popEnterTransition = {
                val dir = tabDirection(initialState.destination.route, targetState.destination.route)
                if (dir != 0) {
                    slideInHorizontally(
                        animationSpec = tween(150, easing = FastOutSlowInEasing)
                    ) { (it * 0.08f * dir).toInt() } + fadeIn(animationSpec = tween(140))
                } else {
                    slideInHorizontally(
                        animationSpec = tween(200, easing = FastOutSlowInEasing)
                    ) { (-it * 0.12f).toInt() } + fadeIn(animationSpec = tween(160))
                }
            },
            popExitTransition = {
                val dir = tabDirection(initialState.destination.route, targetState.destination.route)
                if (dir != 0) {
                    slideOutHorizontally(
                        animationSpec = tween(140, easing = FastOutSlowInEasing)
                    ) { (-it * 0.05f * dir).toInt() } + fadeOut(animationSpec = tween(130))
                } else {
                    slideOutHorizontally(
                        animationSpec = tween(200, easing = FastOutSlowInEasing)
                    ) { (it * 0.24f).toInt() } + fadeOut(animationSpec = tween(170))
                }
            },
        ) {
            composable("onboard") {
                val manager = AppGraph.monitor
                if (manager != null) {
                    OnboardScreen(repo = repo, monitor = manager, onDone = {
                        onboarded = true
                        prefs.edit().putBoolean("onboarded", true).apply()
                        navController.navigate("home") {
                            popUpTo("onboard") { inclusive = true }
                        }
                        UpdateManager.onOnboarded(context)
                    })
                }
            }
            composable("home") {
                HomeScreen(
                    range = range, repo = repo,
                    onRangeChange = { rangeVm.range = it },
                    onOpenUsage = { navController.navigate("usage") { launchSingleTop = true } },
                    onOpenBattery = { navController.navigate("battery") { launchSingleTop = true } },
                    onOpenApp = { pkg -> navController.navigate("detail/$pkg") { launchSingleTop = true } },
                    onOpenApps = { navToMain(navController, "apps") },
                    onOpenRecords = { navToMain(navController, "records") },
                    onOpenEvent = { type, pkg, opKey, ts ->
                        navController.navigate("event/$type/$pkg/${Uri.encode(opKey)}/$ts") { launchSingleTop = true }
                    },
                    onOpenSettings = { navToMain(navController, "settings") },
                    onOpenAdvanced = { navController.navigate("advanced") { launchSingleTop = true } },
                    onOpenCategories = { navController.navigate("categories") { launchSingleTop = true } },
                    onOpenBatteryDiagnosis = { navController.navigate("battery/diagnosis") { launchSingleTop = true } },
                    onOpenStandby = { navController.navigate("battery/standby") { launchSingleTop = true } },
                    onOpenStorage = { navController.navigate("storage") { launchSingleTop = true } },
                    refreshKey = dataTick,
                    monitor = AppGraph.monitor,
                )
            }
            composable("categories") {
                CategoryStatsScreen(
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    onOpenCategory = { id -> navController.navigate("categories/$id") { launchSingleTop = true } },
                    onManage = { navController.navigate("categories/manage") { launchSingleTop = true } },
                    refreshKey = dataTick,
                    monitor = AppGraph.monitor,
                )
            }
            composable("categories/manage") {
                CategoryManageScreen(
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    onOpenAssign = { id -> navController.navigate("categories/manage/$id") { launchSingleTop = true } },
                    onOpenDetail = { id -> navController.navigate("categories/$id") { launchSingleTop = true } },
                    refreshKey = dataTick,
                )
            }
            composable(
                "categories/manage/{id}",
                arguments = listOf(navArgument("id") { type = NavType.IntType })
            ) { entry ->
                val id = entry.arguments?.getInt("id") ?: CategoryIds.UNCLASSIFIED
                CategoryAssignScreen(
                    categoryId = id,
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    refreshKey = dataTick,
                )
            }
            composable(
                "categories/{id}",
                arguments = listOf(navArgument("id") { type = NavType.IntType })
            ) { entry ->
                val id = entry.arguments?.getInt("id") ?: CategoryIds.UNCLASSIFIED
                CategoryDetailScreen(
                    categoryId = id,
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    onOpenApp = { pkg -> navController.navigate("detail/$pkg") { launchSingleTop = true } },
                    onManage = { navController.navigate("categories/manage/$id") { launchSingleTop = true } },
                    refreshKey = dataTick,
                    monitor = AppGraph.monitor,
                )
            }
            composable("usage") {
                UsageOverviewScreen(
                    mode = usageMode,
                    onModeChange = { usageModeVm.mode = it },
                    range = range,
                    onRangeChange = { rangeVm.range = it },
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    onOpenApps = { navController.navigate("usage/apps") { launchSingleTop = true } },
                    onOpenApp = { pkg -> navController.navigate("detail/$pkg") { launchSingleTop = true } },
                    refreshKey = dataTick,
                    showModeSwitcher = true,
                    onOpenCategories = { navController.navigate("categories") { launchSingleTop = true } },
                )
            }
            composable("usage/apps") {
                UsageAppsScreen(
                    mode = usageMode,
                    onModeChange = { usageModeVm.mode = it },
                    range = range,
                    onRangeChange = { rangeVm.range = it },
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    onOpenApp = { pkg -> navController.navigate("detail/$pkg") { launchSingleTop = true } },
                    onOpenCategory = { cat -> navController.navigate("usage/category/${cat.name}") { launchSingleTop = true } },
                    refreshKey = dataTick,
                    showModeSwitcher = advanced,
                )
            }
            composable(
                "usage/category/{cat}",
                arguments = listOf(navArgument("cat") { type = NavType.StringType })
            ) { entry ->
                val name = entry.arguments?.getString("cat") ?: "OTHER"
                UsageCategoryDetailScreen(
                    cat = runCatching { FunctionalCategory.valueOf(name) }.getOrDefault(FunctionalCategory.OTHER),
                    mode = usageMode,
                    onModeChange = { usageModeVm.mode = it },
                    range = range,
                    onRangeChange = { rangeVm.range = it },
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    onOpenApp = { pkg -> navController.navigate("detail/$pkg") { launchSingleTop = true } },
                    refreshKey = dataTick,
                    showModeSwitcher = advanced,
                )
            }
            composable("battery") {
                BatteryHomeScreen(
                    repo = repo,
                    onOpenBatteryUsage = { navController.navigate("battery/usage") { launchSingleTop = true } },
                    onOpenApp = { pkg -> navController.navigate("battery/app/$pkg") { launchSingleTop = true } },
                    onOpenAdvanced = { navController.navigate("advanced") { launchSingleTop = true } },
                    onOpenDiagnosis = { navController.navigate("battery/diagnosis") { launchSingleTop = true } },
                    onOpenStandby = { navController.navigate("battery/standby") { launchSingleTop = true } },
                    monitor = AppGraph.monitor,
                    refreshKey = dataTick,
                )
            }
            composable("battery/diagnosis") {
                BatteryDiagnosisScreen(
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    refreshKey = dataTick,
                    monitor = AppGraph.monitor,
                )
            }
            composable("battery/standby") {
                StandbyScreen(
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    refreshKey = dataTick,
                    onOpenDetail = { id -> navController.navigate("battery/standby/$id") { launchSingleTop = true } },
                )
            }
            composable("battery/standby/{id}") { entry ->
                val id = entry.arguments?.getString("id")?.toLongOrNull() ?: return@composable
                StandbyDetailScreen(repo = repo, recordId = id, onBack = { navController.popBackStack() })
            }
            composable("battery/usage") {
                BatteryUsageScreen(
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    onOpenBatteryApps = { navController.navigate("battery/apps") { launchSingleTop = true } },
                    refreshKey = dataTick,
                )
            }
            composable("battery/apps") {
                BatteryAppsScreen(
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    onOpenApp = { pkg -> navController.navigate("battery/app/$pkg") { launchSingleTop = true } },
                    onOpenAdvanced = { navController.navigate("advanced") { launchSingleTop = true } },
                    monitor = AppGraph.monitor,
                    refreshKey = dataTick,
                )
            }
            composable(
                "battery/app/{pkg}",
                arguments = listOf(navArgument("pkg") { type = NavType.StringType })
            ) { entry ->
                val pkg = entry.arguments?.getString("pkg") ?: ""
                BatteryAppDetailScreen(
                    pkg = pkg,
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    onOpenAdvanced = { navController.navigate("advanced") { launchSingleTop = true } },
                    monitor = AppGraph.monitor,
                    refreshKey = dataTick,
                )
            }
            composable("apps") {
                AppsScreen(
                    range = range, repo = repo,
                    onRangeChange = { rangeVm.range = it },
                    onOpenApp = { pkg -> navController.navigate("detail/$pkg") { launchSingleTop = true } },
                    onManageCategories = { navController.navigate("categories/manage") { launchSingleTop = true } },
                    refreshKey = dataTick,
                    monitor = AppGraph.monitor,
                )
            }
            composable("records") {
                RecordsScreen(
                    range = range, repo = repo,
                    onRangeChange = { rangeVm.range = it },
                    onOpenApp = { pkg -> navController.navigate("records/app/${Uri.encode(pkg)}") { launchSingleTop = true } },
                    onBack = { navController.popBackStack() },
                    onOpenCategory = { cat -> navController.navigate("records/category/${Uri.encode(cat)}") { launchSingleTop = true } },
                    onOpenAdvanced = { navController.navigate("advanced") { launchSingleTop = true } },
                    monitor = AppGraph.monitor,
                    onOpenEvent = { type, pkg, opKey, ts ->
                        navController.navigate("event/$type/$pkg/${Uri.encode(opKey)}/$ts") { launchSingleTop = true }
                    },
                    onOpenNet = { pkg -> navController.navigate("records/net/${Uri.encode(pkg)}") { launchSingleTop = true } },
                )
            }
            composable(
                "records/net/{pkg}",
                arguments = listOf(navArgument("pkg") { type = NavType.StringType })
            ) { entry ->
                val pkg = entry.arguments?.getString("pkg") ?: ""
                NetworkDetailScreen(
                    pkg = pkg,
                    repo = repo,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(
                "records/app/{pkg}",
                arguments = listOf(navArgument("pkg") { type = NavType.StringType })
            ) { entry ->
                val pkg = entry.arguments?.getString("pkg") ?: ""
                RecordsAppScreen(
                    pkg = pkg,
                    range = range, repo = repo,
                    onRangeChange = { rangeVm.range = it },
                    onBack = { navController.popBackStack() },
                    onOpenEvent = { type, pkg, opKey, ts ->
                        navController.navigate("event/$type/$pkg/${Uri.encode(opKey)}/$ts") { launchSingleTop = true }
                    },
                )
            }
            composable(
                "records/category/{cat}",
                arguments = listOf(navArgument("cat") { type = NavType.StringType })
            ) { entry ->
                val cat = entry.arguments?.getString("cat") ?: "其他"
                RecordsCategoryScreen(
                    cat = cat,
                    range = range, repo = repo,
                    onRangeChange = { rangeVm.range = it },
                    onBack = { navController.popBackStack() },
                    onOpenApp = { pkg -> navController.navigate("detail/$pkg") { launchSingleTop = true } },
                    onOpenEvent = { type, pkg, opKey, ts ->
                        navController.navigate("event/$type/$pkg/${Uri.encode(opKey)}/$ts") { launchSingleTop = true }
                    },
                )
            }
            composable(
                "event/{type}/{pkg}/{op}/{ts}",
                arguments = listOf(
                    navArgument("type") { type = NavType.StringType },
                    navArgument("pkg") { type = NavType.StringType },
                    navArgument("op") { type = NavType.StringType },
                    navArgument("ts") { type = NavType.LongType },
                )
            ) { entry ->
                val type = entry.arguments?.getString("type") ?: "permission"
                val pkg = entry.arguments?.getString("pkg") ?: ""
                val opKey = entry.arguments?.getString("op") ?: ""
                val ts = entry.arguments?.getLong("ts") ?: 0L
                EventDetailScreen(
                    type = type,
                    pkg = pkg,
                    opKey = opKey,
                    ts = ts,
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    onOpenApp = { appPkg -> navController.navigate("detail/$appPkg") { launchSingleTop = true } },
                )
            }
            composable("settings") {
                SettingsScreen(
                    repo = repo,
                    onRules = { navController.navigate("rules") { launchSingleTop = true } },
                    monitor = AppGraph.monitor,
                    onPairing = { navController.navigate("pairing") { launchSingleTop = true } },
                    onAdvanced = { navController.navigate("advanced") { launchSingleTop = true } },
                    onHistory = { navController.navigate("system_history") { launchSingleTop = true } },
                    onPerms = { navController.navigate("permissions") { launchSingleTop = true } },
                    onPrivacy = { navController.navigate("privacy") { launchSingleTop = true } },
                    onPrivacyRiskScan = { navController.navigate("privacy_risk_scan") { launchSingleTop = true } },
                    onExclusions = { navController.navigate("exclusions") { launchSingleTop = true } },
                    onCapture = { navController.navigate("capture") { launchSingleTop = true } },
                    onNotifications = { navController.navigate("notifications") { launchSingleTop = true } },
                    onNotificationStats = { navController.navigate("notification_stats") { launchSingleTop = true } },
                    onReminders = { navController.navigate("reminders") { launchSingleTop = true } },
                    onData = { navController.navigate("data") { launchSingleTop = true } },
                    onWeekly = { navController.navigate("weekly") { launchSingleTop = true } },
                    onAbout = { navController.navigate("about") { launchSingleTop = true } },
                    onDisplay = { navController.navigate("display") { launchSingleTop = true } },
                    onLanguage = { navController.navigate("language") { launchSingleTop = true } },
                    language = prefs.getString("language", "system")?.let { if (it == "en") "zh" else it } ?: "system",
                    themeMode = prefs.getString("theme_mode", "system") ?: "system",
                    onThemeMode = { mode ->
                        prefs.edit().putString("theme_mode", mode).apply()
                        (context as? Activity)?.recreate()
                    },
                    hideRecent = prefs.getBoolean("hide_recent_tasks", false),
                    onHideRecent = { hide ->
                        prefs.edit().putBoolean("hide_recent_tasks", hide).apply()
                        (context as? Activity)?.recreate()
                    },
                    hasNewVersion = updateState.available != null,
                )
            }
            composable("privacy_risk_scan") {
                PrivacyRiskScanScreen(repo = repo, monitor = AppGraph.monitor, onBack = { navController.popBackStack() })
            }
            composable("notification_stats") {
                NotificationStatsScreen(repo = repo, onBack = { navController.popBackStack() })
            }
            composable("reminders") {
                ReminderSettingsScreen(onBack = { navController.popBackStack() })
            }
            composable("display") {
                DisplayScreen(
                    themeMode = prefs.getString("theme_mode", "system") ?: "system",
                    onThemeMode = { mode ->
                        prefs.edit().putString("theme_mode", mode).apply()
                        (context as? Activity)?.recreate()
                    },
                    onBack = { navController.popBackStack() },
                )
            }
            composable("language") {
                LanguageScreen(
                    language = prefs.getString("language", "system")?.let { if (it == "en") "zh" else it } ?: "system",
                    onLanguage = { lang ->
                        if (lang != "en") {
                            prefs.edit().putString("language", lang).apply()
                            (context as? Activity)?.recreate()
                        }
                    },
                    onBack = { navController.popBackStack() },
                )
            }
            composable("advanced") {
                val manager = AppGraph.monitor
                if (manager != null) {
                    AdvancedSetupScreen(monitor = manager, onBack = { navController.popBackStack() })
                }
            }
            composable("pairing") {
                val manager = AppGraph.monitor
                if (manager != null) {
                    PairingScreen(monitor = manager, onBack = { navController.popBackStack() })
                }
            }
            composable("permissions") {
                PermissionsScreen(repo = repo, onBack = { navController.popBackStack() })
            }
            composable("privacy") {
                PrivacyScreen(
                    monitor = AppGraph.monitor,
                    repo = repo,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("exclusions") {
                ExclusionsScreen(
                    repo = repo,
                    monitor = AppGraph.monitor ?: return@composable,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("capture") {
                CaptureScreen(
                    monitor = AppGraph.monitor ?: return@composable,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("notifications") {
                NotificationsScreen(
                    monitor = AppGraph.monitor ?: return@composable,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("data") {
                DataScreen(
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    monitor = AppGraph.monitor,
                    onOpenStorage = { navController.navigate("own_storage") { launchSingleTop = true } },
                    onOpenTimeline = { navController.navigate("install_timeline") { launchSingleTop = true } },
                    onOpenReport = { navController.navigate("daily_report") { launchSingleTop = true } },
                )
            }
            composable("storage") {
                AppStorageScreen(
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    onOpenDetail = { pkg -> navController.navigate("storage/detail/${Uri.encode(pkg)}") { launchSingleTop = true } },
                )
            }
            composable(
                "storage/detail/{pkg}",
                arguments = listOf(navArgument("pkg") { type = NavType.StringType })
            ) { entry ->
                val pkg = entry.arguments?.getString("pkg") ?: ""
                AppStorageDetailScreen(
                    pkg = pkg, repo = repo, onBack = { navController.popBackStack() },
                    onOpenAppDetail = { target ->
                        navController.navigate("detail/${Uri.encode(target)}") { launchSingleTop = true }
                    },
                )
            }
            composable("own_storage") {
                OwnStorageScreen(repo = repo, onBack = { navController.popBackStack() })
            }
            composable("install_timeline") {
                InstallTimelineScreen(repo = repo, onBack = { navController.popBackStack() })
            }
            composable("daily_report") {
                DailyReportScreen(repo = repo, onBack = { navController.popBackStack() })
            }
            composable("weekly") {
                WeeklyReportScreen(
                    repo = repo,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(
                "detail/{pkg}",
                arguments = listOf(navArgument("pkg") { type = NavType.StringType })
            ) { entry ->
                val pkg = entry.arguments?.getString("pkg") ?: ""
                AppDetailScreen(
                    pkg = pkg,
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    onOpenProfile = { appPkg -> navController.navigate("app_profile/$appPkg") { launchSingleTop = true } },
                    onOpenBatteryApp = { appPkg -> navController.navigate("battery/app/$appPkg") { launchSingleTop = true } },
                    onOpenPrivacy = { navController.navigate("privacy") { launchSingleTop = true } },
                    onOpenData = { navController.navigate("data") { launchSingleTop = true } },
                    onOpenPerms = { navController.navigate("permissions/$pkg") { launchSingleTop = true } },
                    onOpenExport = { navController.navigate("export/$pkg") { launchSingleTop = true } },
                    onOpenBackup = { navController.navigate("backup/$pkg") { launchSingleTop = true } },
                    onOpenAdvanced = { navController.navigate("advanced") { launchSingleTop = true } },
                    onOpenEvent = { type, appPkg, opKey, ts ->
                        navController.navigate("event/$type/$appPkg/${Uri.encode(opKey)}/$ts") { launchSingleTop = true }
                    },
                    monitor = AppGraph.monitor,
                    refreshKey = dataTick,
                )
            }
            composable(
                "app_profile/{pkg}",
                arguments = listOf(navArgument("pkg") { type = NavType.StringType })
            ) { entry ->
                val pkg = entry.arguments?.getString("pkg") ?: ""
                AppProfileScreen(
                    pkg = pkg,
                    repo = repo,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(
                "permissions/{pkg}",
                arguments = listOf(navArgument("pkg") { type = NavType.StringType })
            ) { entry ->
                val pkg = entry.arguments?.getString("pkg") ?: ""
                PermManageScreen(
                    pkg = pkg,
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    monitor = AppGraph.monitor,
                    refreshKey = dataTick,
                )
            }
            composable(
                "export/{pkg}",
                arguments = listOf(navArgument("pkg") { type = NavType.StringType })
            ) { entry ->
                val pkg = entry.arguments?.getString("pkg") ?: ""
                ExportScreen(
                    pkg = pkg,
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    refreshKey = dataTick,
                )
            }
            composable(
                "backup/{pkg}",
                arguments = listOf(navArgument("pkg") { type = NavType.StringType })
            ) { entry ->
                val pkg = entry.arguments?.getString("pkg") ?: ""
                BackupAppScreen(
                    pkg = pkg,
                    repo = repo,
                    onBack = { navController.popBackStack() },
                    refreshKey = dataTick,
                    monitor = AppGraph.monitor,
                )
            }
            composable("rules") {
                RulesScreen(onBack = { navController.popBackStack() })
            }
            composable("system_history") {
                SystemHistoryScreen(
                    monitor = AppGraph.monitor ?: return@composable,
                    repo = repo,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("about") {
                AboutScreen(
                    onBack = { navController.popBackStack() },
                    onOpenFeatures = { navController.navigate("about/features") { launchSingleTop = true } },
                    onOpenChangelog = { navController.navigate("about/changelog") { launchSingleTop = true } },
                    updateState = updateState,
                    onCheckUpdate = { UpdateManager.manualCheck(context) },
                    onAutoCheckChange = { enabled -> UpdateManager.setAutoCheck(context, enabled) },
                    onOpenProject = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/xiaodong541881/UsageGuard"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }.onFailure {
                            Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onOpenSupport = { navController.navigate("about/support") { launchSingleTop = true } },
                    onOpenContact = { navController.navigate("about/contact") { launchSingleTop = true } },
                    onOpenLicense = { navController.navigate("about/license") { launchSingleTop = true } },
                    onOpenThirdParty = { navController.navigate("about/third_party") { launchSingleTop = true } },
                )
            }
            composable("about/support") {
                SupportAuthorScreen(onBack = { navController.popBackStack() })
            }
            composable("about/contact") {
                ContactAuthorScreen(onBack = { navController.popBackStack() })
            }
            composable("about/features") {
                FeaturesScreen(onBack = { navController.popBackStack() })
            }
            composable("about/license") {
                LicenseScreen(onBack = { navController.popBackStack() })
            }
            composable("about/third_party") {
                ThirdPartyLicensesScreen(
                    onBack = { navController.popBackStack() },
                    onOpenLicense = { id ->
                        navController.navigate("about/third_party/${Uri.encode(id)}") { launchSingleTop = true }
                    },
                )
            }
            composable(
                "about/third_party/{id}",
                arguments = listOf(navArgument("id") { type = NavType.StringType })
            ) { entry ->
                val id = entry.arguments?.getString("id") ?: ""
                ThirdPartyLicenseDetailScreen(
                    id = id,
                    onBack = { navController.popBackStack() },
                )
            }
            composable("about/changelog") {
                ChangelogListScreen(
                    onBack = { navController.popBackStack() },
                    onOpenVersion = { version ->
                        navController.navigate("about/changelog/${Uri.encode(version)}") { launchSingleTop = true }
                    },
                )
            }
            composable(
                "about/changelog/{version}",
                arguments = listOf(navArgument("version") { type = NavType.StringType })
            ) { entry ->
                val version = entry.arguments?.getString("version") ?: ""
                ChangelogDetailScreen(
                    version = version,
                    onBack = { navController.popBackStack() },
                )
            }
        }
        }
        if (updateState.showDialog) {
            val available = updateState.available
            if (available != null) {
                UpdateDialog(
                    update = available,
                    download = updateState.download,
                    onSnooze = { UpdateManager.snooze(context) },
                    onDownload = { UpdateManager.downloadAndInstall(context) },
                    onCancelDownload = { UpdateManager.cancelDownload(context) },
                    onInstall = { UpdateManager.launchInstaller(context) },
                )
            }
        }
    }
}
private data class MainTab(val route: String, val label: String, val icon: ImageVector)
