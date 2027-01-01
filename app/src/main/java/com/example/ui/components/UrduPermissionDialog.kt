package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.theme.StudioNeon
import com.example.ui.theme.StudioOnPrimary
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary

enum class PermissionRationaleKind(
    val titleUrdu: String,
    val messageUrdu: String,
    val subtitleEn: String,
    val icon: ImageVector
) {
    MICROPHONE(
        titleUrdu = "مائیکروفون کی اجازت",
        messageUrdu = "آواز ریکارڈ کرنے اور وائس اوور یا وائس میسج بنانے کے لیے مائیکروفون کی اجازت درکار ہے۔",
        subtitleEn = "Needed only for voice input & editor voice-over.",
        icon = Icons.Rounded.Mic
    ),
    CAMERA(
        titleUrdu = "کیمرے کی اجازت",
        messageUrdu = "براہِ راست تصویر یا ویڈیو لینے کے لیے کیمرے کی اجازت درکار ہے۔",
        subtitleEn = "Needed only when capturing a photo or clip directly.",
        icon = Icons.Rounded.PhotoCamera
    ),
    NOTIFICATIONS(
        titleUrdu = "نوٹیفکیشن کی اجازت",
        messageUrdu = "ویڈیو ایکسپورٹ مکمل ہونے کی اطلاع دکھانے کے لیے نوٹیفکیشن کی اجازت درکار ہے۔",
        subtitleEn = "Needed to notify you when MP4 export finishes.",
        icon = Icons.Rounded.Notifications
    )
}

@Composable
fun UrduPermissionDialog(
    kind: PermissionRationaleKind,
    onAllow: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioPanel,
        shape = RoundedCornerShape(20.dp),
        title = {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = kind.icon,
                        contentDescription = null,
                        tint = StudioNeon,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = kind.titleUrdu,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = StudioTextPrimary
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Text(
                        text = kind.messageUrdu,
                        style = MaterialTheme.typography.bodyMedium,
                        color = StudioTextPrimary
                    )
                }
                Text(
                    text = kind.subtitleEn,
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onAllow,
                colors = ButtonDefaults.buttonColors(
                    containerColor = StudioNeon,
                    contentColor = StudioOnPrimary
                )
            ) {
                Text("اجازت دیں (Allow)", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("ابھی نہیں", color = StudioTextSecondary)
            }
        }
    )
}
