
package com.yasin.privacymessenger.network

import android.content.Context
import android.net.Uri
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

object SupabaseStorage {

    private const val MAX_FILE_SIZE = 5 * 1024 * 1024

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    fun uploadProfilePhoto(
        context: Context,
        imageUri: Uri,
        username: String
    ): String {

        val resolver = context.contentResolver

        val mimeType = resolver.getType(imageUri)
            ?: throw IOException("Could not identify image type.")

        if (mimeType !in listOf(
                "image/jpeg",
                "image/png",
                "image/webp"
            )
        ) {
            throw IOException("Only JPG, PNG and WEBP images are allowed.")
        }

        val imageBytes = resolver.openInputStream(imageUri)?.use {
            it.readBytes()
        } ?: throw IOException("Could not read selected image.")

        if (imageBytes.isEmpty()) {
            throw IOException("Selected image is empty.")
        }

        if (imageBytes.size > MAX_FILE_SIZE) {
            throw IOException("Image must be smaller than 5 MB.")
        }

        val extension = when (mimeType) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> "jpg"
        }

        val safeUsername = username.replace(
            Regex("[^a-zA-Z0-9_]"),
            "_"
        )

        val fileName = "${UUID.randomUUID()}.$extension"
        val filePath = "profiles/$safeUsername/$fileName"

        val encodedPath = filePath.split("/").joinToString("/") {
            Uri.encode(it)
        }

        val baseUrl = SupabaseConfig.PROJECT_URL.trimEnd('/')
        val bucket = SupabaseConfig.BUCKET_NAME

        val uploadUrl =
            "$baseUrl/storage/v1/object/$bucket/$encodedPath"

        val requestBody = imageBytes.toRequestBody(
            mimeType.toMediaTypeOrNull()
        )

        val request = Request.Builder()
            .url(uploadUrl)
            .header("apikey", SupabaseConfig.ANON_KEY)
            .header("x-upsert", "false")
            .post(requestBody)
            .build()

        client.newCall(request).execute().use { response ->

            if (!response.isSuccessful) {
                val error = response.body?.string().orEmpty()

                throw IOException(
                    "Photo upload failed (${response.code}): $error"
                )
            }
        }

        return "$baseUrl/storage/v1/object/public/$bucket/$encodedPath"
    }
}

