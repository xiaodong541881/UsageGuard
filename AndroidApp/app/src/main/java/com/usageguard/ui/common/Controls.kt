package com.usageguard.ui.common

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.usageguard.ui.theme.ControlField
import com.usageguard.ui.theme.ControlOffTrack
import com.usageguard.ui.theme.ControlStroke
import com.usageguard.ui.theme.Field
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextPlaceholder

/**
 * 全局统一开关（v2.5.1 清晰轻量方案）：
 * 关闭态轨道 #CBD3DF + 1dp #AEB9C8 描边与白色滑块；开启态主蓝。
 */
@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val offTrack = ControlOffTrack
    val stroke = ControlStroke
    val disabledAlpha = 0.45f
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier.border(
            width = 1.dp,
            color = if (checked) Primary else (if (enabled) stroke else stroke.copy(alpha = disabledAlpha)),
            shape = RoundedCornerShape(percent = 50),
        ),
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = Primary,
            checkedBorderColor = Primary,
            uncheckedThumbColor = Color.White,
            uncheckedTrackColor = if (enabled) offTrack else offTrack.copy(alpha = disabledAlpha),
            uncheckedBorderColor = if (enabled) stroke else stroke.copy(alpha = disabledAlpha),
            disabledCheckedThumbColor = Color.White.copy(alpha = 0.75f),
            disabledCheckedTrackColor = Primary.copy(alpha = 0.45f),
            disabledCheckedBorderColor = Primary.copy(alpha = 0.45f),
            disabledUncheckedThumbColor = Color.White.copy(alpha = 0.75f),
            disabledUncheckedTrackColor = offTrack.copy(alpha = disabledAlpha),
            disabledUncheckedBorderColor = stroke.copy(alpha = disabledAlpha),
        ),
    )
}
/** 全局统一的普通输入框配色（与 SearchField 同源，焦点主蓝、默认清晰描边）。 */
@Composable
fun appTextFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Primary,
    unfocusedBorderColor = ControlStroke,
    disabledBorderColor = ControlStroke.copy(alpha = 0.5f),
    errorBorderColor = Color(0xFFE5484D),
    focusedContainerColor = ControlField,
    unfocusedContainerColor = ControlField,
    disabledContainerColor = Field,
    cursorColor = Primary,
    focusedTextColor = TextMain,
    unfocusedTextColor = TextMain,
    disabledTextColor = TextFaint,
    focusedPlaceholderColor = TextPlaceholder,
    unfocusedPlaceholderColor = TextPlaceholder,
    focusedLabelColor = Primary,
    unfocusedLabelColor = TextFaint,
    focusedSupportingTextColor = TextFaint,
    unfocusedSupportingTextColor = TextFaint,
)
