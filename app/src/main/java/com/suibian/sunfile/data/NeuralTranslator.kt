package com.suibian.sunfile.data

import android.content.Context
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.util.Locale

/** Neural, on-device ML Kit translation. Model downloads are explicit and inference runs locally. */
object NeuralTranslator {
    private val languages by lazy { TranslateLanguage.getAllLanguages().toSortedSet() }

    data class Outcome(val text: String, val from: String, val to: String, val modelDownloaded: Boolean)

    fun modelLanguagesForPair(fromTag: String, toTag: String): List<String> = listOf(normalizeTag(fromTag), normalizeTag(toTag)).distinct()

    fun supportedLanguages(): List<String> = languages.toList()

    fun normalizeTag(tag: String): String {
        val normalized = tag.trim().replace('_', '-').lowercase(Locale.ROOT).substringBefore('-')
        require(normalized in languages) { "暂不支持离线神经翻译语言：$tag" }
        return normalized
    }

    suspend fun downloadedLanguages(): List<String> = com.google.mlkit.common.model.RemoteModelManager.getInstance()
        .getDownloadedModels(com.google.mlkit.nl.translate.TranslateRemoteModel::class.java).awaitTask().map { it.language }.sorted()

    suspend fun deleteLanguageModel(tag: String) {
        val model = com.google.mlkit.nl.translate.TranslateRemoteModel.Builder(normalizeTag(tag)).build()
        com.google.mlkit.common.model.RemoteModelManager.getInstance().deleteDownloadedModel(model).awaitTask()
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
        addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
        addOnCanceledListener { continuation.cancel(kotlinx.coroutines.CancellationException("离线翻译已取消")) }
    }

    private fun client(from: String, to: String): com.google.mlkit.nl.translate.Translator {
        require(from != to) { "源语言和目标语言相同" }
        return Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build())
    }

    suspend fun downloadModels(fromTag: String, toTag: String, allowMeteredDownload: Boolean = false) {
        val from = normalizeTag(fromTag)
        val to = normalizeTag(toTag)
        client(from, to).use { translator ->
            val conditions = DownloadConditions.Builder().apply { if (!allowMeteredDownload) requireWifi() }.build()
            translator.downloadModelIfNeeded(conditions).awaitTask()
        }
    }

    /** No download or network fallback; the user must already have installed the required models. */
    suspend fun translateInstalled(fromTag: String, toTag: String, text: String): Outcome {
        validateText(text)
        val from = normalizeTag(fromTag)
        val to = normalizeTag(toTag)
        require(from != to) { "源语言和目标语言相同" }
        val installed = downloadedLanguages().toSet()
        val missing = modelLanguagesForPair(from, to).filterNot { it == TranslateLanguage.ENGLISH || it in installed }
        check(missing.isEmpty()) { "缺少本机模型 ${missing.joinToString()}，请先到离线语言包管理下载" }
        return client(from, to).use { translator -> Outcome(translator.translate(text).awaitTask(), from, to, true) }
    }

    private fun validateText(text: String) {
        require(text.length <= 16_384) { "单次神经翻译上限为16384字符" }
        require(text.isNotBlank()) { "翻译文本为空" }
    }

    @Suppress("UNUSED_PARAMETER")
    suspend fun translate(context: Context, fromTag: String, toTag: String, text: String, allowMeteredDownload: Boolean = false): Outcome {
        validateText(text)
        val from = normalizeTag(fromTag)
        val to = normalizeTag(toTag)
        return client(from, to).use { translator ->
            val conditions = DownloadConditions.Builder().apply { if (!allowMeteredDownload) requireWifi() }.build()
            translator.downloadModelIfNeeded(conditions).awaitTask()
            Outcome(translator.translate(text).awaitTask(), from, to, true)
        }
    }
}
