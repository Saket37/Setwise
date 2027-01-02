package dev.saketanand.setwise.data.files

import android.content.Context
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Whole files the user picked in the system's file dialogs (content:// links), off the main thread. */
class UserFiles(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher,
) {
    /** Replaces the file's contents. */
    suspend fun write(uri: String, text: String) = withContext(ioDispatcher) {
        // "wt": truncate, or a shorter backup saved over a longer one keeps the old one's end.
        val stream = context.contentResolver.openOutputStream(uri.toUri(), "wt") ?: throw FileNotFoundException("Couldn't open the file to write")
        stream.use { it.write(text.toByteArray()) }
    }

    /** Throws [IOException] if it's over [maxBytes] (a video picked by mistake), without reading on. */
    suspend fun read(uri: String, maxBytes: Int): String = withContext(ioDispatcher) {
        val stream = context.contentResolver.openInputStream(uri.toUri()) ?: throw FileNotFoundException("Couldn't open the file to read")
        stream.use { input ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                bytes.write(buffer, 0, read)
                if (bytes.size() > maxBytes) throw FileTooLargeException()
            }
            bytes.toByteArray().decodeToString()
        }
    }
}

class FileTooLargeException : IOException("File too large")
