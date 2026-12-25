package com.usageguard.ui.common

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import com.usageguard.R
import com.usageguard.ui.theme.Primary

/** 权限行为类别图标：统一使用主题蓝色单色矢量图标，覆盖全部 21 个类别。 */
@Composable
fun CategoryIcon(
    cat: String,
    modifier: Modifier = Modifier,
    tint: Color = Primary,
) {
    when (cat) {
        "定位" -> Icon(Icons.Filled.LocationOn, null, modifier = modifier, tint = tint)
        "摄像头" -> Icon(painterResource(R.drawable.ic_cat_camera), null, modifier = modifier, tint = tint)
        "麦克风" -> Icon(painterResource(R.drawable.ic_cat_mic), null, modifier = modifier, tint = tint)
        "通讯录" -> Icon(Icons.Filled.Person, null, modifier = modifier, tint = tint)
        "短信" -> Icon(Icons.Filled.Email, null, modifier = modifier, tint = tint)
        "通话记录" -> Icon(Icons.Filled.Call, null, modifier = modifier, tint = tint)
        "电话" -> Icon(Icons.Filled.Phone, null, modifier = modifier, tint = tint)
        "日历" -> Icon(Icons.Filled.DateRange, null, modifier = modifier, tint = tint)
        "剪贴板" -> Icon(painterResource(R.drawable.ic_cat_clipboard), null, modifier = modifier, tint = tint)
        "账户" -> Icon(Icons.Filled.AccountCircle, null, modifier = modifier, tint = tint)
        "照片与视频" -> Icon(painterResource(R.drawable.ic_cat_media), null, modifier = modifier, tint = tint)
        "音频" -> Icon(painterResource(R.drawable.ic_cat_audio), null, modifier = modifier, tint = tint)
        "文件与存储" -> Icon(painterResource(R.drawable.ic_cat_folder), null, modifier = modifier, tint = tint)
        "设备标识" -> Icon(Icons.Filled.Info, null, modifier = modifier, tint = tint)
        "附近设备" -> Icon(Icons.Filled.Share, null, modifier = modifier, tint = tint)
        "身体与运动" -> Icon(Icons.Filled.Favorite, null, modifier = modifier, tint = tint)
        "使用情况" -> Icon(painterResource(R.drawable.ic_cat_usage), null, modifier = modifier, tint = tint)
        "通知与无障碍" -> Icon(Icons.Filled.Notifications, null, modifier = modifier, tint = tint)
        "悬浮窗与安装" -> Icon(painterResource(R.drawable.ic_cat_overlay), null, modifier = modifier, tint = tint)
        "VPN" -> Icon(Icons.Filled.Lock, null, modifier = modifier, tint = tint)
        "本地网络" -> Icon(Icons.Filled.Share, null, modifier = modifier, tint = tint)
        "后台与唤醒" -> Icon(Icons.Filled.Lock, null, modifier = modifier, tint = tint)
        "系统扩展" -> Icon(Icons.Filled.Settings, null, modifier = modifier, tint = tint)
        else -> Icon(Icons.Filled.MoreVert, null, modifier = modifier, tint = tint)
    }
}