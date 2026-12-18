package dev.sr.lumo.admin

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import dev.sr.lumo.data.EnrollmentDraft
import dev.sr.lumo.data.TeacherProfile
import kotlinx.coroutines.launch
import java.util.Locale

private val SheetSurface = Color(0xFF0E1420)
private val SheetBorder = Color(0x405CE1E6)
private val AccentCyan = Color(0xFF5CE1E6)
private val DarkBg = Color(0xFF060910)
private val HonorificSuffixRegex = Regex("""\s+(Sir|Ma'am)$""", RegexOption.IGNORE_CASE)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTeacherSheet(
    editingTeacher: TeacherProfile?,
    isSaving: Boolean,
    onTestVoice: (String) -> Unit,
    onProcessPhotos: suspend (List<Uri>) -> EnrollmentDraft,
    onSnapLiveFrame: suspend () -> EnrollmentDraft?,
    onSave: (
        displayName: String,
        spokenName: String,
        newEmbeddings: List<List<Float>>,
        thumbnailBitmap: Bitmap?,
        honorific: String
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()

    var displayName by remember(editingTeacher) {
        mutableStateOf(editingTeacher?.displayName.orEmpty())
    }
    var spokenName by remember(editingTeacher) {
        mutableStateOf(editingTeacher?.spokenName.orEmpty())
    }
    var selectedHonorific by remember(editingTeacher) {
        mutableStateOf(inferInitialHonorific(editingTeacher))
    }
    var spokenNameTouched by remember(editingTeacher) {
        mutableStateOf(
            editingTeacher != null && editingTeacher.spokenName != editingTeacher.displayName
        )
    }
    var draft by remember(editingTeacher) { mutableStateOf<EnrollmentDraft?>(null) }
    var isProcessingPhotos by remember(editingTeacher) { mutableStateOf(false) }
    var statusMessage by remember(editingTeacher) { mutableStateOf<String?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(5)
    ) { uris ->
        if (uris.isNotEmpty()) {
            coroutineScope.launch {
                isProcessingPhotos = true
                statusMessage = null
                val result = onProcessPhotos(uris)
                draft = result
                statusMessage = buildStatusMessage(result)
                isProcessingPhotos = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isSaving) onDismiss() },
        sheetState = sheetState,
        containerColor = SheetSurface,
        contentColor = Color(0xFFE2E8F0)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = if (editingTeacher == null) "Add Teacher" else "Edit Teacher",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = AccentCyan
            )

            OutlinedTextField(
                value = displayName,
                onValueChange = { updated ->
                    displayName = updated
                    if (!spokenNameTouched) {
                        spokenName = updated
                    }
                },
                label = { Text("Display Name") },
                singleLine = true,
                colors = textFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Honorific",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF94A3B8)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val chips = listOf(
                        "Sir" to "Sir",
                        "Ma'am" to "Ma'am",
                        "" to "None"
                    )
                    chips.forEach { (value, label) ->
                        val isSelected = selectedHonorific.equals(value, ignoreCase = true)
                        OutlinedButton(
                            onClick = {
                                selectedHonorific = value
                                displayName = applyHonorific(displayName, value)
                                val baseSpoken = spokenName.ifBlank { displayName }
                                spokenName = applyHonorific(baseSpoken, value)
                            },
                            enabled = !isSaving,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isSelected) AccentCyan else SheetBorder
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (isSelected) Color(0x285CE1E6) else Color.Transparent,
                                contentColor = if (isSelected) AccentCyan else Color(0xFFCBD5E1)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = spokenName,
                    onValueChange = { updated ->
                        spokenName = updated
                        spokenNameTouched = true
                    },
                    label = { Text("Spoken Name (TTS)") },
                    singleLine = true,
                    colors = textFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = { onTestVoice(spokenName.ifBlank { displayName }) },
                    enabled = (spokenName.isNotBlank() || displayName.isNotBlank()) && !isSaving,
                    border = BorderStroke(1.dp, SheetBorder),
                    modifier = Modifier.height(52.dp)
                ) {
                    Text("Test Voice", color = AccentCyan, fontSize = 12.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    enabled = !isProcessingPhotos && !isSaving,
                    border = BorderStroke(1.dp, SheetBorder),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Pick Photos (1–5)", color = Color(0xFFE2E8F0), fontSize = 13.sp)
                }

                OutlinedButton(
                    onClick = {
                        coroutineScope.launch {
                            isProcessingPhotos = true
                            statusMessage = null
                            val result = onSnapLiveFrame()
                            if (result != null) {
                                draft = result
                                statusMessage = buildStatusMessage(result)
                            } else {
                                statusMessage = "Live camera frame unavailable."
                            }
                            isProcessingPhotos = false
                        }
                    },
                    enabled = !isProcessingPhotos && !isSaving,
                    border = BorderStroke(1.dp, SheetBorder),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Snap Live Frame", color = AccentCyan, fontSize = 13.sp)
                }
            }

            if (isProcessingPhotos) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = AccentCyan
                    )
                    Text("Analyzing face embeddings...", fontSize = 13.sp, color = Color(0xFF94A3B8))
                }
            }

            draft?.let { currentDraft ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    currentDraft.thumbnailBitmap?.let { thumb ->
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, AccentCyan, RoundedCornerShape(10.dp))
                        ) {
                            Image(
                                bitmap = thumb.asImageBitmap(),
                                contentDescription = "Processed face preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${currentDraft.embeddings.size} embeddings prepared",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (currentDraft.embeddings.isNotEmpty()) Color(0xFF4ADE80) else Color(0xFFFF6B6B)
                        )
                        statusMessage?.let { msg ->
                            Text(msg, fontSize = 12.sp, color = Color(0xFF94A3B8))
                        }
                    }
                }

                if (currentDraft.hasWrongPersonWarning) {
                    Surface(
                        color = Color(0x33F59E0B),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color(0xFFF59E0B))
                    ) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "Warning: Selected photos appear to be different people (min similarity %.2f < 0.30). Re-pick photos or verify before saving.",
                                currentDraft.minSimilarityToFirst ?: 0f
                            ),
                            color = Color(0xFFFDE68A),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            } ?: statusMessage?.let { msg ->
                Text(msg, fontSize = 12.sp, color = Color(0xFFFBBF24))
            }

            if (editingTeacher != null && draft == null) {
                Text(
                    text = "Existing profile has ${editingTeacher.embeddings.size} stored vectors. Pick new photos or snap a live frame to add more.",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8)
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            val canSave = displayName.isNotBlank() &&
                (editingTeacher != null || (draft?.embeddings?.isNotEmpty() == true)) &&
                !isProcessingPhotos &&
                !isSaving

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onDismiss,
                    enabled = !isSaving
                ) {
                    Text("Cancel", color = Color(0xFF94A3B8))
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        onSave(
                            displayName.trim(),
                            spokenName.trim().ifEmpty { displayName.trim() },
                            draft?.embeddings.orEmpty(),
                            draft?.thumbnailBitmap,
                            selectedHonorific
                        )
                    },
                    enabled = canSave,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentCyan,
                        contentColor = DarkBg
                    )
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = DarkBg
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Baking Voice...")
                    } else {
                        Text("Save", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

private fun inferInitialHonorific(teacher: TeacherProfile?): String {
    if (teacher == null) return ""
    if (teacher.honorific.equals("Sir", ignoreCase = true)) return "Sir"
    if (teacher.honorific.equals("Ma'am", ignoreCase = true)) return "Ma'am"
    val trimmed = teacher.displayName.trim()
    return when {
        trimmed.endsWith(" Sir", ignoreCase = true) -> "Sir"
        trimmed.endsWith(" Ma'am", ignoreCase = true) -> "Ma'am"
        else -> ""
    }
}

private fun applyHonorific(name: String, newHonorific: String): String {
    val base = name.trim().replace(HonorificSuffixRegex, "").trim()
    if (base.isEmpty()) return ""
    return if (newHonorific.isEmpty()) base else "$base $newHonorific"
}

@Composable
private fun textFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AccentCyan,
    unfocusedBorderColor = SheetBorder,
    focusedLabelColor = AccentCyan,
    unfocusedLabelColor = Color(0xFF94A3B8),
    focusedTextColor = Color(0xFFE2E8F0),
    unfocusedTextColor = Color(0xFFE2E8F0),
    cursorColor = AccentCyan
)

private fun buildStatusMessage(draft: EnrollmentDraft): String {
    return buildString {
        append("${draft.acceptedPhotoCount} accepted")
        if (draft.rejectedPhotoCount > 0) {
            append(", ${draft.rejectedPhotoCount} rejected (no face or < 80px)")
        }
    }
}
