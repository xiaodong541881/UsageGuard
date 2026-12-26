package com.usageguard.ui.screens

import com.usageguard.ui.common.AppSwitch
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.saveable.rememberSaveable
import com.usageguard.ui.common.rememberPersistentScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.ui.common.InsetDivider
import com.usageguard.ui.theme.Card
import com.usageguard.ui.theme.Field
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub

/** 提醒与目标：全部默认关闭；开启后使用推荐值且可修改；每项独立子页。 */
@Composable
fun ReminderSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE) }
    var sub by rememberSaveable { mutableStateOf<String?>(null) }
    // 系统返回键/返回手势先回到提醒与目标列表，再返回才退出本页
    BackHandler(enabled = sub != null) { sub = null }
    var tick by remember { mutableStateOf(0) }
    val items = listOf(
        Triple("screen_goal", "每日屏幕时间目标", "默认 2 小时"),
        Triple("night", "夜间使用提醒", "默认 23:00–7:00"),
        Triple("unused", "久未使用应用", "默认 30 天"),
        Triple("rest", "连续使用休息提醒", "默认 45 分钟"),
        Triple("new_app", "新装应用安全提示", "点击通知进入应用详情"),
        Triple("abnormal", "异常行为提醒", "阈值可修改"),
        Triple("storage", "存储空间提醒", "阈值可修改"),
        Triple("traffic", "流量使用提醒", "阈值可修改"),
        Triple("battery", "电量提醒", "阈值可修改"),
    )
    if (sub == null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("ReminderSettingsScreen.list.1")).padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
                Text("提醒与目标", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
            }
            Text("所有提醒默认关闭，开启后可修改推荐值；现有应用使用限额保留不变。", fontSize = 11.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
            Spacer(Modifier.height(6.dp))
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
                Column {
                    items.forEachIndexed { idx, (key, title, desc) ->
                        val on = prefs.getBoolean("reminder_$key", false)
                        Row(
                            Modifier.fillMaxWidth().clickable { sub = key }.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextMain)
                                Text("${if (on) "已开启" else "已关闭"} · $desc", fontSize = 11.sp, color = if (on) Primary else TextFaint)
                            }
                            Icon(Icons.Filled.KeyboardArrowRight, null, tint = TextFaint)
                        }
                        if (idx != items.lastIndex) InsetDivider()
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    } else {
        val key = sub!!
        val title = items.first { it.first == key }.second
        var enabled by remember(key, tick) { mutableStateOf(prefs.getBoolean("reminder_$key", false)) }
        var value by remember(key, tick) { mutableStateOf(prefs.getInt("reminder_${key}_value", defaultReminderValue(key))) }
        Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("ReminderSettingsScreen.sub.$key")).padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { sub = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                            Text(if (enabled) "已开启" else "已关闭（默认）", fontSize = 12.sp, color = TextSub)
                        }
                        AppSwitch(checked = enabled, onCheckedChange = {
                            enabled = it
                            prefs.edit().putBoolean("reminder_$key", it).apply()
                        })
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("当前推荐值：${reminderValueLabel(key, value)}", fontSize = 13.sp, color = TextMain)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            value = (value - reminderStep(key)).coerceAtLeast(reminderMin(key))
                            prefs.edit().putInt("reminder_${key}_value", value).apply()
                        }) { Text("减少") }
                        OutlinedButton(onClick = {
                            value = (value + reminderStep(key)).coerceAtMost(reminderMax(key))
                            prefs.edit().putInt("reminder_${key}_value", value).apply()
                        }) { Text("增加") }
                        Box(
                            Modifier.weight(1f).height(40.dp).background(Field, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center,
                        ) { Text(reminderValueLabel(key, value), fontSize = 12.sp, color = TextMain) }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("阈值保存在本地设置中；通知提醒在监控运行且授予通知权限后生效。", fontSize = 11.sp, color = TextFaint, lineHeight = 16.sp)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
private fun defaultReminderValue(key: String): Int = when (key) {
    "screen_goal" -> 120
    "night" -> 23
    "unused" -> 30
    "rest" -> 45
    "abnormal" -> 5
    "storage" -> 90
    "traffic" -> 1024
    "battery" -> 20
    else -> 1
}
private fun reminderStep(key: String): Int = when (key) {
    "screen_goal" -> 15
    "unused" -> 5
    "rest" -> 5
    "storage" -> 5
    "traffic" -> 512
    "battery" -> 5
    "abnormal" -> 1
    else -> 1
}
private fun reminderMin(key: String): Int = when (key) {
    "screen_goal" -> 15
    "unused" -> 5
    "rest" -> 10
    "storage" -> 10
    "traffic" -> 128
    "battery" -> 5
    "night" -> 0
    else -> 1
}
private fun reminderMax(key: String): Int = when (key) {
    "screen_goal" -> 720
    "night" -> 23
    "unused" -> 365
    "rest" -> 180
    "storage" -> 99
    "traffic" -> 102400
    "battery" -> 50
    else -> 100
}
private fun reminderValueLabel(key: String, v: Int): String = when (key) {
    "screen_goal" -> "${v / 60} 小时 ${v % 60} 分"
    "night" -> "${"%02d".format(v)}:00 – 7:00"
    "unused" -> "$v 天"
    "rest" -> "$v 分钟"
    "storage" -> "$v%"
    "traffic" -> if (v >= 1024) "${v / 1024} GB" else "$v MB"
    "battery" -> "$v%"
    "abnormal" -> "$v 次"
    else -> "$v"
}
