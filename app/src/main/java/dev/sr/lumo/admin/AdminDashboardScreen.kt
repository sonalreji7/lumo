package dev.sr.lumo.admin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.sr.lumo.data.AppSettings
import dev.sr.lumo.data.EnrollmentDraft
import dev.sr.lumo.data.TeacherProfile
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
    onDismissStatus: () -> Unit,
    onTeacherCooldownChange: (Int) -> Unit,
    onGuestCooldownChange: (Int) -> Unit,
    onMatchThresholdChange: (Float) -> Unit,
    onMinFaceWidthRatioChange: (Float) -> Unit,
    onShowDebugHudChange: (Boolean) -> Unit,
    onExportZip: (Uri) -> Unit,
    onImportZip: (Uri) -> Unit,
    onTestVoice: (String) -> Unit,
    onProcessPhotos: suspend (List<Uri>) -> EnrollmentDraft,
    onSnapLiveFrame: suspend () -> EnrollmentDraft?,
    onSaveTeacher: (
        existingTeacher: TeacherProfile?,
        displayName: String,
        spokenName: String,
        newEmbeddings: List<List<Float>>,
        thumbnailBitmap: Bitmap?,
        onSaved: () -> Unit
    ) -> Unit,
    onBoostTeacher: (TeacherProfile) -> Unit,
    onDeleteTeacher: (TeacherProfile) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showSheet by remember { mutableStateOf(false) }
    var editingTeacher by remember { mutableStateOf<TeacherProfile?>(null) }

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

    Surface(
        modifier = modifier.fillMaxSize(),
        color = AdminBg,
        contentColor = Color(0xFFE2E8F0)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Lumo Admin",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = AccentCyan
                )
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
                item {
                    SettingsCard(
                        settings = settings,
                        isBusy = isBusy,
                        onTeacherCooldownChange = onTeacherCooldownChange,
                        onGuestCooldownChange = onGuestCooldownChange,
                        onMatchThresholdChange = onMatchThresholdChange,
                        onMinFaceWidthRatioChange = onMinFaceWidthRatioChange,
                        onShowDebugHudChange = onShowDebugHudChange,
                        onExportClick = { exportLauncher.launch("lumo_backup.zip") },
                        onImportClick = {
                            importLauncher.launch(
                                arrayOf("application/zip", "application/octet-stream", "*/*")
                            )
                        }
                    )
                }

                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Enrolled Teachers (${teachers.size})",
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
                }

                if (teachers.isEmpty()) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = AdminCard,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, AdminBorder)
                        ) {
                            Text(
                                text = "No teachers enrolled yet. Tap \"+ Add Teacher\" to enroll using gallery photos or a live camera snapshot.",
                                color = Color(0xFF94A3B8),
                                fontSize = 13.sp,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else {
                    items(teachers, key = { it.id }) { teacher ->
                        TeacherRowCard(
                            teacher = teacher,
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

    if (showSheet) {
        AddTeacherSheet(
            editingTeacher = editingTeacher,
            isSaving = isBusy,
            onTestVoice = onTestVoice,
            onProcessPhotos = onProcessPhotos,
            onSnapLiveFrame = onSnapLiveFrame,
            onSave = { displayName, spokenName, newEmbeddings, thumbnailBitmap ->
                onSaveTeacher(
                    editingTeacher,
                    displayName,
                    spokenName,
                    newEmbeddings,
                    thumbnailBitmap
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
    onTeacherCooldownChange: (Int) -> Unit,
    onGuestCooldownChange: (Int) -> Unit,
    onMatchThresholdChange: (Float) -> Unit,
    onMinFaceWidthRatioChange: (Float) -> Unit,
    onShowDebugHudChange: (Boolean) -> Unit,
    onExportClick: () -> Unit,
    onImportClick: () -> Unit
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
    isBusy: Boolean,
    onEdit: () -> Unit,
    onBoost: () -> Unit,
    onDelete: () -> Unit
) {
    val thumbBitmap = remember(teacher.thumbnailPath, teacher.embeddings.size) {
        val path = teacher.thumbnailPath
        if (path.isNotBlank() && File(path).exists()) {
            BitmapFactory.decodeFile(path)
        } else {
            null
        }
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
                if (thumbBitmap != null) {
                    Image(
                        bitmap = thumbBitmap.asImageBitmap(),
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
                    color = Color(0xFFE2E8F0)
                )
                Text(
                    text = "Voice: ${teacher.spokenName}",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8)
                )
                Text(
                    text = "${teacher.embeddings.size} vectors",
                    fontSize = 11.sp,
                    color = AccentCyan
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
