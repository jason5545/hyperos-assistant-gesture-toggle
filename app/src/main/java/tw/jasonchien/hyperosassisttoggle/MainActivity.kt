package tw.jasonchien.hyperosassisttoggle

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private val prefs: SharedPreferences by lazy {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
    }
    private var refreshContent: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            var snapshot by remember { mutableStateOf(readSnapshot()) }
            var actionMessage by remember { mutableStateOf<String?>(null) }
            var manualCommands by remember { mutableStateOf<String?>(null) }

            fun reload(message: String? = null) {
                snapshot = readSnapshot()
                actionMessage = message
            }

            DisposableEffect(Unit) {
                refreshContent = { reload() }
                onDispose {
                    refreshContent = null
                }
            }

            fun apply(result: ActionResult) {
                snapshot = readSnapshot()
                actionMessage = result.message
                manualCommands = result.manualCommands
            }

            HyperOSAssistToggleTheme {
                MainScreen(
                    snapshot = snapshot,
                    actionMessage = actionMessage,
                    manualCommands = manualCommands,
                    onRefresh = { reload("狀態已更新。") },
                    onTurnOff = { apply(turnOffGesture()) },
                    onRestore = { apply(restoreGesture()) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshContent?.invoke()
    }

    private fun readSnapshot(): SecureSettingsSnapshot {
        val assistant = readSecureString(KEY_ASSISTANT)
        val savedAssistant = captureOriginalAssistantIfNeeded(assistant)

        return SecureSettingsSnapshot(
            permissionGranted = hasWriteSecureSettings(),
            userId = currentUserId(),
            assistant = assistant,
            voiceInteractionService = readSecureString(KEY_VOICE_INTERACTION_SERVICE),
            assistTouchGestureEnabled = readSecureString(KEY_ASSIST_TOUCH_GESTURE_ENABLED),
            savedAssistant = savedAssistant,
        )
    }

    private fun captureOriginalAssistantIfNeeded(currentAssistant: String?): String? {
        val saved = prefs.getString(PREF_SAVED_ASSISTANT, null)
        if (!saved.isNullOrBlank()) return saved
        if (currentAssistant.isNullOrBlank()) return null

        prefs.edit().putString(PREF_SAVED_ASSISTANT, currentAssistant).apply()
        return currentAssistant
    }

    private fun turnOffGesture(): ActionResult {
        if (!hasWriteSecureSettings()) {
            return ActionResult(
                message = "缺少 WRITE_SECURE_SETTINGS，先用 ADB 授權一次。",
                manualCommands = grantCommand(),
            )
        }

        val before = readSnapshot()
        if (!before.assistant.isNullOrBlank() && before.savedAssistant.isNullOrBlank()) {
            prefs.edit().putString(PREF_SAVED_ASSISTANT, before.assistant).apply()
        }

        return try {
            Settings.Secure.putInt(
                contentResolver,
                KEY_ASSIST_TOUCH_GESTURE_ENABLED,
                0,
            )
            Settings.Secure.putString(
                contentResolver,
                KEY_ASSISTANT,
                null,
            )
            val after = readSnapshotAfterWrite()

            if (after.isGestureOff()) {
                ActionResult("已關閉角落手勢。voice_interaction_service 沒有被修改。")
            } else {
                ActionResult(
                    message = "寫入後讀回值不是預期，請用 ADB 補一次。assistant=${after.assistant.displayValue()}，assist_touch_gesture_enabled=${after.assistTouchGestureEnabled.displayValue()}",
                    manualCommands = offCommands(after.userId),
                )
            }
        } catch (error: Throwable) {
            ActionResult(
                message = "直接寫入失敗：${error.readableMessage()}",
                manualCommands = offCommands(currentUserId()),
            )
        }
    }

    private fun restoreGesture(): ActionResult {
        if (!hasWriteSecureSettings()) {
            return ActionResult(
                message = "缺少 WRITE_SECURE_SETTINGS，先用 ADB 授權一次。",
                manualCommands = grantCommand(),
            )
        }

        val component = prefs.getString(PREF_SAVED_ASSISTANT, null)
            ?.takeUnless { it.isBlank() }
            ?: FALLBACK_ASSISTANT_COMPONENT

        return try {
            Settings.Secure.putString(
                contentResolver,
                KEY_ASSISTANT,
                component,
            )
            Settings.Secure.putString(
                contentResolver,
                KEY_ASSIST_TOUCH_GESTURE_ENABLED,
                null,
            )
            val after = readSnapshotAfterWrite()

            if (after.assistant == component && after.assistTouchGestureEnabled == null) {
                ActionResult("已還原 Assistant。assist_touch_gesture_enabled 已刪除。")
            } else {
                ActionResult(
                    message = "還原寫入後讀回值不是預期，請用 ADB 補一次。assistant=${after.assistant.displayValue()}，assist_touch_gesture_enabled=${after.assistTouchGestureEnabled.displayValue()}",
                    manualCommands = restoreCommands(after.userId, component),
                )
            }
        } catch (error: Throwable) {
            ActionResult(
                message = "直接還原失敗：${error.readableMessage()}",
                manualCommands = restoreCommands(currentUserId(), component),
            )
        }
    }

    private fun readSecureString(key: String): String? {
        return try {
            Settings.Secure.getString(contentResolver, key).normalizeSettingValue()
                ?: querySecureString(key)
        } catch (_: Throwable) {
            querySecureString(key)
        }
    }

    private fun querySecureString(key: String): String? {
        return try {
            querySecureUri(
                Settings.Secure.CONTENT_URI.buildUpon().appendPath(key).build(),
                null,
                null,
            ) ?: querySecureUri(
                Settings.Secure.CONTENT_URI,
                "${Settings.NameValueTable.NAME}=?",
                arrayOf(key),
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun querySecureUri(
        uri: android.net.Uri,
        selection: String?,
        selectionArgs: Array<String>?,
    ): String? {
        return try {
            contentResolver.query(
                uri,
                arrayOf(Settings.NameValueTable.VALUE),
                selection,
                selectionArgs,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0).normalizeSettingValue()
                } else {
                    null
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readSnapshotAfterWrite(): SecureSettingsSnapshot {
        Thread.sleep(120)
        return readSnapshot()
    }

    private fun hasWriteSecureSettings(): Boolean {
        return checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
    }

    private fun currentUserId(): Int {
        return Process.myUid() / ANDROID_UIDS_PER_USER
    }

    private fun grantCommand(): String {
        return "adb shell pm grant $APP_ID android.permission.WRITE_SECURE_SETTINGS"
    }

    private fun offCommands(userId: Int): String {
        return """
            adb shell settings put --user $userId secure assist_touch_gesture_enabled 0
            adb shell settings delete --user $userId secure assistant
        """.trimIndent()
    }

    private fun restoreCommands(userId: Int, component: String): String {
        return """
            adb shell settings put --user $userId secure assistant $component
            adb shell settings delete --user $userId secure assist_touch_gesture_enabled
        """.trimIndent()
    }

    companion object {
        private const val APP_ID = "tw.jasonchien.hyperosassisttoggle"
        private const val PREFS_NAME = "secure_settings_state"
        private const val PREF_SAVED_ASSISTANT = "saved_assistant_component"
        private const val ANDROID_UIDS_PER_USER = 100000

        private const val KEY_ASSISTANT = "assistant"
        private const val KEY_VOICE_INTERACTION_SERVICE = "voice_interaction_service"
        private const val KEY_ASSIST_TOUCH_GESTURE_ENABLED = "assist_touch_gesture_enabled"

        private const val FALLBACK_ASSISTANT_COMPONENT =
            "com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService"
    }
}

private data class ActionResult(
    val message: String,
    val manualCommands: String? = null,
)

private data class SecureSettingsSnapshot(
    val permissionGranted: Boolean,
    val userId: Int,
    val assistant: String?,
    val voiceInteractionService: String?,
    val assistTouchGestureEnabled: String?,
    val savedAssistant: String?,
) {
    val gestureEstimate: GestureEstimate
        get() = when {
            isGestureOff() -> GestureEstimate.Off
            !assistant.isNullOrBlank() -> GestureEstimate.On
            else -> GestureEstimate.Unknown
        }

    val hotwordEstimate: String
        get() = if (voiceInteractionService?.contains("googlequicksearchbox") == true) {
            "Google voice service 保留，關閉後仍要實機測 OK Google"
        } else {
            "請實機確認"
        }
}

private fun SecureSettingsSnapshot.isGestureOff(): Boolean {
    return assistant.isNullOrBlank() && (assistTouchGestureEnabled == "0" || assistTouchGestureEnabled == null)
}

private enum class GestureEstimate(val label: String, val color: Color) {
    Off("已關閉", Color(0xFF2F6F5E)),
    On("開啟", Color(0xFFD94C3D)),
    Unknown("不確定", Color(0xFF7C6F43)),
}

@Composable
private fun HyperOSAssistToggleTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Color(0xFF2F6F5E),
            secondary = Color(0xFFD94C3D),
            background = Color(0xFFF7F7F2),
            surface = Color.White,
            onPrimary = Color.White,
            onSecondary = Color.White,
            onBackground = Color(0xFF202124),
            onSurface = Color(0xFF202124),
        ),
        typography = MaterialTheme.typography,
        content = content,
    )
}

@Composable
private fun MainScreen(
    snapshot: SecureSettingsSnapshot,
    actionMessage: String?,
    manualCommands: String?,
    onRefresh: () -> Unit,
    onTurnOff: () -> Unit,
    onRestore: () -> Unit,
) {
    val scrollState = rememberScrollState()
    val verificationCommands = remember(snapshot.userId) {
        """
            adb shell settings get --user ${snapshot.userId} secure assistant
            adb shell settings get --user ${snapshot.userId} secure voice_interaction_service
            adb shell settings get --user ${snapshot.userId} secure assist_touch_gesture_enabled
        """.trimIndent()
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Header(snapshot)

            GesturePanel(
                snapshot = snapshot,
            )

            ActionButtons(
                snapshot = snapshot,
                permissionGranted = snapshot.permissionGranted,
                onPrimaryAction = {
                    if (snapshot.gestureEstimate == GestureEstimate.Off) {
                        onRestore()
                    } else {
                        onTurnOff()
                    }
                },
                onRefresh = onRefresh,
            )

            actionMessage?.let {
                MessagePanel(it)
            }

            StatusPanel(snapshot)

            if (!snapshot.permissionGranted) {
                CommandBlock(
                    title = "一次性 ADB 授權",
                    commands = "adb shell pm grant tw.jasonchien.hyperosassisttoggle android.permission.WRITE_SECURE_SETTINGS",
                )
            }

            manualCommands?.let {
                CommandBlock(
                    title = "手動補救指令",
                    commands = it,
                )
            }

            CommandBlock(
                title = "驗證指令",
                commands = verificationCommands,
            )
        }
    }
}

@Composable
private fun Header(snapshot: SecureSettingsSnapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "HyperOS Assist Toggle",
            fontSize = 28.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF202124),
        )
        Text(
            text = "角落手勢：${snapshot.gestureEstimate.label}",
            fontSize = 16.sp,
            color = snapshot.gestureEstimate.color,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun GesturePanel(
    snapshot: SecureSettingsSnapshot,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Color(0xFFE2E0D7)),
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "角落 Assistant 手勢",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (snapshot.permissionGranted) {
                        "只改 assistant 與 assist_touch_gesture_enabled；關閉後請實機測 OK Google。"
                    } else {
                        "缺少授權，先貼下面的 ADB 指令。"
                    },
                    fontSize = 14.sp,
                    color = Color(0xFF5F6368),
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = snapshot.gestureEstimate.color.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, snapshot.gestureEstimate.color.copy(alpha = 0.35f)),
            ) {
                Text(
                    text = snapshot.gestureEstimate.label,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    color = snapshot.gestureEstimate.color,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun ActionButtons(
    snapshot: SecureSettingsSnapshot,
    permissionGranted: Boolean,
    onPrimaryAction: () -> Unit,
    onRefresh: () -> Unit,
) {
    val isOff = snapshot.gestureEstimate == GestureEstimate.Off
    val primaryText = if (isOff) "開啟角落手勢" else "關閉角落手勢"
    val primaryColor = if (isOff) Color(0xFFD94C3D) else Color(0xFF2F6F5E)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            enabled = permissionGranted,
            colors = ButtonDefaults.buttonColors(containerColor = primaryColor),
            onClick = onPrimaryAction,
        ) {
            Text(primaryText, fontSize = 16.sp)
        }

        OutlinedButton(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            onClick = onRefresh,
        ) {
            Text("重新整理", fontSize = 15.sp)
        }
    }
}

@Composable
private fun MessagePanel(message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFFFFF7E0),
        border = BorderStroke(1.dp, Color(0xFFE5C770)),
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(14.dp),
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = Color(0xFF4F3B00),
        )
    }
}

@Composable
private fun StatusPanel(snapshot: SecureSettingsSnapshot) {
    SectionSurface(title = "狀態") {
        StatusRow("WRITE_SECURE_SETTINGS", if (snapshot.permissionGranted) "granted" else "missing")
        StatusRow("Android user id", snapshot.userId.toString())
        StatusRow("secure assistant", snapshot.assistant.displayValue())
        StatusRow("secure voice_interaction_service", snapshot.voiceInteractionService.displayValue())
        if (snapshot.assistTouchGestureEnabled != null) {
            StatusRow("secure assist_touch_gesture_enabled", snapshot.assistTouchGestureEnabled)
        }
        StatusRow("已保存還原值", snapshot.savedAssistant.displayValue())
        StatusRow("手勢判斷", snapshot.gestureEstimate.label)
        StatusRow("OK Google", snapshot.hotwordEstimate)
    }
}

@Composable
private fun SectionSurface(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Color(0xFFE2E0D7)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = Color(0xFF5F6368),
        )
        SelectionContainer {
            Text(
                text = value,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                color = Color(0xFF202124),
                fontFamily = if (value.length > 24) FontFamily.Monospace else FontFamily.Default,
            )
        }
    }
    HorizontalDivider(color = Color(0xFFE2E0D7))
}

@Composable
private fun CommandBlock(title: String, commands: String) {
    val context = LocalContext.current

    SectionSurface(title = title) {
        SelectionContainer {
            Text(
                text = commands,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFF1F3F4), RoundedCornerShape(6.dp))
                    .padding(12.dp),
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = Color(0xFF202124),
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(title, commands))
            },
        ) {
            Text("複製")
        }
    }
}

private fun String?.displayValue(): String {
    return when {
        this == null -> "null"
        isBlank() -> "(empty)"
        else -> this
    }
}

private fun String?.normalizeSettingValue(): String? {
    val normalized = this?.trim() ?: return null
    return normalized.takeUnless {
        it.isEmpty() || it.equals("null", ignoreCase = true)
    }
}

private fun Throwable.readableMessage(): String {
    return message ?: javaClass.simpleName
}
