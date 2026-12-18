package dev.sr.lumo.data

import android.content.Context
import android.net.Uri
import dev.sr.lumo.audio.InstantAudioPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Exports and imports a single `.zip` backup containing `teachers.json`,
 * `thumbnails/`, and `audio/` via Android Storage Access Framework URIs.
 */
class BackupManager(
    context: Context,
    private val teacherRepository: TeacherRepository,
    private val audioPlayer: InstantAudioPlayer
) {

    private val appContext = context.applicationContext
    private val filesDir = appContext.filesDir

    suspend fun exportToZip(destUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val outputStream = appContext.contentResolver.openOutputStream(destUri)
                ?: error("Unable to open destination URI for export")
            var fileCount = 0
            ZipOutputStream(BufferedOutputStream(outputStream)).use { zipOut ->
                val teachersJson = File(filesDir, "teachers.json")
                if (teachersJson.exists() && teachersJson.isFile) {
                    writeFileEntry(zipOut, "teachers.json", teachersJson)
                    fileCount++
                }

                fileCount += writeDirectoryEntries(zipOut, File(filesDir, "thumbnails"), "thumbnails")
                fileCount += writeDirectoryEntries(zipOut, File(filesDir, "audio"), "audio")
            }
            fileCount
        }
    }

    suspend fun importFromZip(sourceUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val inputStream = appContext.contentResolver.openInputStream(sourceUri)
                ?: error("Unable to open source URI for import")
            val canonicalRoot = filesDir.canonicalPath
            var extractedCount = 0

            ZipInputStream(BufferedInputStream(inputStream)).use { zipIn ->
                var entry: ZipEntry? = zipIn.nextEntry
                while (entry != null) {
                    val name = entry.name
                    val isAllowed = name == "teachers.json" ||
                        name.startsWith("thumbnails/") ||
                        name.startsWith("audio/")

                    if (isAllowed && !entry.isDirectory) {
                        val outFile = File(filesDir, name)
                        if (outFile.canonicalPath.startsWith(canonicalRoot)) {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fileOut ->
                                zipIn.copyTo(fileOut)
                            }
                            extractedCount++
                        }
                    }
                    zipIn.closeEntry()
                    entry = zipIn.nextEntry
                }
            }

            teacherRepository.loadAll()
            audioPlayer.reloadAllAudio()
            extractedCount
        }
    }

    private fun writeDirectoryEntries(
        zipOut: ZipOutputStream,
        dir: File,
        prefix: String
    ): Int {
        if (!dir.exists() || !dir.isDirectory) return 0
        var count = 0
        val files = dir.listFiles() ?: return 0
        for (file in files) {
            if (file.isFile) {
                writeFileEntry(zipOut, "$prefix/${file.name}", file)
                count++
            }
        }
        return count
    }

    private fun writeFileEntry(zipOut: ZipOutputStream, entryName: String, file: File) {
        zipOut.putNextEntry(ZipEntry(entryName))
        FileInputStream(file).use { input ->
            input.copyTo(zipOut)
        }
        zipOut.closeEntry()
    }
}
