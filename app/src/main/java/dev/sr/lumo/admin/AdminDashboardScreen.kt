package dev.sr.lumo.admin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.sr.lumo.data.AppSettings
import dev.sr.lumo.data.BulkImportReport
import dev.sr.lumo.data.EnrollmentDraft
import dev.sr.lumo.data.SettingsStore
import dev.sr.lumo.data.TeacherProfile
import dev.sr.lumo.ui.BulkImportProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

private val AdminBg = Color(0xFF060910)
private val AdminCard = Color(0xFF0E1420)
private val AdminBorder = Color(0x405CE1E6)
private val AccentCyan = Color(0xFF5CE1E6)

@Composable
fun AdminDashboardScreen(
    settings: AppSettings,
    teachers: List<TeacherProfile>,
    isBusy: Boolean,
    statusMessage: String?,
    cameraStatusMessage: String?,
    voiceCacheProgress: Pair<Int, Int> = 0 to 0,
    bulkImportProgress: BulkImportProgress? = null,
    bulkImportReport: BulkImportReport? = null,
    onDismissStatus: () -> Unit,
    onDismissBulkImportReport: () -> Unit = {},
    onTeacherCooldownChange: (Int) -> Unit,
    onGuestCooldownChange: (Int) -> Unit,
    onMatchThresholdChange: (Float) -> Unit,
    onMinFaceWidthRatioChange: (Float) -> Unit,
    onShowDebugHudChange: (Boolean) -> Unit,
    onCameraSourceChange: (String) -> Unit,
    onMirrorCameraChange: (Boolean) -> Unit,
    onExportZip: (Uri) -> Unit,
    onImportZip: (Uri) -> Unit,
    onBulkImportZip: (Uri) -> Unit = {},
    onTestVoice: (String) -> Unit,
    onProcessPhotos: suspend (List<Uri>) -> EnrollmentDraft,
    onSnapLiveFrame: suspend () -> EnrollmentDraft?,
    onSaveTeacher: (
        existingTeacher: TeacherProfile?,
        displayName: String,
        spokenName: String,
        newEmbeddings: List<List<Float>>,
        thumbnailBitmap: Bitmap?,
        honorific: String,
        onSaved: () -> Unit
    ) -> Unit,
    onBoostTeacher: (TeacherProfile) -> Unit,
    onDeleteTeacher: (TeacherProfile) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showSheet by remember { mutableStateOf(false) }
    var editingTeacher by remember { mutableStateOf<TeacherProfile?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    val thumbnailCache = remember { LruCache<String, ImageBitmap>(60) }

    val filteredTeachers = remember(teachers, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            teachers
        } else {
            teachers.filter {
                it.displayName.contains(q, ignoreCase = true) ||
                    it.department.contains(q, ignoreCase = true)
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) onExportZip(uri)
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportZip(uri)
    }

    val bulkImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onBulkImportZip(uri)
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = AdminBg,
        contentColor = Color(0xFFE2E8F0)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Lumo Admin",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = AccentCyan
                        )
                        val (bakedCount, totalVoiceCount) = voiceCacheProgress
                        if (totalVoiceCount > 0 && bakedCount < totalVoiceCount) {
                            Surface(
                                color = Color(0x225CE1E6),
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, AdminBorder)
                            ) {
                                Text(
                                    text = "Voice cache: $bakedCount / $totalVoiceCount ready",
                                    fontSize = 11.sp,
                                    color = AccentCyan,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Button(
                        onClick = onClose,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentCyan,
                            contentColor = AdminBg
                        )
                    ) {
                        Text("Done", fontWeight = FontWeight.SemiBold)
                    }
                }

                if (isBusy) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = AccentCyan,
                        trackColor = Color(0x225CE1E6)
                    )
                }

                statusMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        color = Color(0x335CE1E6),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AdminBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = msg,
                                fontSize = 13.sp,
                                color = Color(0xFFE2E8F0),
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onDismissStatus) {
                                Text("OK", color = AccentCyan)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    item(key = "settings_card") {
                        SettingsCard(
                            settings = settings,
                            isBusy = isBusy,
                            cameraStatusMessage = cameraStatusMessage,
                            onTeacherCooldownChange = onTeacherCooldownChange,
                            onGuestCooldownChange = onGuestCooldownChange,
                            onMatchThresholdChange = onMatchThresholdChange,
                            onMinFaceWidthRatioChange = onMinFaceWidthRatioChange,
                            onShowDebugHudChange = onShowDebugHudChange,
                            onCameraSourceChange = onCameraSourceChange,
                            onMirrorCameraChange = onMirrorCameraChange,
                            onExportClick = { exportLauncher.launch("lumo_backup.zip") },
                            onImportClick = {
                                importLauncher.launch(
                                    arrayOf("application/zip", "application/octet-stream", "*/*")
                                )
                            },
                            onBulkImportClick = {
                                bulkImportLauncher.launch(
                                    arrayOf("application/zip", "application/octet-stream", "*/*")
                                )
                            }
                        )
                    }

                    item(key = "faculty_header") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (searchQuery.isBlank()) {
                                        "Faculty (${teachers.size})"
                                    } else {
                                        "Faculty (${filteredTeachers.size} / ${teachers.size})"
                                    },
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFE2E8F0)
                                )
                                Button(
                                    onClick = {
                                        editingTeacher = null
                                        showSheet = true
                                    },
                                    enabled = !isBusy,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AccentCyan,
                                        contentColor = AdminBg
                                    )
                                ) {
                                    Text("+ Add Teacher", fontWeight = FontWeight.SemiBold)
                                }
                            }

                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = {
                                    Text(
                                        text = "Search by name or department...",
                                        color = Color(0xFF64748B),
                                        fontSize = 13.sp
                                    )
                                },
                                singleLine = true,
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        TextButton(onClick = { searchQuery = "" }) {
                                            Text("Clear", color = AccentCyan, fontSize = 12.sp)
                                        }
                                    }
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AccentCyan,
                                    unfocusedBorderColor = AdminBorder,
                                    focusedTextColor = Color(0xFFE2E8F0),
                                    unfocusedTextColor = Color(0xFFE2E8F0),
                                    cursorColor = AccentCyan
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    if (filteredTeachers.isEmpty()) {
                        item(key = "empty_faculty") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = AdminCard,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, AdminBorder)
                            ) {
                                Text(
                                    text = if (teachers.isEmpty()) {
                                        "No faculty enrolled yet. Use \"Bulk Import Faculty ZIP\" or \"+ Add Teacher\"."
                                    } else {
                                        "No faculty matching \"$searchQuery\"."
                                    },
                                    color = Color(0xFF94A3B8),
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    } else {
                        items(filteredTeachers, key = { it.id }) { teacher ->
                            TeacherRowCard(
                                teacher = teacher,
                                thumbnailCache = thumbnailCache,
                                isBusy = isBusy,
                                onEdit = {
                                    editingTeacher = teacher
                                    showSheet = true
                                },
                                onBoost = { onBoostTeacher(teacher) },
                                onDelete = { onDeleteTeacher(teacher) }
                            )
                        }
                    }
                }
            }
        }
    }

    bulkImportProgress?.let { progress ->
        AlertDialog(
            onDismissRequest = {},
            containerColor = AdminCard,
            titleContentColor = AccentCyan,
            textContentColor = Color(0xFFE2E8F0),
            title = {
                Text(
                    text = if (progress.total > 0) {
                        "Importing ${progress.processed} / ${progress.total}..."
                    } else {
                        "Preparing Bulk Import..."
                    },
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (progress.total > 0) {
                        LinearProgressIndicator(
                            progress = {
                                (progress.processed.toFloat() / progress.total.toFloat()).coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            color = AccentCyan,
                            trackColor = Color(0x225CE1E6)
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = AccentCyan,
                            trackColor = Color(0x225CE1E6)
                        )
                    }
                    Text(
                        text = "Imported: ${progress.imported}  ·  Skipped: ${progress.skipped}",
                        fontSize = 13.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
            },
            confirmButton = {}
        )
    }

    bulkImportReport?.let { report ->
        AlertDialog(
            onDismissRequest = onDismissBulkImportReport,
            containerColor = AdminCard,
            titleContentColor = AccentCyan,
            textContentColor = Color(0xFFE2E8F0),
            title = {
                Text(
                    text = "Bulk Import Summary",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Imported: ${report.importedCount} / ${report.totalCount}   ·   Skipped: ${report.skippedCount}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFE2E8F0)
                    )
                    if (report.skippedItems.isNotEmpty()) {
                        Text(
                            text = "Skipped entries:",
                            fontSize = 12.sp,
                            color = Color(0xFFFBBF24)
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            report.skippedItems.forEach { item ->
                                Text(
                                    text = "• ${item.rawName}: ${item.reason}",
                                    fontSize = 12.sp,
                                    color = Color(0xFFCBD5E1)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = onDismissBulkImportReport,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentCyan,
                        contentColor = AdminBg
                    )
                ) {
                    Text("OK", fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (showSheet) {
        AddTeacherSheet(
            editingTeacher = editingTeacher,
            isSaving = isBusy,
            onTestVoice = onTestVoice,
            onProcessPhotos = onProcessPhotos,
            onSnapLiveFrame = onSnapLiveFrame,
            onSave = { displayName, spokenName, newEmbeddings, thumbnailBitmap, honorific ->
                onSaveTeacher(
                    editingTeacher,
                    displayName,
                    spokenName,
                    newEmbeddings,
                    thumbnailBitmap,
                    honorific
                ) {
                    showSheet = false
                    editingTeacher = null
                }
            },
            onDismiss = {
                showSheet = false
                editingTeacher = null
            }
        )
    }
}

@Composable
private fun SettingsCard(
    settings: AppSettings,
    isBusy: Boolean,
    cameraStatusMessage: String?,
    onTeacherCooldownChange: (Int) -> Unit,
    onGuestCooldownChange: (Int) -> Unit,
    onMatchThresholdChange: (Float) -> Unit,
    onMinFaceWidthRatioChange: (Float) -> Unit,
    onShowDebugHudChange: (Boolean) -> Unit,
    onCameraSourceChange: (String) -> Unit,
    onMirrorCameraChange: (Boolean) -> Unit,
    onExportClick: () -> Unit,
    onImportClick: () -> Unit,
    onBulkImportClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = AdminCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, AdminBorder)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Settings & Backup",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = AccentCyan
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Debug Mode (Live Preview & Telemetry)",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFE2E8F0)
                    )
                    Text(
                        text = "Show live aligned camera preview, FPS/ms timings, and match scores",
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
                Switch(
                    checked = settings.showDebugHud,
                    onCheckedChange = onShowDebugHudChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AdminBg,
                        checkedTrackColor = AccentCyan
                    )
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Camera Source",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFFE2E8F0)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val options = listOf(
                        SettingsStore.CAMERA_SOURCE_FRONT to "Front",
                        SettingsStore.CAMERA_SOURCE_BACK to "Back",
                        SettingsStore.CAMERA_SOURCE_EXTERNAL to "External USB"
                    )
                    options.forEach { (value, label) ->
                        val selected = settings.cameraSource == value
                        OutlinedButton(
                            onClick = { onCameraSourceChange(value) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (selected) AccentCyan else AdminBorder
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) Color(0x285CE1E6) else Color.Transparent,
                                contentColor = if (selected) AccentCyan else Color(0xFFCBD5E1)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1
                            )
                        }
                    }
                }
                cameraStatusMessage?.let { msg ->
                    Text(
                        text = msg,
                        fontSize = 11.sp,
                        color = Color(0xFFFBBF24)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Mirror Camera",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFE2E8F0)
                    )
                    Text(
                        text = "Flip feed horizontally (recommended for Front)",
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
                Switch(
                    checked = settings.mirrorCamera,
                    onCheckedChange = onMirrorCameraChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AdminBg,
                        checkedTrackColor = AccentCyan
                    )
                )
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Teacher Cooldown", fontSize = 13.sp, color = Color(0xFFE2E8F0))
                    Text("${settings.teacherCooldownSec}s", fontSize = 13.sp, color = AccentCyan)
                }
                Slider(
                    value = settings.teacherCooldownSec.toFloat(),
                    onValueChange = { onTeacherCooldownChange(it.roundToInt()) },
                    valueRange = 2f..60f,
                    colors = SliderDefaults.colors(
                        thumbColor = AccentCyan,
                        activeTrackColor = AccentCyan
                    )
                )
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Guest Cooldown", fontSize = 13.sp, color = Color(0xFFE2E8F0))
                    Text("${settings.guestCooldownSec}s", fontSize = 13.sp, color = AccentCyan)
                }
                Slider(
                    value = settings.guestCooldownSec.toFloat(),
                    onValueChange = { onGuestCooldownChange(it.roundToInt()) },
                    valueRange = 2f..30f,
                    colors = SliderDefaults.colors(
                        thumbColor = AccentCyan,
                        activeTrackColor = AccentCyan
                    )
                )
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Match Strictness", fontSize = 13.sp, color = Color(0xFFE2E8F0))
                    Text(
                        String.format(Locale.US, "%.2f", settings.matchThreshold),
                        fontSize = 13.sp,
                        color = AccentCyan
                    )
                }
                Text(
                    text = "Lower = easier match, Higher = stricter",
                    fontSize = 11.sp,
                    color = Color(0xFF94A3B8)
                )
                Slider(
                    value = settings.matchThreshold,
                    onValueChange = onMatchThresholdChange,
                    valueRange = 0.35f..0.75f,
                    colors = SliderDefaults.colors(
                        thumbColor = AccentCyan,
                        activeTrackColor = AccentCyan
                    )
                )
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Min Face Size / Distance", fontSize = 13.sp, color = Color(0xFFE2E8F0))
                    Text(
                        String.format(Locale.US, "%.2f", settings.minFaceWidthRatio),
                        fontSize = 13.sp,
                        color = AccentCyan
                    )
                }
                Text(
                    text = "Lower = farther away, Higher = closer",
                    fontSize = 11.sp,
                    color = Color(0xFF94A3B8)
                )
                Slider(
                    value = settings.minFaceWidthRatio,
                    onValueChange = onMinFaceWidthRatioChange,
                    valueRange = 0.08f..0.28f,
                    colors = SliderDefaults.colors(
                        thumbColor = AccentCyan,
                        activeTrackColor = AccentCyan
                    )
                )
            }

            Button(
                onClick = onBulkImportClick,
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentCyan,
                    contentColor = AdminBg
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Bulk Import Faculty ZIP", fontWeight = FontWeight.SemiBold)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onExportClick,
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, AdminBorder),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Export ZIP", color = AccentCyan)
                }
                OutlinedButton(
                    onClick = onImportClick,
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, AdminBorder),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Import ZIP", color = Color(0xFFE2E8F0))
                }
            }
        }
    }
}

@Composable
private fun TeacherRowCard(
    teacher: TeacherProfile,
    thumbnailCache: LruCache<String, ImageBitmap>,
    isBusy: Boolean,
    onEdit: () -> Unit,
    onBoost: () -> Unit,
    onDelete: () -> Unit
) {
    val path = teacher.thumbnailPath
    var thumbBitmap by remember(path) {
        mutableStateOf(if (path.isNotBlank()) thumbnailCache.get(path) else null)
    }

    LaunchedEffect(path, teacher.embeddings.size) {
        if (path.isBlank()) {
            thumbBitmap = null
            return@LaunchedEffect
        }
        val cached = thumbnailCache.get(path)
        if (cached != null) {
            thumbBitmap = cached
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            val file = File(path)
            if (file.isFile) {
                BitmapFactory.decodeFile(path)?.asImageBitmap()
            } else {
                null
            }
        }
        if (decoded != null) {
            thumbnailCache.put(path, decoded)
        }
        thumbBitmap = decoded
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = AdminCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, AdminBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF172033))
                    .border(1.dp, AdminBorder, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                val bitmap = thumbBitmap
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = teacher.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = teacher.displayName.take(1).uppercase(),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentCyan
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = teacher.displayName,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFE2E8F0),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (teacher.department.isNotBlank()) {
                    Text(
                        text = teacher.department,
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "Voice: ${teacher.spokenName} · ${teacher.embeddings.size} vectors",
                    fontSize = 11.sp,
                    color = AccentCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = onEdit,
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    border = BorderStroke(1.dp, AdminBorder),
                    modifier = Modifier.height(34.dp)
                ) {
                    Text("Edit", fontSize = 11.sp, color = Color(0xFFE2E8F0))
                }
                OutlinedButton(
                    onClick = onBoost,
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    border = BorderStroke(1.dp, AdminBorder),
                    modifier = Modifier.height(34.dp)
                ) {
                    Text("Boost", fontSize = 11.sp, color = AccentCyan)
                }
                OutlinedButton(
                    onClick = onDelete,
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    border = BorderStroke(1.dp, Color(0x66FF6B6B)),
                    modifier = Modifier.height(34.dp)
                ) {
                    Text("Delete", fontSize = 11.sp, color = Color(0xFFFF6B6B))
                }
            }
        }
    }
}
