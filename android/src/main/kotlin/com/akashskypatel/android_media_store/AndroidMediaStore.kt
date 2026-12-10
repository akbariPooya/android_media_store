/*
 * Copyright (c) 2024 Akash Patel
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package com.akashskypatel.android_media_store

import android.app.Activity
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Build.VERSION_CODES.LOLLIPOP
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

@RequiresApi(LOLLIPOP)
class AndroidMediaStore(private val activity: Activity) {

    companion object {
        private const val TAG = "AndroidMediaStore"
        private const val CONTENT_URI_PREFIX = "content://"
        private const val DIR_RECORDINGS = "Recordings"
        private const val DIR_SCREENSHOTS = "Screenshots"
        private const val DIR_AUDIOBOOKS = "Audiobooks"

        private val DIRECTORY_COLLECTION_21: Map<String, Uri> by lazy {
            val baseDirs = mutableMapOf(
                Environment.DIRECTORY_MUSIC to MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                Environment.DIRECTORY_PODCASTS to MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                Environment.DIRECTORY_RINGTONES to MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                Environment.DIRECTORY_ALARMS to MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                Environment.DIRECTORY_NOTIFICATIONS to MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                Environment.DIRECTORY_PICTURES to MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                Environment.DIRECTORY_MOVIES to MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                Environment.DIRECTORY_DCIM to MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            )
            baseDirs
        }

        val DIRECTORY_COLLECTION: Map<String, Uri> by lazy {
            val baseDirs = DIRECTORY_COLLECTION_21.toMutableMap()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                baseDirs[Environment.DIRECTORY_DOCUMENTS] =
                    MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
                baseDirs[Environment.DIRECTORY_DOWNLOADS] =
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI
                baseDirs[DIR_AUDIOBOOKS] =
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                baseDirs[DIR_SCREENSHOTS] =
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                baseDirs[DIR_RECORDINGS] =
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            }
            baseDirs
        }

        private val MEDIA_DIRECTORIES: Map<String, String> by lazy {
            val baseDirs = mutableMapOf(
                Environment.DIRECTORY_MUSIC to "Music/",
                Environment.DIRECTORY_PODCASTS to "Podcasts/",
                Environment.DIRECTORY_RINGTONES to "Ringtones/",
                Environment.DIRECTORY_ALARMS to "Alarms/",
                Environment.DIRECTORY_NOTIFICATIONS to "Notifications/",
                Environment.DIRECTORY_PICTURES to "Pictures/",
                Environment.DIRECTORY_MOVIES to "Movies/",
                Environment.DIRECTORY_DOWNLOADS to "Download/",
                Environment.DIRECTORY_DCIM to "DCIM/",
                Environment.DIRECTORY_DOCUMENTS to "Documents/",
                DIR_SCREENSHOTS to "Pictures/Screenshots/"
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                baseDirs[DIR_AUDIOBOOKS] = "$DIR_AUDIOBOOKS/"
                baseDirs[DIR_SCREENSHOTS] = "$DIR_SCREENSHOTS/"
                baseDirs[DIR_RECORDINGS] = "$DIR_RECORDINGS/"
            }
            baseDirs
        }
    }

    private var nextRequestCode = 10000
    private val pendingWrites = mutableMapOf<Int, WriteOperation>()
    private val pendingDeletes = mutableMapOf<Int, DeleteOperation>()

    data class MediaDetails(
        val displayName: String,
        val mimeType: String,
        val relativePath: String
    )

    data class WriteOperation(
        val requestId: String,
        val destinationUri: Uri,
        val data: ByteArray? = null,
        val sourceUri: Uri? = null
    )

    data class DeleteOperation(
        val requestId: String,
        val uri: Uri
    )

    fun isInitialized(): Boolean {
        return true
    }

    fun pathToUri(context: Context, path: String, mimeType: String? = null): Uri? {
        val file = File(path)
        if (!file.exists()) {
            Log.e(TAG, "File does not exist: $path")
            return null
        }

        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val selection = "${MediaStore.MediaColumns.DATA} = ?"
        val selectionArgs = arrayOf(file.absolutePath)

        val uriList = mutableListOf<Uri>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            uriList.add(MediaStore.Downloads.EXTERNAL_CONTENT_URI)
        }
        uriList.add(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        uriList.add(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        uriList.add(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
        uriList.add(MediaStore.Files.getContentUri("external"))

        for (contentUri in uriList) {
            val cursor: Cursor? = context.contentResolver.query(
                contentUri,
                projection,
                selection,
                selectionArgs,
                null
            )
            cursor?.use {
                if (it.moveToFirst()) {
                    val idColumn = it.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val id = it.getLong(idColumn)
                    return ContentUris.withAppendedId(contentUri, id)
                }
            }
        }

        Log.e(TAG, "Failed to resolve path to URI: $path")
        return null
    }

    fun uriToPath(context: Context, uri: Uri): String? {
        val projection = arrayOf(MediaStore.MediaColumns.DATA)

        try {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                val docId = DocumentsContract.getDocumentId(uri)
                if (uri.authority == "com.android.providers.downloads.documents") {
                    val contentUri = ContentUris.withAppendedId(
                        Uri.parse("content://downloads/public_downloads"),
                        docId.toLong()
                    )
                    return getDataColumn(context, contentUri, null, null)
                } else if (uri.authority == "com.android.providers.media.documents") {
                    val split =
                        docId.split(":".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
                    val type = split[0]
                    val contentUri: Uri? = when (type) {
                        "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                        else -> null
                    }
                    val selection = "_id=?"
                    val selectionArgs = arrayOf(split[1])
                    return getDataColumn(context, contentUri, selection, selectionArgs)
                }
            } else if ("content".equals(uri.scheme, ignoreCase = true)) {
                return getDataColumn(context, uri, null, null)
            } else if ("file".equals(uri.scheme, ignoreCase = true)) {
                return uri.path
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to resolve URI to path: $uri", e)
        }

        return null
    }

    private fun getDataColumn(
        context: Context,
        uri: Uri?,
        selection: String?,
        selectionArgs: Array<String>?
    ): String? {
        var cursor: Cursor? = null
        val column = MediaStore.MediaColumns.DATA
        val projection = arrayOf(column)

        try {
            cursor = uri?.let {
                context.contentResolver.query(
                    it, projection, selection, selectionArgs, null
                )
            }
            if (cursor != null && cursor.moveToFirst()) {
                val index = cursor.getColumnIndexOrThrow(column)
                return cursor.getString(index)
            }
        } finally {
            cursor?.close()
        }
        return null
    }

    fun editMediaFile(
        context: Context,
        requestId: String,
        pathOrUri: String,
        data: ByteArray
    ): Any? {
        val uri = resolveUriFromString(context, pathOrUri) ?: return null

        return try {
            context.contentResolver.openOutputStream(uri, "wt")?.use { outputStream ->
                outputStream.write(data)
            }
            clearPending(context, uri)
            true
        } catch (securityException: SecurityException) {
            handleSecurityExceptionForWrite(
                context,
                securityException,
                requestId,
                uri,
                data = data
            )
            "PENDING_AUTH"
        } catch (e: IOException) {
            Log.e(TAG, "Error editing media file: ${e.message}", e)
            null
        }
    }

    fun getReadableMediaFilePath(context: Context, pathOrUri: String): String? {
        val uri = resolveUriFromString(context, pathOrUri) ?: return null
        var cursor: Cursor? = null
        try {
            val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
            cursor = context.contentResolver.query(uri, projection, null, null, null)
            val displayName = if (cursor != null && cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                cursor.getString(nameIndex)
            } else {
                "temp_file_${System.currentTimeMillis()}"
            }

            val tempFile = File(context.cacheDir, displayName)
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                FileOutputStream(tempFile).use { outputStream ->
                    inputStream.copyTo(outputStream)
                }
            }
            return tempFile.absolutePath
        } catch (e: Exception) {
            Log.e(TAG, "Failed to copy media file to cache: ${e.message}", e)
            return null
        } finally {
            cursor?.close()
        }
    }

    fun readMediaFile(
        context: Context,
        pathOrUri: String,
        maxLimitBytes: Int = 1024 * 1024
    ): ByteArray? {
        val uri = resolveUriFromString(context, pathOrUri) ?: return null
        val path = uriToPath(context, uri)
        val file = if (path != null) File(path) else null

        return if (file != null && file.exists()) {
            file.readBytes()
        } else {
            try {
                context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    inputStream.readBytes()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read media file using ContentResolver: ${e.message}", e)
                null
            }
        }
    }

    fun deleteMediaFile(context: Context, requestId: String, identifier: String): Any? {
        val uri = resolveUriFromString(context, identifier) ?: return null
        return try {
            val rowsDeleted = context.contentResolver.delete(uri, null, null)
            if (rowsDeleted > 0) {
                Log.i(TAG, "File deleted successfully: $uri")
                true
            } else {
                Log.e(TAG, "Failed to delete file: $uri")
                false
            }
        } catch (securityException: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val pendingIntent =
                    MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                pendingDeletes[nextRequestCode] = DeleteOperation(requestId, uri)
                activity.startIntentSenderForResult(
                    pendingIntent.intentSender,
                    nextRequestCode++,
                    null,
                    0,
                    0,
                    0
                )
                "PENDING_AUTH"
            } else {
                Log.e(TAG, "Failed to delete file due to SecurityException", securityException)
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error deleting file: ${e.message}", e)
            null
        }
    }

    fun createMediaFileAtRelative(
        context: Context,
        requestId: String,
        displayName: String,
        relativePath: String? = null,
        data: ByteArray,
        mimeType: String? = null
    ): Any? {
        val mime: String = mimeType ?: getMimeTypeFromBytes(data) ?: "*/*"
        var relative = relativePath?.let { validateRelativePath(it) }
            ?: getRelativeForMimeType(mime)

        val collectionForMime = getCollectionForMimeType(mime)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            collectionForMime == MediaStore.Downloads.EXTERNAL_CONTENT_URI &&
            !relative.startsWith("Download")
        ) {
            relative = "Download/$relative"
        }

        val destinationUri = findOrCreateMediaStoreEntry(
            context,
            null,
            MediaDetails(displayName, mime, relative)
        ) ?: run {
            Log.e(TAG, "Failed to create destination MediaStore entry.")
            return null
        }

        return try {
            context.contentResolver.openOutputStream(destinationUri, "wt")?.use { outputStream ->
                outputStream.write(data)
            }
            clearPending(context, destinationUri)
            destinationUri
        } catch (securityException: SecurityException) {
            handleSecurityExceptionForWrite(
                context,
                securityException,
                requestId,
                destinationUri,
                data = data
            )
            "PENDING_AUTH"
        } catch (e: IOException) {
            Log.e(TAG, "Error writing data to MediaStore entry: ${e.message}", e)
            null
        }
    }

    fun createMediaFile(
        context: Context,
        requestId: String,
        displayName: String,
        data: ByteArray,
        mimeType: String? = null
    ): Any? {
        val mime: String = mimeType ?: getMimeTypeFromBytes(data) ?: "*/*"
        val relativePath: String = getRelativeForMimeType(mime)

        return createMediaFileAtRelative(
            context,
            requestId,
            displayName,
            relativePath,
            data,
            mime
        )
    }

    fun copyMediaFileToRelative(
        context: Context,
        requestId: String,
        displayName: String,
        sourcePathOrUri: String,
        relativePath: String? = null,
        mimeType: String? = null
    ): Any? {
        return runCatching {
            val sourceUri = resolveUriFromString(context, sourcePathOrUri)
            val mime: String = mimeType
                ?: sourceUri?.let { context.contentResolver.getType(it) }
                ?: getMimeTypeFromFile(context, File(sourcePathOrUri))
                ?: "*/*"

            var relative = relativePath?.let { validateRelativePath(it) }
                ?: getRelativeForMimeType(mime)

            val collectionForMime = getCollectionForMimeType(mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                collectionForMime == MediaStore.Downloads.EXTERNAL_CONTENT_URI &&
                !relative.startsWith("Download")
            ) {
                relative = "Download/$relative"
            }

            if (sourceUri == null) {
                Log.e(TAG, "Source URI is null.")
                return@runCatching null
            }

            val destinationUri = findOrCreateMediaStoreEntry(
                context,
                null,
                MediaDetails(displayName, mime, relative)
            ) ?: run {
                Log.e(TAG, "Failed to create destination MediaStore entry.")
                return@runCatching null
            }

            try {
                val isCopied = context.contentResolver.openInputStream(sourceUri)?.use { input ->
                    context.contentResolver.openOutputStream(destinationUri, "wt")?.use { output ->
                        input.copyTo(output)
                        true
                    } ?: false
                } ?: false

                if (!isCopied) {
                    throw IOException("Could not copy streams to destination.")
                }

                clearPending(context, destinationUri)
                destinationUri
            } catch (securityException: SecurityException) {
                handleSecurityExceptionForWrite(
                    context,
                    securityException,
                    requestId,
                    destinationUri,
                    sourceUri = sourceUri
                )
                "PENDING_AUTH"
            }
        }.getOrElse { error ->
            Log.e(TAG, "Error copying media file: ${error.message}", error)
            null
        }
    }

    fun copyMediaFileToPathOrUri(
        context: Context,
        requestId: String,
        toPathOrUri: String,
        fromPathOrUri: String,
        mimeType: String? = null
    ): Any? {
        val sourceUri = resolveUriFromString(context, fromPathOrUri) ?: return null
        val destinationUri = findOrCreateMediaStoreEntry(context, toPathOrUri) ?: return null

        return try {
            val isCopied = context.contentResolver.openInputStream(sourceUri)?.use { input ->
                context.contentResolver.openOutputStream(destinationUri, "wt")?.use { output ->
                    input.copyTo(output)
                    true
                } ?: false
            } ?: false

            if (!isCopied) {
                throw IOException("Could not copy streams to destination.")
            }

            clearPending(context, destinationUri)
            destinationUri
        } catch (securityException: SecurityException) {
            handleSecurityExceptionForWrite(
                context,
                securityException,
                requestId,
                destinationUri,
                sourceUri = sourceUri
            )
            "PENDING_AUTH"
        } catch (e: IOException) {
            Log.e(TAG, "Error copying media file: ${e.message}", e)
            null
        }
    }

    fun isPendingWrite(requestCode: Int): Boolean = pendingWrites.containsKey(requestCode)
    fun isPendingDelete(requestCode: Int): Boolean = pendingDeletes.containsKey(requestCode)

    fun executePendingWriteOperation(requestCode: Int): Pair<String, Uri?>? {
        val operation = pendingWrites.remove(requestCode) ?: return null
        return try {
            val outputStream = contextResolver().openOutputStream(operation.destinationUri, "wt")
            val isSuccess = when {
                operation.data != null -> {
                    outputStream?.use { it.write(operation.data) }
                    true
                }

                operation.sourceUri != null -> {
                    contextResolver().openInputStream(operation.sourceUri)?.use { input ->
                        outputStream?.use { output ->
                            input.copyTo(output)
                        }
                    }
                    true
                }

                else -> false
            }

            if (isSuccess) {
                clearPending(activity, operation.destinationUri)
                Pair(operation.requestId, operation.destinationUri)
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error completing pending write operation: ${e.message}", e)
            null
        }
    }

    private fun contextResolver(): ContentResolver = activity.contentResolver

    fun cancelPendingWriteOperation(requestCode: Int) {
        pendingWrites.remove(requestCode)
        Log.i(TAG, "Cancelled pending write operation with request code $requestCode.")
    }

    fun executePendingDeleteOperation(requestCode: Int): Pair<String, Boolean>? {
        val operation = pendingDeletes.remove(requestCode) ?: return null
        return try {
            val rowsDeleted = activity.contentResolver.delete(operation.uri, null, null)
            Pair(operation.requestId, rowsDeleted > 0)
        } catch (e: Exception) {
            Log.e(TAG, "Error completing pending delete operation: ${e.message}", e)
            null
        }
    }

    fun cancelPendingDeleteOperation(requestCode: Int) {
        pendingDeletes.remove(requestCode)
        Log.i(TAG, "Cancelled pending delete operation with request code $requestCode.")
    }

    private fun clearPending(context: Context, uri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            context.contentResolver.update(uri, values, null, null)
        }
    }

    private fun getStorageCollection(context: Context, pathOrUri: String?): String? {
        if (pathOrUri == null) return null
        val cleanPath = pathOrUri.trim('/')
        val rootSegment = cleanPath.substringBefore('/')
        return DIRECTORY_COLLECTION[rootSegment]?.toString()
    }

    private fun resolveUriFromString(context: Context, pathOrUri: String): Uri? {
        return try {
            if (pathOrUri.startsWith(CONTENT_URI_PREFIX)) {
                Uri.parse(pathOrUri)
            } else {
                val file = File(pathOrUri)
                if (file.exists()) Uri.fromFile(file) else Uri.parse(pathOrUri)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to resolve URI from string: $pathOrUri", e)
            null
        }
    }

    private fun parseDocumentUri(uri: Uri): String? {
        val docId = DocumentsContract.getDocumentId(uri)
        val split = docId.split(":").toTypedArray()
        val type = split[0]
        return if ("primary".equals(type, ignoreCase = true)) {
            "${Environment.getExternalStorageDirectory()}/${split[1]}"
        } else {
            null
        }
    }

    private fun validateRelativePath(relativePath: String): String? {
        val clean = relativePath.trim('/')
        if (clean.isEmpty()) return null

        val rootSegment = clean.substringBefore('/')
        val remainingPath = clean.substringAfter('/', "")
        val matchedBaseDir = MEDIA_DIRECTORIES[rootSegment]

        return when {
            matchedBaseDir != null -> {
                if (remainingPath.isNotEmpty()) "$matchedBaseDir$remainingPath/" else matchedBaseDir
            }

            clean.startsWith("Download", ignoreCase = true) -> "$clean/"
            else -> "Download/$clean/"
        }
    }

    private fun doesEntryExist(context: Context, uri: Uri): Boolean {
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        var cursor: Cursor? = null
        return try {
            cursor = context.contentResolver.query(uri, projection, null, null, null)
            cursor != null && cursor.moveToFirst()
        } catch (e: Exception) {
            Log.e(TAG, "Error checking if entry exists: ${e.message}", e)
            false
        } finally {
            cursor?.close()
        }
    }

    private fun getDetailsFromPath(context: Context, path: String): MediaDetails? {
        val file = File(path)
        val displayName = getDisplayName(context, path) ?: file.name
        val mimeType = getMimeTypeFromFile(context, file) ?: "*/*"
        val relativePath = getRelativePath(context, path) ?: Environment.DIRECTORY_DOWNLOADS

        return MediaDetails(
            displayName = displayName,
            mimeType = mimeType,
            relativePath = relativePath
        )
    }

    private fun createNewMediaStoreEntry(context: Context, details: MediaDetails): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, details.displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, details.mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, details.relativePath)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            details.relativePath.startsWith("Download", ignoreCase = true)
        ) {
            MediaStore.Downloads.EXTERNAL_CONTENT_URI
        } else {
            getCollectionForMimeType(details.mimeType)
        }

        return try {
            context.contentResolver.insert(collection, values)
        } catch (e: Exception) {
            Log.e(TAG, "Error creating new MediaStore entry: ${e.message}", e)
            null
        }
    }

    fun findOrCreateMediaStoreEntry(
        context: Context,
        pathOrUri: String? = null,
        mediaDetails: MediaDetails? = null
    ): Uri? {
        if (pathOrUri == null && mediaDetails == null) {
            Log.e(TAG, "Both pathOrUri and mediaDetails cannot be null.")
            return null
        }

        pathOrUri?.let { path ->
            resolveUriFromString(context, path)?.let { uri ->
                if (doesEntryExist(context, uri)) {
                    return uri
                }
            }
        }

        val detailsToCreate = mediaDetails ?: pathOrUri?.let { getDetailsFromPath(context, it) }
        if (detailsToCreate == null) {
            Log.e(TAG, "Could not determine media details needed for creation.")
            return null
        }

        return createNewMediaStoreEntry(context, detailsToCreate)
    }

    private fun handleSecurityExceptionForWrite(
        context: Context,
        e: SecurityException,
        requestId: String,
        destinationUri: Uri,
        data: ByteArray? = null,
        sourceUri: Uri? = null
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val pendingIntent = MediaStore.createWriteRequest(
                context.contentResolver,
                listOf(destinationUri)
            )
            val requestCode = nextRequestCode++
            pendingWrites[requestCode] = WriteOperation(
                requestId = requestId,
                destinationUri = destinationUri,
                data = data,
                sourceUri = sourceUri
            )
            try {
                activity.startIntentSenderForResult(
                    pendingIntent.intentSender,
                    requestCode,
                    null,
                    0,
                    0,
                    0
                )
            } catch (intentException: IntentSender.SendIntentException) {
                Log.e(TAG, "Failed to start intent sender for write request", intentException)
            }
        } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q &&
            e is android.app.RecoverableSecurityException
        ) {
            val intentSender = e.userAction.actionIntent.intentSender
            val requestCode = nextRequestCode++
            pendingWrites[requestCode] = WriteOperation(
                requestId = requestId,
                destinationUri = destinationUri,
                data = data,
                sourceUri = sourceUri
            )
            try {
                activity.startIntentSenderForResult(
                    intentSender,
                    requestCode,
                    null,
                    0,
                    0,
                    0
                )
            } catch (intentException: IntentSender.SendIntentException) {
                Log.e(TAG, "Failed to start intent sender for write request", intentException)
            }
        } else {
            Log.e(TAG, "SecurityException not recoverable or SDK version not supported", e)
            throw e
        }
    }

    private fun createDeleteRequest(context: Context, requestId: String, uri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val pendingIntent = MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
            val requestCode = nextRequestCode++
            pendingDeletes[requestCode] = DeleteOperation(requestId, uri)
            activity.startIntentSenderForResult(
                pendingIntent.intentSender,
                requestCode,
                null,
                0,
                0,
                0
            )
        }
    }

    private fun getMimeTypeFromFile(context: Context, file: File): String? {
        val extension = file.extension.lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "*/*"
    }

    private fun getMimeTypeFromBytes(data: ByteArray): String? {
        return try {
            val tempFile = File.createTempFile("temp", null).apply {
                writeBytes(data)
            }
            val mimeType = MimeTypeMap.getFileExtensionFromUrl(tempFile.toURI().toString())
            tempFile.delete()
            mimeType ?: "*/*"
        } catch (e: Exception) {
            Log.e(TAG, "Failed to determine MIME type from bytes: ${e.message}", e)
            "*/*"
        }
    }

    private fun getCollectionForMimeType(mimeType: String?): Uri {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return MediaStore.Files.getContentUri("external")
        }

        return when {
            mimeType == null -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
            mimeType.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            mimeType.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            mimeType.startsWith("audio/") -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
        }
    }

    private fun getRelativeForMimeType(mimeType: String): String {
        return when {
            mimeType.startsWith("image/") -> Environment.DIRECTORY_PICTURES
            mimeType.startsWith("video/") -> Environment.DIRECTORY_MOVIES
            mimeType.startsWith("audio/") -> Environment.DIRECTORY_MUSIC
            mimeType.startsWith("text/") || mimeType == "application/pdf" -> Environment.DIRECTORY_DOCUMENTS
            else -> Environment.DIRECTORY_DOWNLOADS
        }
    }

    private fun getRelativePath(context: Context, pathOrUri: String): String? {
        val file = File(pathOrUri)
        val parent = file.parentFile
        val root = Environment.getExternalStorageDirectory().path

        return if (parent != null && parent.path.startsWith(root)) {
            val relative = parent.path.removePrefix(root).trim('/')
            if (relative.isNotEmpty()) "$relative/" else null
        } else {
            null
        }
    }

    private fun getDisplayName(context: Context, pathOrUri: String): String? {
        return try {
            val uri = Uri.parse(pathOrUri)
            val path = uri.path ?: pathOrUri
            File(path).nameWithoutExtension
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get display name: ${e.message}", e)
            null
        }
    }
}
